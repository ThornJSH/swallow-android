package inc.`fun`.joyride.skydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechGateTest {
    private val played = mutableListOf<Int>()

    @Test fun aHeldSentencePlaysWholeAndInOrder() {
        val gate = SpeechGate<Int>(false) { played.add(it) }
        gate.accept(listOf(1))
        gate.apply("hold")
        assertTrue(gate.waiting)
        gate.accept(listOf(2, 3))
        gate.accept(listOf(4))
        assertEquals(listOf(1), played)
        gate.apply("play")
        assertFalse(gate.waiting)
        gate.accept(listOf(5))
        assertEquals(listOf(1, 2, 3, 4, 5), played)
    }

    @Test fun aDroppedSentenceIsNeverHeardAndTheNextOneWaits() {
        val gate = SpeechGate<Int>(false) { played.add(it) }
        gate.apply("hold")
        gate.accept(listOf(1, 2))
        gate.apply("drop")
        gate.accept(listOf(3))
        assertEquals(emptyList<Int>(), played)
        gate.apply("play")
        assertEquals(listOf(3), played)
        gate.apply("hold")
        gate.accept(listOf(4))
        gate.clear()
        gate.apply("play")
        assertEquals(listOf(3), played)
    }

    @Test fun whatIsSaidBeforeTheNameWaitsAndIsForgottenUnlessTheNameComes() {
        val gate = SpeechGate<Int>(false) { played.add(it) }
        gate.apply("sleep")
        gate.accept(listOf(1, 2))
        gate.apply("forget")
        gate.accept(listOf(3))
        // The engine may let go of a sentence, but nobody has called.
        gate.apply("hold")
        gate.apply("play")
        assertEquals(emptyList<Int>(), played)
        gate.apply("wake")
        gate.accept(listOf(4))
        assertEquals(listOf(3, 4), played)
        gate.apply("sleep")
        gate.accept(listOf(5))
        gate.clear()
        gate.apply("hold")
        gate.apply("wake")
        gate.accept(listOf(6))
        assertEquals(listOf(3, 4), played)
        gate.apply("play")
        assertEquals(listOf(3, 4, 6), played)
    }

    @Test fun whileTheUserWritesNothingIsHeardAndLaterNothingOldComesBack() {
        val gate = SpeechGate<Int>(false) { played.add(it) }
        gate.apply("hold")
        gate.accept(listOf(1))
        gate.silent = true
        gate.apply("play")
        gate.accept(listOf(2))
        gate.apply("hold")
        gate.accept(listOf(3))
        gate.silent = false
        gate.apply("play")
        assertEquals(emptyList<Int>(), played)
        gate.accept(listOf(4))
        assertEquals(listOf(4), played)
    }

    @Test fun textOnlyPlaysNothingWhateverArrives() {
        val gate = SpeechGate<Int>(true) { played.add(it) }
        gate.accept(listOf(1))
        for (state in listOf("hold", "play", "drop", "play", "sleep", "wake")) { gate.apply(state); gate.accept(listOf(2)) }
        assertEquals(emptyList<Int>(), played)
    }
}
