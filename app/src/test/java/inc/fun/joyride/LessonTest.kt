package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.skydive.LessonWatch.Deed.*
import org.junit.Assert.*
import org.junit.Test

/** Learning mode: what a touch of the user meant, and where the bird sits meanwhile. */
class LessonTest {
    @Test fun theMarkedPlaceIsToldOnce() {
        val watch = LessonWatch(false)
        watch.touched(1000)
        assertEquals(PRESSED, watch.pressed(true, 1100))
        assertTrue(watch.over)
        assertNull(watch.pressed(true, 1110))
        assertNull(watch.left(1500))
        assertNull(watch.compared(true, 2400))
    }

    @Test fun aWrongPressIsToldOnceAndSoIsWhatItDid() {
        val watch = LessonWatch(false)
        watch.touched(1000)
        assertEquals(OTHER, watch.pressed(false, 1100))
        assertNull("told by two parts of one page", watch.pressed(false, 1200))
        assertFalse(watch.over)
        assertNull(watch.compared(true, 2400))
        // The user may still find the right one on the same page.
        assertEquals(PRESSED, watch.pressed(true, 4000))
        val gone = LessonWatch(false)
        assertEquals(OTHER, gone.pressed(false, 1100))
        assertNull(gone.left(1900))
        assertTrue(gone.over)
    }

    @Test fun appsThatSayNothingAreJudgedByTheirPage() {
        val watch = LessonWatch(false)
        watch.touched(1000)
        assertNull("one miss is no news", watch.compared(false, 2400))
        watch.touched(3000)
        assertEquals(BESIDE, watch.compared(false, 4400))
        assertNull(watch.compared(false, 6000))
        assertEquals(CHANGED, watch.compared(true, 9000))
        assertTrue(watch.over)
        assertEquals(CHANGED, LessonWatch(false).left(50))
    }

    @Test fun theFirstTouchOnATextFieldCounts() {
        val watch = LessonWatch(false)
        assertNull("the page moved the focus by itself", watch.focused(true, 500))
        watch.touched(1000)
        assertNull(watch.focused(false, 1100))
        assertEquals(PRESSED, watch.focused(true, 1200))
        assertNull(watch.pressed(true, 1300))
    }

    @Test fun withoutAMarkOnlyAChangeOfThePageCounts() {
        val watch = LessonWatch(false, free = true)
        watch.touched(1000)
        assertNull(watch.compared(false, 2200))
        watch.touched(3000)
        assertNull("nothing is marked, so nothing was missed", watch.compared(false, 4200))
        assertEquals(CHANGED, watch.compared(true, 6200))
        assertNull(watch.compared(true, 8000))
        assertEquals(CHANGED, LessonWatch(false, free = true).left(50))
    }

    @Test fun onlyAFingerMovesThePage() {
        val watch = LessonWatch(true)
        assertNull("a banner that moves by itself", watch.scrolled(1000))
        watch.touched(2000)
        assertEquals(SCROLLED, watch.scrolled(2900))
        assertNull(watch.scrolled(3000))
        assertNull("nobody should swipe here", LessonWatch(false).also { it.touched(1) }.scrolled(100))
    }

    @Test fun theBirdNeverLiesOnThePlace() {
        val d = 2.625f
        val w = 1080f
        val h = 2400f
        var free = 0
        var all = 0
        for (left in 0..1000 step 40) for (top in 0..2300 step 50) for (wide in listOf(80, 200, 500, 1080)) for (high in listOf(60, 150, 400)) {
            val right = minOf(w, left + wide.toFloat())
            val bottom = minOf(h, top + high.toFloat())
            all++
            val p = Perch.at(left.toFloat(), top.toFloat(), right, bottom, w, h, d) ?: continue
            free++
            val b = Perch.body(p.x, p.y, p.mirrored, p.lean, d)
            assertTrue("$left $top $right $bottom", b[2] <= left || b[0] >= right || b[3] <= top || b[1] >= bottom)
            assertTrue(b[0] >= 0 && b[1] >= 0 && b[2] <= w && b[3] <= h)
        }
        assertEquals("room was found everywhere", all, free)
        assertNull(Perch.at(0f, 0f, w, h, w, h, d))
        // Beside a small button, and under a row that is as wide as the screen.
        assertEquals(0f, Perch.at(100f, 500f, 250f, 600f, w, h, d)!!.lean, 0f)
        assertTrue(Perch.at(900f, 500f, 1060f, 600f, w, h, d)!!.mirrored)
        assertTrue(Perch.at(0f, 500f, w, 600f, w, h, d)!!.y > 600f)
        assertTrue(Perch.at(0f, 2280f, w, 2400f, w, h, d)!!.y < 2280f)
    }

    @Test fun aLearnerGetsMoreTime() {
        val quiet = QuietEnd(90_000, 0)
        assertFalse(quiet.due(100_000, false, least = 180_000))
        assertTrue(quiet.due(180_000, false, least = 180_000))
        assertTrue(quiet.due(100_000, false))
        assertFalse(QuietEnd(300_000, 0).due(200_000, false, least = 180_000))
        assertFalse(QuietEnd(Long.MAX_VALUE, 0).due(900_000, false, least = 180_000))
    }
}
