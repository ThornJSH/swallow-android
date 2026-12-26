package inc.`fun`.joyride.skydive

/** The button that makes the sound lower also stops the swallow, but only while it does something. At any other time, and
 * for every other button, the phone gets the press as if this app were not there. */
internal class VolumeStop(private val working: () -> Boolean, private val stop: () -> Unit) {
    private var taken = false

    /** One event of the button. True when the phone must not see it. A press belongs to one side from its beginning to its end. */
    fun key(down: Boolean, first: Boolean): Boolean {
        if (down && first) {
            taken = working()
            if (taken) stop()
        }
        val mine = taken
        if (!down) taken = false
        return mine
    }
}
