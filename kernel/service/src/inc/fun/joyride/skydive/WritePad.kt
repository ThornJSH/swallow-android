package inc.`fun`.joyride.skydive

/** Where the user writes instead of speaking. SkydiveForeground knows only this, so that the box over the app can be
 * replaced by a page of its own if a keyboard does not open for it on some phone. Main thread only. */
internal interface WritePad {
    /** `answer`: what the assistant said last. `draft`: what was not sent yet. `talks`: there is a microphone to go back to.
     * `stops`: something is going on. `first`: nothing was written in this session so far. */
    class Page(val answer: String, val draft: String, val talks: Boolean, val stops: Boolean, val first: Boolean)

    /** What the buttons do. */
    interface Desk {
        /** Null when it left, or else why it did not, in words for the user. */
        fun send(text: String): String?
        fun talk()
        fun stop()
        fun menu()
        /** A letter was typed, so somebody is there. */
        fun typing()
        /** The keyboard of the phone is there, or did not come. */
        fun keyboard(found: Boolean)
        /** It is gone for whatever reason. `draft` is what is still in it. */
        fun closed(draft: String)
    }

    val open: Boolean
    fun open(page: Page)
    /** The assistant said something while it is open. */
    fun answered(text: String)
    fun close()
}

/** Where the box stands: over the keyboard, or at the bottom while there is none. */
internal object WritePlace {
    /** The bottom edge that the box may reach. `keyboard` is the top of the keyboard. One that floats high up is no floor. */
    fun floor(height: Int, to: Int, keyboard: Int?) = if (keyboard != null && keyboard > height / 3) minOf(keyboard, to) else to
    fun top(floor: Int, from: Int, h: Int, gap: Int) = maxOf(from, floor - gap - h)
}
