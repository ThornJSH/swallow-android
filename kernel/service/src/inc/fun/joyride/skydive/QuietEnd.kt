package inc.`fun`.joyride.skydive

import kotlin.math.sqrt

/** Ends a session nobody is using. Only words and actions keep it open. Times are uptime milliseconds. */
internal class QuietEnd(private val limitMs: Long, start: Long) {
    @Volatile private var last = start
    @Volatile private var voiceAt = -PAUSE_MS
    @Volatile private var actingSince = -1L

    /** The user or Gemini said something, or an action began or ended. */
    fun active(now: Long) { last = now }
    /** The model waits for the phone to finish an action. */
    fun acting(now: Long) { last = now; actingSince = now }
    fun acted(now: Long) { last = now; actingSince = -1L }
    val busy get() = actingSince >= 0
    /** The microphone hears a voice. Its words may not have arrived yet, so wait until it pauses. */
    fun voice(now: Long) { voiceAt = now }

    /** `least` is for a learner, who needs time. `busy` is true while a reply plays or the phone waits for the user's own answer. */
    fun due(now: Long, busy: Boolean, least: Long = 0): Boolean {
        // No action takes this long. An answer that never came must not keep the session open.
        if (busy || actingSince >= 0 && now - actingSince < ACTION_MS) { last = now; return false }
        if (limitMs == Long.MAX_VALUE) return false
        return now - last >= maxOf(limitMs, least) && now - voiceAt >= PAUSE_MS
    }

    private companion object {
        const val PAUSE_MS = 3000L
        const val ACTION_MS = 120_000L
    }
}

/** Notices a voice above the steady noise of the room. Only a loudness is kept, never the sound. */
internal class VoiceLevel {
    private val recent = DoubleArray(FLOOR_CHUNKS) { Double.MAX_VALUE }
    private var at = 0
    private var run = 0

    /** One 40 ms chunk of PCM16. */
    fun heard(pcm: ByteArray): Boolean {
        var sum = 0.0
        for (i in 0 until pcm.size - 1 step 2) {
            val v = (pcm[i].toInt() and 255 or (pcm[i + 1].toInt() shl 8)).toDouble()
            sum += v * v
        }
        val level = sqrt(sum / maxOf(1, pcm.size / 2))
        recent[at] = level
        at = (at + 1) % recent.size
        val floor = recent.min()
        run = if (level > maxOf(QUIET, floor * 3)) minOf(run + 1, 8) else maxOf(0, run - 1)
        return run >= 5
    }

    private companion object {
        /** Speech has gaps, so the lowest level of the last 8 seconds is the room itself. */
        const val FLOOR_CHUNKS = 200
        const val QUIET = 250.0
    }
}
