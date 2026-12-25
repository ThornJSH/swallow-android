package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.skydive.SlowAnswer.Sign.*
import org.junit.Assert.*
import org.junit.Test

class SlowAnswerTest {
    private val slow = SlowAnswer()
    private fun at(now: Long, blocked: Boolean = false, acting: Boolean = false) = slow.at(now, blocked, acting)

    @Test fun nobodyIsAskedToWaitWhileNothingIsExpected() {
        assertEquals(NONE, at(100_000))
        slow.busy(100_000)
        slow.over()
        assertEquals(NONE, at(200_000))
    }

    @Test fun afterThreeSecondsItSaysSoAndEverySignOfLifeStartsAnew() {
        slow.busy(1000)
        assertEquals(NONE, at(3900))
        assertEquals(WAIT, at(4000))
        assertEquals(WAIT, at(4500))
        slow.busy(5000)
        assertEquals(NONE, at(5500))
        assertEquals(WAIT, at(8000))
        slow.over()
        assertEquals(NONE, at(8500))
    }

    @Test fun nobodyWaitsWhileTheAssistantSpeaksOrThePhoneAsks() {
        slow.busy(0)
        for (now in 0L..30_000L step 500) assertEquals(NONE, at(now, blocked = true))
        assertEquals(NONE, at(32_500))
        assertEquals(WAIT, at(33_000))
        assertEquals(NONE, at(33_500, blocked = true))
    }

    @Test fun anAnswerThatNeverComesIsSaidOnce() {
        slow.busy(0)
        assertEquals(WAIT, at(19_500))
        assertEquals(AGAIN, at(20_000))
        assertEquals(NONE, at(20_500))
        // A slow action of the phone is not lost.
        slow.busy(30_000)
        assertEquals(WAIT, at(80_000, acting = true))
    }

    @Test fun theVoiceItselfStartsTheTimeButACoughDoesNot() {
        repeat(9) { slow.voice(it * 40L) }
        assertEquals(NONE, at(10_000))
        repeat(9) { slow.voice(20_000 + it * 40L) }
        assertEquals("two coughs are no word", NONE, at(30_000))
        repeat(50) { slow.voice(40_000 + it * 40L) }
        assertEquals(NONE, at(41_960 + 2999))
        assertEquals(WAIT, at(41_960 + 3000))
    }
}
