package inc.`fun`.joyride.skydive

/** Tells "it is still busy" apart from "it did not hear you" and "it waits for you". Somebody waits from the moment they
 * spoke, or the model or the phone began something, until the model has nothing more to do. Every sign of life starts the
 * time anew. Times are uptime milliseconds. */
internal class SlowAnswer {
    /** NONE: nothing to say. WAIT: it takes a while. AGAIN, once: no answer came at all. */
    enum class Sign { NONE, WAIT, AGAIN }
    private var since = -1L
    private var spokeAt = -PAUSE_MS
    private var spoken = 0

    /** The user said something, or the model or the phone just did. The next thing is expected. */
    @Synchronized fun busy(now: Long) { since = now }
    /** Nothing more is coming. It is done, or it is the turn of the user. */
    @Synchronized fun over() { since = -1 }

    /** One 40 ms chunk of the known voice went out. It is known here earlier than the model has written it down.
     * A cough is no question. */
    @Synchronized fun voice(now: Long) {
        if (now - spokeAt > PAUSE_MS) spoken = 0
        spokeAt = now
        if (++spoken >= WORDS) since = now
    }

    /** `blocked`: the assistant speaks, or the phone itself waits for the user, so nobody waits for an answer.
     * `acting`: the phone is in the middle of an action, which is slow but not lost. */
    @Synchronized fun at(now: Long, blocked: Boolean, acting: Boolean): Sign {
        if (since < 0) return Sign.NONE
        if (blocked) since = now
        val waited = now - since
        if (waited >= LOST_MS && !acting) { since = -1; return Sign.AGAIN }
        return if (waited >= WAIT_MS) Sign.WAIT else Sign.NONE
    }

    private companion object {
        /** In the logs of a real phone the next action mostly followed within 1 to 2 seconds. Later than this it feels stuck. */
        const val WAIT_MS = 3000L
        const val LOST_MS = 20_000L
        const val PAUSE_MS = 1000L
        const val WORDS = 10
    }
}
