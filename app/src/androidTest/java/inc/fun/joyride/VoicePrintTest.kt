package inc.`fun`.joyride

import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.OwnerVoice
import inc.`fun`.joyride.skydive.VoicePrint
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** The library and the weights are in the app and fit together. How well it tells people apart is measured elsewhere. */
class VoicePrintTest {
    @Test fun theComparisonRunsOnThisPhone() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val voice = VoicePrint.open { assets.open("voice/voiceprint.bin").use { it.readBytes() } }!!
        fun sound(pitch: Double, chunks: Int) = ShortArray(640 * chunks) { i -> ((1..20).sumOf { sin(2 * PI * it * pitch * i / 16000) / it } * 4000 * sin(i / 2000.0)).toInt().toShort() }
        voice.use {
            assertNull(it.describe(sound(120.0, 3)))
            val low = it.describe(sound(120.0, 30))!!
            assertEquals(1f, OwnerVoice.alike(low, low), .001f)
            assertTrue(OwnerVoice.alike(low, it.describe(sound(230.0, 30))!!) < .9f)
            val began = System.nanoTime()
            repeat(5) { _ -> it.describe(sound(120.0, 30)) }
            android.util.Log.i("Joyride", "One comparison takes ${(System.nanoTime() - began) / 5_000_000} ms")
        }
        assertNull(voice.describe(sound(120.0, 30)))
        assertNull(VoicePrint.open { ByteArray(100) })
    }
}
