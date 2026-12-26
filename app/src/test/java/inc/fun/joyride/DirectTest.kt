package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Calendar

/** Commands that Android runs by itself, and the log of what was done. */
class DirectTest {
    @Test fun onlyPlainPhoneNumbersReachTheDialer() {
        assertEquals("0511234567", DirectRules.phoneNumber("051-123-4567"))
        assertEquals("+821012345678", DirectRules.phoneNumber(" +82 (10) 1234.5678"))
        for (bad in listOf("*#06#", "*2767*3855#", "12", "", "엄마", "010,1234", "tel:0101234", "010+1234", "1".repeat(21))) assertNull(bad, DirectRules.phoneNumber(bad))
    }

    @Test fun aVolumeStepIsHeardOnEveryPhone() {
        // 15 steps as usual, and the 150 of some phones.
        assertEquals(7, DirectRules.volume("up", -1, 5, 0, 15))
        assertEquals(73, DirectRules.volume("up", -1, 50, 0, 150))
        assertEquals(0, DirectRules.volume("down", -1, 1, 0, 15))
        assertEquals(15, DirectRules.volume("up", -1, 15, 0, 15))
        assertEquals(6, DirectRules.volume("set", 40, 1, 0, 15))
        assertEquals("a call can never be silent", 1, DirectRules.volume("set", 0, 4, 1, 7))
        assertNull(DirectRules.volume("set", 140, 1, 0, 15))
        assertNull(DirectRules.volume("louder", 1, 1, 0, 15))
    }

    @Test fun anAlarmIsExpectedAtItsNextTime() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 23, 8, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        fun at(hour: Int, minute: Int, vararg days: Int) = Calendar.getInstance().apply { timeInMillis = DirectRules.nextTime(hour, minute, days.toList(), now) }
        assertEquals(23, at(8, 1).get(Calendar.DAY_OF_MONTH))
        assertEquals(24, at(8, 0).get(Calendar.DAY_OF_MONTH))
        assertEquals(28, at(9, 0, Calendar.MONDAY).get(Calendar.DAY_OF_MONTH))
        assertEquals(30, at(7, 0, Calendar.WEDNESDAY).get(Calendar.DAY_OF_MONTH))
    }

    @Test fun aPlaceCannotChangeTheAddressOfAMap() {
        val maps = DirectRules.maps("", "부산역 & 1번 출구?x=1#y", "transit", "a.b")
        assertEquals(listOf("com.nhn.android.nmap", "net.daum.android.map", "com.google.android.apps.maps", null), maps.map { it.app })
        for (map in maps) {
            assertFalse(map.address, map.address.contains(' ') || map.address.contains('#') || map.address.contains("x=1"))
            assertTrue(map.address, map.address.contains("%EB%B6%80%EC%82%B0%EC%97%AD%20%26%201"))
        }
        assertTrue(maps[0].address.endsWith("&appname=a.b"))
        assertTrue(maps[2].address.endsWith("&travelmode=transit"))
        assertEquals(1, DirectRules.maps("kakao", "부산역", "", "a.b").size)
    }

    @Test fun theLogKeepsOnlyFixedWords() {
        val file = File.createTempFile("actions", "log")
        var now = 1000L
        val log = ActionLog(file) { now++ }
        log.add("open_app", "ok", 120)
        log.add("010-1234-5678", "ok")
        log.add("type", "안녕하세요")
        log.add("click", "not found")
        log.add("session_end", "quiet", 90_000)
        val read = log.read()
        assertEquals(listOf("session_end", "open_app"), read.map { it.name })
        assertEquals(1000L, read[1].time)
        assertEquals(120L, read[1].ms)
        repeat(3000) { log.add("click", "ok", 5) }
        assertTrue("${file.length()}", file.length() < 45_000)
        assertTrue(log.read().size >= 400)
        log.clear()
        assertTrue(log.read().isEmpty())
    }

    @Test fun everyWordOfTheEngineHasAText() {
        val engine = File("../kernel/runtime/skydive").takeIf { it.isDirectory } ?: File("kernel/runtime/skydive")
        val names = Regex("declare\\('([a-z_]+)'").findAll(File(engine, "gemini.mjs").readText()).map { it.groupValues[1] }.toSet() +
            "task_done" + listOf("direct.mjs", "steps.mjs", "teach.mjs").flatMap { file -> Regex("(?:\\{name|log):'([a-z_]+)'")
                .findAll(File(engine, file).readText()).map { it.groupValues[1] } }
        assertTrue("$names", names.containsAll(listOf("click", "control_media", "tap_text", "do_steps", "wait_for", "go_back")))
        for (name in names) assertNotNull(name, LogWords.name(name))
        // Both of the words left out below reach the log as "not_found".
        val problems = File(engine, "steps.mjs").readText().substringAfter("stepProblems = {").substringBefore("};")
        for (code in Regex("(?m)^  ([a-z_]+):").findAll(problems).map { it.groupValues[1] }.filter { it !in listOf("no_app", "unsettled") })
            assertNotNull(code, LogWords.result("tap_text", code))
        for (deed in LessonWatch.Deed.entries) assertNotNull(deed.name, LogWords.result("user_touch", deed.name.lowercase()))
        for (name in listOf("user_touch", "teach_on", "teach_off", "waits_for_you", "silent_stop", "slow_answer", "called", "rest", "stop_key")) assertNotNull(name, LogWords.name(name))
        for (how in listOf("name", "press", "near")) assertNotNull(how, LogWords.result("called", how))
        assertNotNull(LogWords.result("click", "uncalled"))
        assertNotNull(LogWords.result("click", "teaching"))
        for (word in listOf("wait", "again")) assertNotNull(word, LogWords.result("slow_answer", word))
        for (word in listOf("asked", "told")) assertNotNull(word, LogWords.result("waits_for_you", word))
        // The user pressed, and the page changed. That is not "not pressed because the screen changed".
        assertEquals(R.string.log_touch_changed, LogWords.result("user_touch", "changed"))
        assertEquals(R.string.log_touch_changed, LogWords.result("user_touch", "moved"))
        assertEquals(R.string.log_result_changed, LogWords.result("tap_text", "changed"))
    }

    @Test fun nothingButFixedWordsReachesTheLogThatIsCopied() {
        val file = File.createTempFile("actions", ".log")
        val log = ActionLog(file) { 1000L }
        for (text in listOf("110-000-000000", "안녕하세요", "Kim", "a b", "key:AIza", "ok\nclick", "")) {
            log.add(text, "ok")
            log.add("click", text)
        }
        assertTrue(log.read().isEmpty())
        log.add("click", "ok", 1200)
        assertEquals(1, log.read().size)
        file.delete()
    }
}
