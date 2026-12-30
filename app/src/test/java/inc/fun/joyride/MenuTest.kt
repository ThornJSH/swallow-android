package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.skydive.MenuChoice.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class MenuTest {
    @Test fun theMenuHoldsOnlyWhatMakesSenseNow() {
        assertEquals(listOf(MUTE, END), MenuChoice.now(connected = false, paused = false, acting = false, muted = false, drawn = false))
        assertEquals(listOf(PAUSE, MUTE, END), MenuChoice.now(true, false, false, false, false))
        assertEquals(listOf(PAUSE, UNMUTE, END), MenuChoice.now(true, false, false, true, false))
        assertEquals(listOf(STOP, PAUSE, MUTE, ERASE, END), MenuChoice.now(true, false, true, false, true))
        assertEquals(listOf(PAUSE, END), MenuChoice.now(true, false, false, null, false))
        for (acting in listOf(true, false)) for (drawn in listOf(true, false))
            assertEquals(listOf(RESUME, END), MenuChoice.now(true, true, acting, true, drawn))
        assertEquals(listOf(END), MenuChoice.now(true, false, true, false, true, shut = true))
        assertEquals(listOf(SHOW, END), MenuChoice.now(true, false, true, false, true, shut = true, mayShow = true))
        assertEquals(listOf(PAUSE, MUTE, TEACH, END), MenuChoice.now(true, false, false, false, false, teaching = false))
        assertEquals(listOf(STOP, PAUSE, MUTE, HELP, END), MenuChoice.now(true, false, true, false, false, teaching = true))
        assertEquals(listOf(RESUME, END), MenuChoice.now(true, true, false, false, false, teaching = true))
        // Writing is offered once there is somebody to read it, and speaking to whoever wrote and has a microphone.
        assertEquals(listOf(WRITE, STOP, PAUSE, MUTE, TEACH, END), MenuChoice.now(true, false, true, false, false, teaching = false, writing = false))
        assertEquals(listOf(WRITE, PAUSE, TALK, TEACH, END), MenuChoice.now(true, false, false, true, false, teaching = false, writing = true))
        assertEquals(listOf(WRITE, PAUSE, TEACH, END), MenuChoice.now(true, false, false, null, false, teaching = false, writing = true))
        assertEquals(listOf(UNMUTE, END), MenuChoice.now(false, false, false, true, false, writing = true))
        assertEquals(listOf(RESUME, END), MenuChoice.now(true, true, false, false, false, writing = true))
        assertEquals(listOf(END), MenuChoice.now(true, false, false, false, false, shut = true, writing = true))
    }

    @Test fun theMenuStaysWholeOnTheScreen() {
        fun at(left: Float, top: Float) = SkydiveMenu.menuAt(left, top, left + 40, top + 50, 300, 400, 1000, 60, 1900, 10)
        assertEquals(370 to 560, at(500f, 500f))
        assertEquals(10 to 560, at(0f, 500f))
        assertEquals(690 to 560, at(960f, 500f))
        // No room under the swallow, so it opens over it.
        assertEquals(370 to 1290, at(500f, 1700f))
        // Neither under nor over, for example on a phone on its side.
        assertEquals(60, SkydiveMenu.menuAt(500f, 200f, 540f, 250f, 300, 400, 1000, 60, 450, 10).second)
    }

    @Test fun aSessionCountsWhatItSentAndLeavesOutPauses() {
        var now = 0L
        val count = UsageCount { now }
        assertEquals(UsageLog.Sums(), count.take())
        count.begin()
        now = 10_000
        repeat(3) { count.picture() }
        count.sent(1280)
        count.heard(48_000, 24_000)
        assertEquals(UsageLog.Sums(1, 10_000, 3, 40, 1000, 0), count.take())
        count.pause(true)
        now = 70_000
        assertEquals(UsageLog.Sums(), count.take())
        count.pause(false)
        now = 75_000
        assertEquals(15_000, count.spentMs())
        // The number grows during a turn. Only its last one counts.
        count.tokens(100, false)
        count.tokens(250, false)
        count.tokens(0, true)
        count.tokens(40, true)
        count.tokens(7, false)
        assertEquals(UsageLog.Sums(0, 5_000, 0, 0, 0, 290), count.take())
        now = 76_000
        assertEquals(UsageLog.Sums(0, 1_000, 0, 0, 0, 7), count.take(last = true))
        now = 99_000
        assertEquals(UsageLog.Sums(), count.take(last = true))
    }

    @Test fun daysAddUpAndOldOnesGo() {
        val file = File.createTempFile("usage", ".txt").apply { deleteOnExit() }
        var day = LocalDate.of(2026, 12, 23)
        val log = UsageLog(file) { day }
        assertEquals(UsageLog.Sums(), log.today())
        log.add(UsageLog.Sums(1, 1000, 2, 3, 4, 5))
        log.add(UsageLog.Sums(1, 500))
        log.add(UsageLog.Sums())
        assertEquals(UsageLog.Sums(2, 1500, 2, 3, 4, 5), log.today())
        day = day.plusDays(6)
        log.add(UsageLog.Sums(1, 7))
        assertEquals(listOf(29, 23), log.week().map { it.date.dayOfMonth })
        assertEquals(1507, log.month().ms)
        day = day.plusDays(3)
        assertEquals(UsageLog.Sums(), log.today())
        assertEquals(1, log.week().size)
        assertEquals(0, log.month().ms)
        repeat(80) { log.add(UsageLog.Sums(1, 1)); day = day.plusDays(1) }
        assertEquals(62, log.read().size)
        // A damaged line is left out and does not hide the others.
        file.appendText("2026-13-40 1 1 1 1 1 1\nx\n2026-12-01 1 -5 1 1 1 1\n")
        assertEquals(62, log.read().size)
        log.clear()
        assertTrue(log.read().isEmpty())
    }

    @Test fun usageComesFromTheMessagesThatGoogleSends() {
        val message = GeminiMessage("""{"serverContent":{"turnComplete":true},"usageMetadata":{"totalTokenCount":600,"thoughtsTokenCount":52}}""")
        assertEquals(652, message.tokens)
        assertTrue(message.turnOver)
        val plain = GeminiMessage("""{"serverContent":{"outputTranscription":{"text":"네"}}}""")
        assertEquals(0, plain.tokens)
        assertFalse(plain.turnOver)
    }
}
