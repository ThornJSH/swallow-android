package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class VolumeStopTest {
    private var working = false
    private var stops = 0
    private val lower = VolumeStop({ working }) { stops++; working = false }
    private fun press(repeats: Int = 0) = listOf(lower.key(true, true)) + List(repeats) { lower.key(true, false) } + lower.key(false, true)

    @Test fun thePhoneKeepsItsButtonWhileNothingIsGoingOn() {
        assertEquals(listOf(false, false, false, false), press(repeats = 2))
        assertEquals(0, stops)
    }

    @Test fun oneWholePressStopsOnceAndLeavesTheSoundAlone() {
        working = true
        assertEquals(listOf(true, true, true, true), press(repeats = 2))
        assertEquals(1, stops)
        // The next press is an ordinary one again.
        assertEquals(listOf(false, false), press())
        assertEquals(1, stops)
    }

    @Test fun aPressThatBeganForTheSoundStaysOne() {
        assertFalse(lower.key(true, true))
        working = true
        assertFalse(lower.key(true, false))
        assertFalse(lower.key(false, true))
        assertEquals(0, stops)
    }
}
