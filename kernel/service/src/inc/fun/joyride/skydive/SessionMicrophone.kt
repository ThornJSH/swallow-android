package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.R

/** Starts with recording disabled. Connection and user actions are ordered on the main thread. */
internal class SessionMicrophone(
    private val record: (Boolean, () -> Unit) -> Unit,
    private val status: (Int) -> Unit
) {
    @Volatile var muted = false
        private set
    private var connected = false
    private var paused = false

    fun connect() {
        if (connected) return
        connected = true
        if (muted) status(R.string.microphone_muted) else applyMute(false)
    }

    fun mute(value: Boolean) {
        if (muted == value) return
        muted = value
        if (paused) return // The switch counts once the session goes on.
        if (connected) applyMute(value)
        else status(if (value) R.string.connecting_muted else R.string.connecting)
    }

    /** The user's own switch stays as it is. */
    fun pause(value: Boolean) {
        if (paused == value) return
        paused = value
        if (!connected) return
        if (value) record(false) { if (paused) status(R.string.session_paused) } else applyMute(muted)
    }

    private fun applyMute(value: Boolean) {
        record(!value) {
            if (muted == value && !paused) status(if (value) R.string.microphone_muted else R.string.listening)
        }
    }
}
