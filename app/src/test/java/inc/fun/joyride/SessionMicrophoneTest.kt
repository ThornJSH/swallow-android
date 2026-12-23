package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.R
import org.junit.Assert.*
import org.junit.Test

class SessionMicrophoneTest {
    private val requests = mutableListOf<Boolean>()
    private val callbacks = mutableListOf<() -> Unit>()
    private val messages = mutableListOf<Int>()
    private val mic = SessionMicrophone({ enabled, applied ->
        requests.add(enabled)
        callbacks.add(applied)
    }, { messages.add(it) })

    @Test fun mutedStartNeverEnablesCaptureUntilUnmute() {
        mic.mute(true)
        assertEquals(R.string.connecting_muted, messages.last())
        mic.connect()
        mic.connect()
        assertTrue(requests.isEmpty())
        assertEquals(R.string.microphone_muted, messages.last())
        mic.mute(false)
        assertEquals(listOf(true), requests)
        assertEquals(R.string.microphone_muted, messages.last())
        callbacks.single()()
        assertEquals(R.string.listening, messages.last())
    }

    @Test fun unmuteDuringSetupWaitsForConnection() {
        mic.mute(true)
        mic.mute(false)
        assertEquals(R.string.connecting, messages.last())
        assertTrue(requests.isEmpty())
        mic.connect()
        assertEquals(listOf(true), requests)
    }

    @Test fun lateStartCallbackCannotOverrideMute() {
        mic.connect()
        mic.mute(true)
        assertEquals(listOf(true, false), requests)
        callbacks.first()()
        assertTrue(messages.isEmpty())
        callbacks.last()()
        assertEquals(R.string.microphone_muted, messages.last())
    }

    @Test fun aPauseClosesTheMicrophoneAndKeepsTheUsersSwitch() {
        mic.connect()
        mic.pause(true)
        mic.pause(true)
        assertEquals(listOf(true, false), requests)
        // A late answer of the start must not say that the phone listens.
        callbacks.first()()
        assertTrue(messages.isEmpty())
        callbacks.last()()
        assertEquals(R.string.session_paused, messages.last())
        mic.pause(false)
        assertEquals(listOf(true, false, true), requests)
        callbacks.last()()
        assertEquals(R.string.listening, messages.last())
        mic.mute(true)
        mic.pause(true)
        mic.mute(false)
        mic.mute(true)
        assertEquals(listOf(true, false, true, false, false), requests)
        mic.pause(false)
        assertEquals(false, requests.last())
        callbacks.last()()
        assertEquals(R.string.microphone_muted, messages.last())
    }
}
