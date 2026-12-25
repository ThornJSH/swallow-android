package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.LookWait
import inc.`fun`.joyride.skydive.LookWait.Verdict
import org.junit.Assert.*
import org.junit.Test

/** When words that are not on a page may be called missing. Made-up times, no app's name and no real page. */
class LookWaitTest {
    private class Page(val print: Int?, val whole: Boolean = true, val loading: Boolean = false)
    /** Looks every `pace` ms after a step, as SkydiveSteps does, until it is decided. Returns the verdict and when it came. */
    private fun decide(pace: Long, page: (Long) -> Page): Pair<Verdict, Long> {
        val wait = LookWait(5000, 10_000, LookWait.LOOKS_AFTER_STEP)
        var now = pace
        while (now < 60_000) {
            val seen = page(now)
            wait.look(now, seen.print, seen.whole, seen.loading)
            val verdict = wait.verdict(now)
            if (verdict != Verdict.WAIT) return verdict to now
            now += pace
        }
        return Verdict.WAIT to now
    }

    @Test fun aFinishedPageIsGivenUpAsSoonAsBefore() {
        val (verdict, at) = decide(230) { Page(1) }
        assertEquals(Verdict.MISSING, verdict)
        assertTrue("$at", at in 5001..5230)
        assertEquals("a page that finished early", Verdict.MISSING, decide(230) { Page(if (it < 3000) (it / 230).toInt() else 0) }.first)
    }

    @Test fun aSlowPhoneGetsMoreThanThreeLooks() {
        // The search in the settings of the emulator, twice. Reading took up to two seconds, and the result came as the app gave up.
        for (looks in listOf(listOf(888L, 2316, 4616), listOf(872L, 1989, 5010))) {
            val wait = LookWait(5000, 10_000, LookWait.LOOKS_AFTER_STEP)
            for (now in looks) wait.look(now, 4, true, false)
            assertEquals(Verdict.WAIT, wait.verdict(5010))
        }
        assertEquals(Verdict.MISSING, decide(1500) { Page(1) }.first)
    }

    @Test fun aPageThatStillChangesIsLookedAtAgain() {
        val wait = LookWait(5000, 10_000, LookWait.LOOKS_AFTER_STEP)
        for (now in 200L..4800 step 200) wait.look(now, 4, true, false)
        wait.look(5100, 6, true, false)
        assertEquals("two more labels just came", Verdict.WAIT, wait.verdict(5100))
        for (now in 5300L..6100 step 200) wait.look(now, 6, true, false)
        assertEquals("and then nothing for a second", Verdict.MISSING, wait.verdict(6100))
    }

    @Test fun aTurningSignAndAnUnfinishedReadingAreNoAnswer() {
        val (loading, at) = decide(230) { Page(1, loading = it < 7000) }
        assertEquals(Verdict.MISSING, loading)
        assertTrue("what was loading gets a second to come after the sign: $at", at in 7900..8230)
        assertEquals("cut short every time", Verdict.UNSETTLED, decide(1700) { Page(1, whole = false) }.first)
        assertEquals("nothing could be read", Verdict.UNSETTLED, decide(230) { Page(null) }.first)
    }

    @Test fun thereIsAlwaysAnEnd() {
        for (pace in listOf(210L, 700, 2500)) {
            val (verdict, at) = decide(pace) { Page((it / 200).toInt(), loading = true) }
            assertEquals("an advertisement that never stands still", Verdict.UNSETTLED, verdict)
            assertTrue("$at", at <= 10_000 + pace)
        }
    }

    @Test fun theFirstStepIsNotHeldUp() {
        val wait = LookWait(1200, 3700, LookWait.LOOKS)
        for (now in 30L..1250 step 230) wait.look(now, 1, true, false)
        assertEquals(Verdict.MISSING, wait.verdict(1250))
    }
}
