package inc.`fun`.joyride.skydive

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** The short "짹" with which the swallow answers to its name. It is calculated here, so there is no recording of
 * somebody else in the app. Two quick sweeps like those of a small bird, low enough for ears that no longer hear high tones. */
internal object Chirp {
    const val RATE = 24000
    /** From and to in Hz, how long and when it begins in seconds, and how loud. */
    private class Sweep(val from: Double, val to: Double, val at: Double, val length: Double, val gain: Double)
    private val sweeps = listOf(Sweep(2300.0, 3500.0, .0, .045, .75), Sweep(3700.0, 1900.0, .06, .085, 1.0))
    private const val LENGTH = .17
    private const val PEAK = .5

    /** PCM16, one channel. */
    val pcm: ByteArray by lazy {
        val sound = DoubleArray((RATE * LENGTH).toInt())
        for (s in sweeps) {
            var turn = 0.0
            val first = (s.at * RATE).toInt()
            val n = (s.length * RATE).toInt()
            for (i in 0 until n) {
                val x = i.toDouble() / n
                turn += 2 * PI * (s.from + (s.to - s.from) * x) / RATE
                // Quick to come and slow to go, without a click at either end.
                val swell = minOf(1.0, x / .12) * exp(-2.2 * x) * minOf(1.0, (1 - x) / .2)
                sound[first + i] += s.gain * swell * (sin(turn) + .22 * sin(2 * turn))
            }
        }
        val top = sound.maxOf { kotlin.math.abs(it) }
        ByteArray(sound.size * 2).also { out ->
            sound.forEachIndexed { i, v ->
                val value = (v / top * PEAK * Short.MAX_VALUE).toInt()
                out[2 * i] = value.toByte()
                out[2 * i + 1] = (value shr 8).toByte()
            }
        }
    }
}
