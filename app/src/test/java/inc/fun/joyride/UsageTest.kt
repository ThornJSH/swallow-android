package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.*
import inc.`fun`.joyride.skydive.ScreenChange.Kind
import org.junit.Assert.*
import org.junit.Test
import java.nio.IntBuffer
import kotlin.math.PI
import kotlin.math.sin

/** What keeps the use of the API low: unchanged screens and silent sessions. */
class UsageTest {
    private val w = 64
    private val h = 140
    private val stride = 70
    private class Screen(w: Int, h: Int, val stride: Int) {
        val pixels = IntArray(stride * h) { it % 251 }
        fun box(l: Int, t: Int, r: Int, b: Int, color: Int) { for (y in t until b) for (x in l until r) pixels[y * stride + x] = color }
        val buffer: IntBuffer get() = IntBuffer.wrap(pixels)
    }
    private fun part(l: Int, t: Int, r: Int, b: Int) = Part(l / 64f, t / 140f, r / 64f, b / 140f)

    @Test fun onlyTheMovingPointerIsNotAChange() {
        val change = ScreenChange()
        val screen = Screen(w, h, stride)
        assertEquals("nothing was sent yet", Kind.CHANGED, change.compare(screen.buffer, stride, w, h, emptyList()))
        val bird = part(20, 40, 32, 52)
        screen.box(20, 40, 32, 52, 1)
        change.sent(screen.buffer, stride, w, h, listOf(bird))
        assertEquals(Kind.SAME, change.compare(screen.buffer, stride, w, h, listOf(bird)))
        // A wing beat in the same place.
        screen.box(22, 42, 30, 50, 2)
        assertEquals(Kind.SAME, change.compare(screen.buffer, stride, w, h, listOf(bird)))
        // It flies elsewhere. The old place is empty again.
        screen.box(20, 40, 32, 52, 3)
        screen.box(2, 100, 14, 112, 1)
        assertEquals(Kind.SAME, change.compare(screen.buffer, stride, w, h, listOf(part(2, 100, 14, 112))))
        assertEquals(Kind.CHANGED, change.compare(screen.buffer, stride, w, h, emptyList()))
    }

    @Test fun anyOtherPixelIsAChange() {
        val change = ScreenChange()
        val bird = listOf(part(20, 40, 32, 52))
        val before = Screen(w, h, stride)
        change.sent(before.buffer, stride, w, h, bird)
        for ((x, y) in listOf(0 to 0, 63 to 139, 18 to 45, 34 to 45, 25 to 38, 25 to 54)) {
            val after = Screen(w, h, stride)
            after.box(x, y, x + 1, y + 1, -7)
            assertEquals("$x, $y", Kind.CHANGED, change.compare(after.buffer, stride, w, h, bird))
        }
        // The space after each row is not part of the picture.
        val padded = Screen(w, h, stride)
        padded.box(64, 0, 70, 140, -7)
        assertEquals(Kind.SAME, change.compare(padded.buffer, stride, w, h, bird))
        assertEquals("a turned screen", Kind.CHANGED, change.compare(before.buffer, h, h, 60, bird))
        change.forget()
        assertEquals(Kind.CHANGED, change.compare(before.buffer, stride, w, h, bird))
    }

    @Test fun aBlinkingTextCursorIsNotAChange() {
        val change = ScreenChange()
        val none = emptyList<Part>()
        val caret = 4 to 20
        change.sent(Screen(w, h, stride).buffer, stride, w, h, none)
        fun kind(limit: Pair<Int, Int>?, vararg box: Int) = Screen(w, h, stride).let {
            for (i in box.indices step 4) it.box(box[i], box[i + 1], box[i + 2], box[i + 3], -7)
            change.compare(it.buffer, stride, w, h, none, limit)
        }
        assertEquals(Kind.CARET, kind(caret, 30, 60, 33, 78))
        assertEquals("no text field", Kind.CHANGED, kind(null, 30, 60, 33, 78))
        assertEquals("a letter", Kind.CHANGED, kind(caret, 30, 60, 38, 78))
        assertEquals("the cursor moved", Kind.CHANGED, kind(caret, 30, 60, 33, 78, 36, 60, 39, 78))
        assertEquals("taller than a line", Kind.CHANGED, kind(caret, 30, 60, 33, 100))
        assertEquals("something else too", Kind.CHANGED, kind(caret, 30, 60, 33, 78, 2, 2, 3, 3))
        assertEquals(Kind.SAME, kind(caret))
    }

    @Test fun aThinChangeCountsOnceItStays() {
        fun pictures(kind: (Long) -> Kind): List<Long> {
            val schedule = PictureSchedule()
            val wait = CaretWait()
            var seen: Kind? = null
            return (0L..60_000L step 100).filter { now ->
                val next = kind(now)
                // A frame arrives only when something changed.
                if (schedule.ready(now) && next != seen) { seen = next; if (wait.seen(next, now)) schedule.changed() }
                if (wait.stayed(now)) schedule.changed()
                schedule.due(now, 1).also { if (it) { schedule.sent(now); wait.sent() } }
            }
        }
        assertEquals("blinking", listOf(300L, 20_300L, 40_300L), pictures { if (it / 500 % 2 == 0L) Kind.SAME else Kind.CARET })
        val thin = pictures { if (it < 5000) Kind.SAME else Kind.CARET }
        assertTrue("$thin", 5900L in thin)
        assertTrue(5000L in pictures { if (it == 5000L) Kind.CHANGED else Kind.SAME })
    }

    @Test fun theEndForSilenceCanBeSwitchedOff() {
        val quiet = QuietEnd(Long.MAX_VALUE, 0)
        assertFalse(quiet.due(3_600_000, false))
        assertTrue(QuietEnd(180_000, 0).due(180_000, false))
    }

    @Test fun recentPlacesOfThePointerCountToo() {
        var now = 0L
        val own = OwnParts { now }
        assertTrue(own.recent().isEmpty())
        val a = part(0, 0, 1, 1)
        val b = part(5, 5, 6, 6)
        own.put(listOf(a))
        now = 10_000
        assertEquals("a resting pointer stays known", listOf(a), own.recent())
        own.put(listOf(b))
        assertEquals(listOf(a, b), own.recent())
        now = 10_601
        assertEquals(listOf(b), own.recent())
        own.put(emptyList())
        now = 12_000
        assertTrue(own.recent().isEmpty())
    }

    @Test fun aStillScreenUnderAMovingPointerIsOnlyRefreshed() {
        // The rule of GeminiScreen: a frame is compared before it can make a picture due.
        fun sent(changes: (Long) -> Boolean): List<Long> {
            val schedule = PictureSchedule()
            return (0L..60_000L step 100).filter { now ->
                if (schedule.ready(now) && changes(now)) schedule.changed()
                schedule.due(now, 1).also { if (it) schedule.sent(now) }
            }
        }
        assertEquals("every frame counted, as before", 60, sent { true }.size)
        assertEquals("the pointer no longer counts", listOf(300L, 20_300L, 40_300L), sent { false })
        assertTrue("a real change still goes out at once", 5000L in sent { it == 5000L })
    }

    @Test fun aSessionEndsOnlyWhenNobodyUsesIt() {
        val quiet = QuietEnd(90_000, 1000)
        assertFalse(quiet.due(90_999, false))
        assertTrue(quiet.due(91_000, false))
        quiet.active(50_000)
        assertFalse(quiet.due(139_999, false))
        assertTrue(quiet.due(140_000, false))
        // A reply that plays, or a question on the screen, starts the time again when it is over.
        assertFalse(quiet.due(140_000, true))
        assertFalse(quiet.due(229_000, false))
        assertTrue(quiet.due(230_000, false))
    }

    @Test fun anActionOrAVoiceKeepsItOpen() {
        val quiet = QuietEnd(90_000, 0)
        quiet.acting(80_000)
        assertFalse(quiet.due(100_000, false))
        quiet.acted(110_000)
        assertFalse(quiet.due(199_000, false))
        assertTrue(quiet.due(200_000, false))
        quiet.voice(199_500)
        assertFalse("still speaking", quiet.due(202_000, false))
        assertTrue(quiet.due(202_500, false))
        // An answer that never came can't hold it open for ever.
        quiet.acting(300_000)
        for (now in 300_000L until 420_000 step 1000) assertFalse(quiet.due(now, false))
        assertTrue(quiet.due(420_000 + 90_000, false))
    }

    private fun tone(level: Double) = ByteArray(1280).also { bytes ->
        for (i in 0 until 640) {
            val v = (level * sin(2 * PI * i * 200 / 16000)).toInt()
            bytes[2 * i] = v.toByte()
            bytes[2 * i + 1] = (v shr 8).toByte()
        }
    }

    @Test fun aVoiceStandsOutFromSteadyNoise() {
        val level = VoiceLevel()
        repeat(250) { assertFalse(level.heard(ByteArray(1280))) }
        assertFalse("one click", level.heard(tone(9000.0)))
        repeat(20) { level.heard(ByteArray(1280)) }
        assertTrue((0 until 10).map { level.heard(tone(3000.0)) }.last())
        // A fan starts. It counts for a few seconds, until it is known as the noise of the room.
        repeat(220) { level.heard(tone(1500.0)) }
        repeat(50) { assertFalse(level.heard(tone(1500.0))) }
        assertTrue((0 until 10).map { level.heard(tone(8000.0)) }.last())
    }

    @Test fun onlyWordsAndActionsKeepASessionLively() {
        fun lively(text: String) = GeminiMessage(text).lively
        assertTrue(lively("""{"serverContent":{"inputTranscription":{"text":"설정"}}}"""))
        assertTrue(lively("""{"serverContent":{"modelTurn":{"parts":[{"text":"x"}]}}}"""))
        assertTrue(lively("""{"toolCall":{"functionCalls":[{"id":"1","name":"look"}]}}"""))
        assertTrue(GeminiMessage("""{"toolCall":{"functionCalls":[]}}""").action)
        assertTrue(GeminiMessage("""{"toolCallCancellation":{"ids":["1"]}}""").stopped)
        for (quiet in listOf("""{"serverContent":{"inputTranscription":{"text":" <noise> ."}}}""", """{"setupComplete":{}}""",
            """{"serverContent":{"turnComplete":true}}""", """{"usageMetadata":{"totalTokenCount":5}}""",
            """{"sessionResumptionUpdate":{"newHandle":"h","resumable":true}}""")) assertFalse(quiet, lively(quiet))
    }

    @Test fun theOldModelsStayFirstAndTheNewestIsListed() {
        assertEquals(listOf("gemini-3.8-live", "gemini-4-live", "gemini-live-1"), GeminiKey.MODELS)
        assertEquals("gemini-3.8-live", GeminiKey.DEFAULT_MODEL)
    }
}
