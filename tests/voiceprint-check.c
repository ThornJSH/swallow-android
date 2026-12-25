// Runs the voice comparison of the app on this computer. tests/voiceprint.test.mjs builds and starts it.
#define VOICEPRINT_WITHOUT_JAVA
#include "../kernel/voice/voiceprint.c"
#include <stdio.h>

int main(int count, char **args) {
    static uint8_t data[8 << 20];
    FILE *file = count > 1 ? fopen(args[1], "rb") : NULL;
    if (!file) return 1;
    size_t size = fread(data, 1, sizeof data, file);
    fclose(file);
    void *voice = voiceprint_open(data, size);
    if (!voice) return 2;
    // Damaged files have to be refused, not read past their end.
    if (voiceprint_open(data, size - 1) || voiceprint_open(data, 7) || voiceprint_open(data + 1, size - 1) || voiceprint_open(data, 200000)) return 3;
    // Sound comes in as text, one number a line, and the 192 numbers go out the same way.
    static int16_t pcm[64000];
    int n = 0, value;
    while (n < 64000 && scanf("%d", &value) == 1) pcm[n++] = (int16_t)value;
    float out[SIZE];
    if (!voiceprint_embed(voice, pcm, n, out)) { puts("short"); return 0; }
    for (int i = 0; i < SIZE; i++) printf("%.6f\n", out[i]);
    voiceprint_close(voice);
    return 0;
}
