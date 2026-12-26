package inc.`fun`.joyride.skydive

import android.annotation.SuppressLint
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 16 kHz mono PCM16 in 40 ms chunks. Nothing is stored. */
internal class VoiceInput(private val send: (ByteArray) -> Unit, private val hold: () -> Boolean,
    private val failed: () -> Unit) : AutoCloseable {
    @Volatile private var thread: Thread? = null

    @SuppressLint("MissingPermission") // MainActivity asks before a session can start.
    fun start() {
        if (thread != null) return
        val kind = kind
        val buffer = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), CHUNK * 4)
        val record = AudioRecord(kind.source, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buffer)
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            error("Microphone unavailable")
        }
        // The echo canceller belongs to a call. Alone it can make a phone treat the microphone as one.
        val effects = if (kind != MicKind.CALL) listOf() else listOfNotNull(
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId) else null,
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId) else null)
        effects.forEach { runCatching { it.enabled = true } }
        record.startRecording()
        val reader = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            val self = Thread.currentThread()
            val silence = ByteArray(CHUNK)
            try {
                while (thread === self) {
                    val chunk = ByteArray(CHUNK)
                    var filled = 0
                    while (filled < CHUNK && thread === self) {
                        val n = record.read(chunk, filled, CHUNK - filled)
                        if (n <= 0) {
                            if (thread === self) failed()
                            return@Thread
                        }
                        filled += n
                    }
                    // Keep the stream continuous. Silence also lets the service finish the user's turn.
                    if (thread === self) send(if (hold()) silence else chunk)
                }
            } finally {
                runCatching { record.stop() }
                effects.forEach { it.release() }
                record.release()
            }
        }, "Gemini-microphone")
        // The loop stops once it is no longer the current thread, so publish it before it runs.
        thread = reader
        reader.start()
    }

    @Volatile private var kind = MicKind.CALL
    /** Opens the microphone another way. A closed one stays closed. */
    @Synchronized fun use(next: MicKind) {
        if (next == kind) return
        kind = next
        if (thread == null) return
        thread = null
        start()
    }

    override fun close() { thread = null }

    private companion object {
        const val RATE = 16000
        const val CHUNK = RATE * 2 * 40 / 1000
    }
}

/** Plays the reply as it arrives. An interruption drops everything that was not heard yet. */
internal class VoiceOutput(private val sessionId: Int = AudioManager.AUDIO_SESSION_ID_GENERATE) : AutoCloseable {
    private val queue = LinkedBlockingQueue<GeminiMessage.Sound>()
    @Volatile private var closed = false
    @Volatile private var busyUntil = 0L
    @Volatile private var flushes = 0
    /** Include the short tail that is still in the speaker's own buffer. A signal is no speech: whoever called may
     * already be speaking, so it must not close the microphone. */
    val speaking get() = queue.any { !it.signal } || System.nanoTime() < busyUntil

    private class Way(val music: Boolean, val device: AudioDeviceInfo?, val tailNs: Long)
    @Volatile private var way = Way(false, null, TAIL_NS)
    /** The next slice already goes to the new device. */
    fun route(pick: SoundPick, device: AudioDeviceInfo?) { way = Way(!pick.call, device, if (pick.echoes) FAR_TAIL_NS else TAIL_NS) }

    @Volatile private var playing: AudioTrack? = null
    /** The device that plays now. Only the emulator check asks. */
    val at: AudioDeviceInfo? get() = playing?.takeIf { it.playState == AudioTrack.PLAYSTATE_PLAYING }?.routedDevice

    private val thread = Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        var track: AudioTrack? = null
        var used: Way? = null
        var seen = 0
        var usedAt = 0L
        try {
            while (!closed) {
                val sound = queue.poll(200, TimeUnit.MILLISECONDS)
                if (seen != flushes) {
                    seen = flushes
                    track?.run { pause(); flush() }
                }
                if (sound == null) {
                    // A silent track would still count as music that plays.
                    if (System.nanoTime() - maxOf(busyUntil, usedAt) > IDLE_NS && queue.isEmpty()) {
                        if (track?.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                        asMusic = false
                    }
                    continue
                }
                var at = 0
                // Small writes keep an interruption quick.
                while (at < sound.pcm.size && !closed && seen == flushes) {
                    val now = way
                    if (track?.sampleRate != sound.rate || used !== now) {
                        track?.release()
                        track = create(sound.rate, now)
                        playing = track
                        used = now
                    }
                    asMusic = now.music
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                    val n = track.write(sound.pcm, at, minOf(SLICE, sound.pcm.size - at))
                    if (n <= 0) break
                    at += n
                    if (sound.signal) usedAt = System.nanoTime() else busyUntil = System.nanoTime() + now.tailNs
                }
                // Android begins to play only when its buffer is full, and a signal alone is shorter than that.
                if (sound.signal && seen == flushes) track?.run { write(ByteArray(bufferSizeInFrames * 2), 0, bufferSizeInFrames * 2) }
            }
        } catch (_: InterruptedException) {
        } catch (e: RuntimeException) {
            // Captions still show the reply.
            android.util.Log.w("Joyride", "Speaker failed: " + e.javaClass.simpleName)
        } finally {
            asMusic = false
            playing = null
            track?.release()
        }
    }, "Gemini-speaker").also { it.start() }

    private fun create(rate: Int, way: Way): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val size = maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 5 * 2)
        return AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(if (way.music) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(format).setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM)
            .setSessionId(sessionId).build().also { if (way.device != null) it.preferredDevice = way.device }
    }

    fun play(sound: GeminiMessage.Sound) { if (!closed) queue.offer(sound) }

    fun flush() {
        queue.clear()
        flushes++
        busyUntil = 0L
    }

    override fun close() {
        closed = true
        queue.clear()
        thread.interrupt()
    }

    companion object {
        /** True while the voice itself plays the way music does. */
        @Volatile var asMusic = false
            private set
        private const val SLICE = 4800
        private const val TAIL_NS = 350_000_000L
        /** Bluetooth plays a little later than it takes the sound. */
        private const val FAR_TAIL_NS = 800_000_000L
        private const val IDLE_NS = 1_500_000_000L
    }
}
