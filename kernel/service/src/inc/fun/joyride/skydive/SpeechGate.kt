package inc.`fun`.joyride.skydive

/** Holds sentences back while the protocol engine decides whether they need to be heard.
 * Nothing is cut in the middle: a held sentence is played whole or not at all. */
internal class SpeechGate<T>(private val muted: Boolean, private val play: (T) -> Unit) {
    /** The user writes. What is said meanwhile is only read, also when they speak again later. */
    var silent = false
        @Synchronized get
        @Synchronized set(value) {
            field = value
            if (value) held.clear()
        }
    private val held = ArrayDeque<T>()
    private var holding = false
    /** Nobody has called. What was said meanwhile waits, because the name can arrive a moment after the answer. */
    private var asleep = false
    val waiting @Synchronized get() = holding

    @Synchronized fun accept(sounds: List<T>) {
        if (muted || silent) return
        if (holding || asleep) held.addAll(sounds) else sounds.forEach(play)
    }

    @Synchronized fun apply(state: String) {
        when (state) {
            "hold" -> holding = true
            "drop", "forget" -> held.clear()
            "play" -> holding = false
            "sleep" -> asleep = true
            "wake" -> asleep = false
        }
        if (holding || asleep) return
        held.forEach(play)
        held.clear()
    }

    /** The user spoke over the reply. */
    @Synchronized fun clear() = held.clear()
}
