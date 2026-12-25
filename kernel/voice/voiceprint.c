// Turns a short piece of speech into 192 numbers that describe the voice, not the words.
// Everything runs on the phone. Nothing here can store or send anything.
//
// The network is CAM++ of 3D-Speaker (Apache License 2.0, https://github.com/modelscope/3D-Speaker,
// paper https://arxiv.org/abs/2303.00332). This file is a new, small implementation of its forward pass and of the
// mel features it was trained with. The weights come from voiceprint.bin, which design/voiceprint.py makes.
// No library is needed. The loops are written so that a compiler turns them into vector instructions.
#include <math.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

enum { RATE = 16000, FRAME = 400, SHIFT = 160, FFT = 512, MELS = 80, SIZE = 192, HEAD = 32, GROW = 32, NARROW = 128 };
// Longer pieces are cut. Two seconds are enough, and the network pools in parts of that length.
enum { MAX_FRAMES = 200, MIN_FRAMES = 20 };

// ---- Weights ----------------------------------------------------------------------------------------------------

typedef struct { int out, in, kernel; float *w, *bias; } Conv;
typedef struct { int n; float *mul, *add; } Norm;
typedef struct { Norm norm; Conv squeeze, local, context, gate; } Dense;
typedef struct { Conv a, b, skip; int stride; } Residual;
typedef struct {
    Conv first, last, entry, embed;
    Residual res[4];
    Dense dense[52];
    Norm transitNorm[3];
    Conv transit[3];
    Norm out;
    float window[FRAME], mel[MELS][FFT / 2 + 1], cosine[FFT / 2], sine[FFT / 2];
    int from[MELS], to[MELS];
} Voice;

typedef struct { const uint8_t *at, *end; int bad; } Reader;

static float *floats(Reader *r, int n) {
    float *v = malloc(sizeof(float) * (size_t)n);
    if (!v || r->end - r->at < (ptrdiff_t)(4 * (size_t)n)) { r->bad = 1; if (v) memset(v, 0, sizeof(float) * (size_t)n); return v; }
    memcpy(v, r->at, 4 * (size_t)n);
    r->at += 4 * (size_t)n;
    return v;
}
// One scale for each output, then the weights as bytes.
static Conv conv(Reader *r, int out, int in, int kernel, int bias) {
    Conv c = {out, in, kernel, NULL, NULL};
    size_t each = (size_t)in * (size_t)kernel, all = each * (size_t)out;
    float *scale = floats(r, out);
    c.w = malloc(sizeof(float) * all);
    if (!c.w || !scale || r->end - r->at < (ptrdiff_t)all) r->bad = 1;
    else {
        const int8_t *q = (const int8_t *)r->at;
        for (int o = 0; o < out; o++) for (size_t i = 0; i < each; i++) c.w[(size_t)o * each + i] = scale[o] * (float)q[(size_t)o * each + i];
        r->at += all;
    }
    free(scale);
    if (bias) c.bias = floats(r, out);
    return c;
}
static Norm norm(Reader *r, int n) { Norm b = {n, floats(r, n), NULL}; b.add = floats(r, n); return b; }
static void dropConv(Conv *c) { free(c->w); free(c->bias); }
static void dropNorm(Norm *b) { free(b->mul); free(b->add); }

static const int LAYERS[3] = {12, 24, 16};

static float melOf(float hz) { return 1127.0f * logf(1.0f + hz / 700.0f); }

void voiceprint_close(void *handle) {
    Voice *v = handle;
    if (!v) return;
    dropConv(&v->first); dropConv(&v->last); dropConv(&v->entry); dropConv(&v->embed);
    for (int i = 0; i < 4; i++) { dropConv(&v->res[i].a); dropConv(&v->res[i].b); dropConv(&v->res[i].skip); }
    for (int i = 0; i < 52; i++) {
        Dense *d = &v->dense[i];
        dropNorm(&d->norm); dropConv(&d->squeeze); dropConv(&d->local); dropConv(&d->context); dropConv(&d->gate);
    }
    for (int i = 0; i < 3; i++) { dropNorm(&v->transitNorm[i]); dropConv(&v->transit[i]); }
    dropNorm(&v->out);
    free(v);
}

void *voiceprint_open(const uint8_t *data, size_t size) {
    if (size < 8 || memcmp(data, "SWVOICE1", 8)) return NULL;
    Voice *v = calloc(1, sizeof(Voice));
    if (!v) return NULL;
    Reader r = {data + 8, data + size, 0};
    v->first = conv(&r, HEAD, 1, 9, 1);
    for (int i = 0; i < 4 && !r.bad; i++) {
        Residual *b = &v->res[i];
        b->stride = i % 2 ? 1 : 2;
        b->a = conv(&r, HEAD, HEAD, 9, 1);
        b->b = conv(&r, HEAD, HEAD, 9, 1);
        if (b->stride == 2) b->skip = conv(&r, HEAD, HEAD, 1, 1);
    }
    if (!r.bad) v->last = conv(&r, HEAD, HEAD, 9, 1);
    if (!r.bad) v->entry = conv(&r, NARROW, HEAD * MELS / 8, 5, 1);
    int wide = NARROW, at = 0;
    for (int b = 0; b < 3; b++) {
        for (int i = 0; i < LAYERS[b] && !r.bad; i++, at++) {
            Dense *d = &v->dense[at];
            d->norm = norm(&r, wide);
            d->squeeze = conv(&r, NARROW, wide, 1, 1);
            d->local = conv(&r, GROW, NARROW, 3, 0);
            d->context = conv(&r, NARROW / 2, NARROW, 1, 1);
            d->gate = conv(&r, GROW, NARROW / 2, 1, 1);
            wide += GROW;
        }
        if (r.bad) break;
        v->transitNorm[b] = norm(&r, wide);
        v->transit[b] = conv(&r, wide / 2, wide, 1, b == 2);
        wide /= 2;
    }
    if (!r.bad) v->embed = conv(&r, SIZE, 2 * wide, 1, 1);
    if (r.bad || r.at != r.end) { voiceprint_close(v); return NULL; }

    // The features of Kaldi: a Povey window, a power spectrum and 80 triangles on the mel scale from 20 Hz.
    for (int i = 0; i < FRAME; i++) v->window[i] = powf(0.5f - 0.5f * cosf(2 * (float)M_PI * (float)i / (FRAME - 1)), 0.85f);
    for (int i = 0; i < FFT / 2; i++) {
        v->cosine[i] = (float)cos(2 * M_PI * i / FFT);
        v->sine[i] = (float)-sin(2 * M_PI * i / FFT);
    }
    float low = melOf(20), step = (melOf(RATE / 2) - low) / (MELS + 1);
    for (int m = 0; m < MELS; m++) {
        float left = low + (float)m * step, center = left + step, right = center + step;
        v->from[m] = FFT / 2; v->to[m] = 0;
        for (int k = 0; k < FFT / 2; k++) {
            float f = melOf((float)k * RATE / FFT);
            if (f <= left || f >= right) continue;
            v->mel[m][k] = f <= center ? (f - left) / step : (right - f) / step;
            if (k < v->from[m]) v->from[m] = k;
            v->to[m] = k + 1;
        }
    }
    return v;
}

// ---- Features ---------------------------------------------------------------------------------------------------

static void fft(const Voice *v, float *re, float *im) {
    for (int i = 1, j = 0; i < FFT; i++) {
        int bit = FFT >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) { float t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
    }
    for (int len = 2; len <= FFT; len <<= 1) for (int i = 0; i < FFT; i += len) for (int k = 0; k < len / 2; k++) {
        float c = v->cosine[k * (FFT / len)], s = v->sine[k * (FFT / len)];
        float *ar = re + i + k, *ai = im + i + k, *br = ar + len / 2, *bi = ai + len / 2;
        float x = *br * c - *bi * s, y = *br * s + *bi * c;
        *br = *ar - x; *bi = *ai - y; *ar += x; *ai += y;
    }
}

// feats[mel][frame], each mel without its own mean.
static void features(const Voice *v, const int16_t *pcm, int frames, float *feats) {
    for (int t = 0; t < frames; t++) {
        float re[FFT] = {0}, im[FFT] = {0}, mean = 0;
        const int16_t *s = pcm + t * SHIFT;
        for (int i = 0; i < FRAME; i++) mean += re[i] = (float)s[i] / 32768.0f;
        mean /= FRAME;
        for (int i = 0; i < FRAME; i++) re[i] -= mean;
        for (int i = FRAME - 1; i > 0; i--) re[i] -= 0.97f * re[i - 1];
        re[0] -= 0.97f * re[0];
        for (int i = 0; i < FRAME; i++) re[i] *= v->window[i];
        fft(v, re, im);
        for (int k = 0; k <= FFT / 2; k++) re[k] = re[k] * re[k] + im[k] * im[k];
        for (int m = 0; m < MELS; m++) {
            float e = 0;
            for (int k = v->from[m]; k < v->to[m]; k++) e += v->mel[m][k] * re[k];
            feats[m * frames + t] = logf(e > 1.1920929e-7f ? e : 1.1920929e-7f);
        }
    }
    for (int m = 0; m < MELS; m++) {
        float *row = feats + m * frames, mean = 0;
        for (int t = 0; t < frames; t++) mean += row[t];
        mean /= (float)frames;
        for (int t = 0; t < frames; t++) row[t] -= mean;
    }
}

// ---- Layers -----------------------------------------------------------------------------------------------------

static void relu(float *x, int n) { for (int i = 0; i < n; i++) x[i] = x[i] > 0 ? x[i] : 0; }
static void add1(float *restrict y, const float *restrict x, float w, int n) { for (int i = 0; i < n; i++) y[i] += w * x[i]; }
static void add4(float *restrict y, const float *restrict a, const float *restrict b, const float *restrict c, const float *restrict d,
                 float p, float q, float r, float s, int n) {
    for (int i = 0; i < n; i++) y[i] += p * a[i] + q * b[i] + r * c[i] + s * d[i];
}

/** out[o][t] = sum over i, k of w[o][i][k] * in[i][t * stride + (k - middle) * dilation] */
static void conv1(const Conv *c, const float *in, int n, int stride, int dilation, float *out) {
    int m = (n + stride - 1) / stride;
    if (c->kernel == 1) {
        for (int o = 0; o < c->out; o++) {
            float *y = out + o * m;
            const float *w = c->w + o * c->in;
            float b = c->bias ? c->bias[o] : 0;
            for (int t = 0; t < n; t++) y[t] = b;
            int i = 0;
            for (; i + 4 <= c->in; i += 4) add4(y, in + i * n, in + (i + 1) * n, in + (i + 2) * n, in + (i + 3) * n, w[i], w[i + 1], w[i + 2], w[i + 3], n);
            for (; i < c->in; i++) add1(y, in + i * n, w[i], n);
        }
        return;
    }
    for (int o = 0; o < c->out; o++) {
        float *y = out + o * m, b = c->bias ? c->bias[o] : 0;
        for (int t = 0; t < m; t++) y[t] = b;
        for (int i = 0; i < c->in; i++) for (int k = 0; k < c->kernel; k++) {
            float w = c->w[(o * c->in + i) * c->kernel + k];
            int shift = (k - c->kernel / 2) * dilation;
            const float *x = in + i * n;
            if (stride == 1) {
                int from = shift < 0 ? -shift : 0, to = shift > 0 ? n - shift : n;
                if (to > from) add1(y + from, x + from + shift, w, to - from);
            } else for (int t = 0; t < m; t++) {
                int at = t * stride + shift;
                if (at >= 0 && at < n) y[t] += w * x[at];
            }
        }
    }
}

/** A 3x3 or 1x1 convolution over [channel][height][frame]. Only the height gets smaller. */
static void conv2(const Conv *c, const float *in, int h, int n, int stride, float *out) {
    int g = (h + stride - 1) / stride, half = c->kernel == 9 ? 1 : 0;
    for (int o = 0; o < c->out; o++) for (int y = 0; y < g; y++) {
        float *row = out + (o * g + y) * n;
        for (int t = 0; t < n; t++) row[t] = c->bias[o];
        for (int i = 0; i < c->in; i++) for (int dy = -half; dy <= half; dy++) {
            int at = y * stride + dy;
            if (at < 0 || at >= h) continue;
            const float *x = in + (i * h + at) * n;
            const float *w = c->w + (o * c->in + i) * c->kernel;
            if (!half) { add1(row, x, w[0], n); continue; }
            float p = w[(dy + 1) * 3], q = w[(dy + 1) * 3 + 1], r = w[(dy + 1) * 3 + 2];
            row[0] += q * x[0] + r * x[1];
            for (int t = 1; t < n - 1; t++) row[t] += p * x[t - 1] + q * x[t] + r * x[t + 1];
            row[n - 1] += p * x[n - 2] + q * x[n - 1];
        }
    }
}

static void normRelu(const Norm *b, const float *restrict in, int n, float *restrict out) {
    for (int c = 0; c < b->n; c++) for (int t = 0; t < n; t++) {
        float x = in[c * n + t] * b->mul[c] + b->add[c];
        out[c * n + t] = x > 0 ? x : 0;
    }
}

/** Fills out[192] with a vector of length 1. Returns 0 when the piece is too short or memory ran out. */
int voiceprint_embed(const void *handle, const int16_t *pcm, int samples, float *out) {
    const Voice *v = handle;
    int n = samples < FRAME ? 0 : 1 + (samples - FRAME) / SHIFT;
    if (!v || n < MIN_FRAMES) return 0;
    if (n > MAX_FRAMES) n = MAX_FRAMES;
    float *a = malloc(sizeof(float) * (size_t)(HEAD * MELS * n)), *b = malloc(sizeof(float) * (size_t)(HEAD * MELS * n)),
        *c = malloc(sizeof(float) * (size_t)(HEAD * MELS * n));
    int ok = a && b && c;
    if (ok) {
        features(v, pcm, n, a);
        int h = MELS;
        conv2(&v->first, a, h, n, 1, b);
        relu(b, HEAD * h * n);
        for (int i = 0; i < 4; i++) {
            const Residual *res = &v->res[i];
            int g = h / res->stride, all = HEAD * g * n;
            conv2(&res->a, b, h, n, res->stride, a);
            relu(a, all);
            conv2(&res->b, a, g, n, 1, c);
            if (res->stride == 2) { conv2(&res->skip, b, h, n, 2, a); for (int k = 0; k < all; k++) b[k] = a[k] + c[k]; }
            else for (int k = 0; k < all; k++) b[k] += c[k];
            relu(b, all);
            h = g;
        }
        conv2(&v->last, b, h, n, 2, a);
        h /= 2;
        relu(a, HEAD * h * n);

        // From here on two frames are one step, and every layer adds 32 rows to those before it.
        conv1(&v->entry, a, n, 2, 1, b);
        n = (n + 1) / 2;
        relu(b, NARROW * n);
        int wide = NARROW, at = 0;
        for (int block = 0; block < 3; block++) {
            for (int i = 0; i < LAYERS[block]; i++, at++) {
                const Dense *d = &v->dense[at];
                float mean[NARROW], mid[NARROW / 2], *y = b + wide * n, *x = c;
                normRelu(&d->norm, b, n, a);
                conv1(&d->squeeze, a, n, 1, 1, x);
                relu(x, NARROW * n);
                conv1(&d->local, x, n, 1, block ? 2 : 1, y);
                // The mean of the piece and of its part of 100 steps are the same for pieces this short.
                for (int k = 0; k < NARROW; k++) {
                    float sum = 0;
                    for (int t = 0; t < n; t++) sum += x[k * n + t];
                    mean[k] = 2 * sum / (float)n;
                }
                conv1(&d->context, mean, 1, 1, 1, mid);
                relu(mid, NARROW / 2);
                for (int o = 0; o < GROW; o++) {
                    float g = d->gate.bias[o];
                    for (int k = 0; k < NARROW / 2; k++) g += d->gate.w[o * NARROW / 2 + k] * mid[k];
                    g = 1 / (1 + expf(-g));
                    for (int t = 0; t < n; t++) y[o * n + t] *= g;
                }
                wide += GROW;
            }
            normRelu(&v->transitNorm[block], b, n, a);
            conv1(&v->transit[block], a, n, 1, 1, b);
            wide /= 2;
        }
        relu(b, wide * n);
        float pool[1024];
        for (int k = 0; k < wide; k++) {
            float sum = 0, square = 0;
            for (int t = 0; t < n; t++) sum += b[k * n + t];
            sum /= (float)n;
            for (int t = 0; t < n; t++) { float x = b[k * n + t] - sum; square += x * x; }
            pool[k] = sum;
            pool[wide + k] = sqrtf(square / (float)(n - 1));
        }
        float length = 0;
        for (int o = 0; o < SIZE; o++) {
            float x = v->embed.bias[o];
            for (int k = 0; k < 2 * wide; k++) x += v->embed.w[o * 2 * wide + k] * pool[k];
            out[o] = x;
            length += x * x;
        }
        length = sqrtf(length);
        ok = length > 0;
        for (int o = 0; ok && o < SIZE; o++) out[o] /= length;
    }
    free(a); free(b); free(c);
    return ok;
}

#ifndef VOICEPRINT_WITHOUT_JAVA
#include <jni.h>

JNIEXPORT jlong JNICALL Java_inc_fun_joyride_skydive_VoicePrint_open(JNIEnv *env, jclass type, jbyteArray data) {
    (void)type;
    jsize size = (*env)->GetArrayLength(env, data);
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return 0;
    void *handle = voiceprint_open((const uint8_t *)bytes, (size_t)size);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return (jlong)(intptr_t)handle;
}
JNIEXPORT jboolean JNICALL Java_inc_fun_joyride_skydive_VoicePrint_embed(JNIEnv *env, jclass type, jlong handle, jshortArray pcm, jfloatArray out) {
    (void)type;
    if ((*env)->GetArrayLength(env, out) < SIZE) return JNI_FALSE;
    jsize n = (*env)->GetArrayLength(env, pcm);
    jshort *sound = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (!sound) return JNI_FALSE;
    float result[SIZE];
    int ok = voiceprint_embed((const void *)(intptr_t)handle, sound, n, result);
    (*env)->ReleaseShortArrayElements(env, pcm, sound, JNI_ABORT);
    if (ok) (*env)->SetFloatArrayRegion(env, out, 0, SIZE, result);
    return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT void JNICALL Java_inc_fun_joyride_skydive_VoicePrint_close(JNIEnv *env, jclass type, jlong handle) {
    (void)env; (void)type;
    voiceprint_close((void *)(intptr_t)handle);
}
#endif
