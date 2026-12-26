package inc.`fun`.joyride.skydive

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class ChirpTest {
    private val samples = Chirp.pcm.let { pcm -> IntArray(pcm.size / 2) { (pcm[2 * it].toInt() and 255) or (pcm[2 * it + 1].toInt() shl 8) } }

    @Test fun itIsShortClearAndWithoutAClickAtEitherEnd() {
        assertTrue(samples.size in Chirp.RATE / 10..Chirp.RATE / 5)
        val top = samples.maxOf(::abs)
        assertTrue("$top", top in 15_000..17_000)
        assertTrue(abs(samples.first()) < 200 && abs(samples.last()) < 200)
        // Between two samples a tone moves far. A click would move further than any tone in it can.
        assertTrue(samples.toList().zipWithNext { a, b -> abs(b - a) }.max() < 2 * top)
    }

    @Test fun itsTonesStayWhereOlderEarsHearThem() {
        // Counted from how often the wave passes the middle, in the louder second part.
        val part = samples.slice(Chirp.RATE * 6 / 100 until Chirp.RATE * 14 / 100)
        val hertz = part.zipWithNext().count { (a, b) -> a < 0 != b < 0 } / 2.0 / (part.size.toDouble() / Chirp.RATE)
        assertTrue("$hertz", hertz in 2000.0..3700.0)
    }
}
