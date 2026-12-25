package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.skydive.OwnerVoice.News.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

class OwnerVoiceTest {
    private companion object { const val ME = 1000; const val YOU = 2000; const val CHUNK = 1280 }
    /** A pretend voice is a height. The pretend comparison says how much of which height is in a piece. */
    private fun chunk(voice: Int, mark: Int = 0) = ByteArray(CHUNK) { i ->
        val v = if (i / 2 == 0) mark else if (i / 2 % 2 == 0) voice else -voice
        (if (i % 2 == 0) v else v shr 8).toByte()
    }
    private fun describe(pcm: ShortArray): FloatArray? {
        val parts = FloatArray(4)
        for (s in pcm) when (s.toInt()) { ME -> parts[0]++; YOU -> parts[1]++ }
        val n = sqrt(parts.map { it * it }.sum())
        return if (n == 0f) null else FloatArray(4) { parts[it] / n }
    }
    private inner class Phone(behind: () -> Boolean = { false }) {
        val out = mutableListOf<ByteArray>()
        val news = mutableListOf<OwnerVoice.News>()
        var assistant = false
        var awaited = false
        val voice = OwnerVoice(::describe, { pcm, _ -> out.add(pcm) }, behind, { assistant }, { awaited }, { news.add(it) })
        private var serial = 0
        /** Says something and returns how many of its chunks came out as they were. */
        fun say(who: Int, chunks: Int, rest: Int = 20): Int {
            val spoken = List(chunks) { chunk(who, ++serial) }
            spoken.forEach(voice::hear)
            quiet(rest)
            return came(spoken)
        }
        fun came(spoken: List<ByteArray>) = spoken.count { s -> out.any { it.contentEquals(s) } }
        fun quiet(chunks: Int) = repeat(chunks) { voice.hear(ByteArray(CHUNK)) }
        fun learn() { quiet(10); assertEquals(40, say(ME, 40)); voice.understood(); quiet(1); assertEquals(listOf(LEARNED), news) }
    }

    @Test fun onlyTheFirstVoiceGetsThrough() {
        val phone = Phone()
        phone.learn()
        assertEquals(0, phone.say(YOU, 50))
        assertEquals(50, phone.say(ME, 50))
        for (short in listOf(6, 10, 14, 15, 16, 22, 30, 31, 45, 46)) {
            assertEquals("$short", short, phone.say(ME, short))
            assertEquals("$short", 0, phone.say(YOU, short))
        }
    }

    @Test fun nobodyIsHeldBackUntilAVoiceIsKnown() {
        val phone = Phone()
        phone.quiet(10)
        // Too short to know anybody by it.
        assertEquals(6, phone.say(YOU, 6))
        phone.voice.understood()
        phone.quiet(1)
        assertEquals(emptyList<Any>(), phone.news)
        assertEquals(40, phone.say(ME, 40))
        phone.voice.understood()
        phone.quiet(1)
        assertEquals(listOf(LEARNED), phone.news)
        assertEquals(0, phone.say(YOU, 40))
    }

    @Test fun aNoiseThatNobodyAnsweredIsNotTheOwner() {
        val phone = Phone()
        phone.quiet(10)
        phone.say(YOU, 40, rest = 90)
        assertEquals(40, phone.say(ME, 40))
        phone.voice.understood()
        phone.quiet(1)
        assertEquals(listOf(LEARNED), phone.news)
        assertEquals(40, phone.say(ME, 40))
        assertEquals(0, phone.say(YOU, 40))
    }

    @Test fun theAssistantItselfIsNeverTheOwner() {
        val phone = Phone()
        phone.quiet(10)
        phone.assistant = true
        assertEquals(40, phone.say(YOU, 40))
        phone.voice.understood()
        phone.assistant = false
        phone.quiet(1)
        assertEquals(emptyList<Any>(), phone.news)
        assertEquals(40, phone.say(ME, 40))
        phone.voice.understood()
        phone.quiet(1)
        assertEquals(0, phone.say(YOU, 40))
        // Once a voice is known, it can also speak over the assistant.
        phone.assistant = true
        assertEquals(40, phone.say(ME, 40))
        assertEquals(0, phone.say(YOU, 40))
    }

    @Test fun theOwnerKeepsTheFirstWordAfterSomebodyElse() {
        val phone = Phone()
        phone.learn()
        val you = List(35) { chunk(YOU, 5000 + it) }
        val me = List(35) { chunk(ME, 6000 + it) }
        (you + me).forEach(phone.voice::hear)
        phone.quiet(20)
        assertEquals(35, phone.came(me))
        // At the change itself some of the other voice can come along. That is less than a second.
        assertTrue("${phone.came(you)}", phone.came(you) < 25)
    }

    @Test fun whatIsHeldBackBecomesSilenceOfTheSameLength() {
        val phone = Phone()
        phone.learn()
        val before = phone.out.size
        phone.say(YOU, 40)
        assertEquals(60, phone.out.size - before)
        assertTrue(phone.out.drop(before).all { it.size == CHUNK && it.all { b -> b == 0.toByte() } })
        assertEquals(40, phone.voice.refused)
    }

    @Test fun speechLeavesInOrderAndWaitsOnlyWhileItIsCompared() {
        val phone = Phone()
        phone.learn()
        val me = List(80) { chunk(ME, 100 + it) }
        val waited = mutableListOf<Int>()
        for ((i, c) in me.withIndex()) { phone.voice.hear(c); waited.add(i + 1 - phone.came(me.take(i + 1))) }
        assertTrue("${waited.max()}", waited.max() <= 2 * OwnerVoice.BLOCK)
        phone.quiet(8)
        val sent = phone.out.mapNotNull { o -> me.indexOfFirst { it.contentEquals(o) }.takeIf { it >= 0 } }
        assertEquals(me.indices.toList(), sent.distinct())
        assertEquals(sent.sorted(), sent)
    }

    @Test fun theMicrophoneGoesOffInTheMiddleOfAWord() {
        val phone = Phone()
        phone.learn()
        val me = List(20) { chunk(ME, 100 + it) }
        me.forEach(phone.voice::hear)
        assertEquals(0, phone.came(me))
        phone.voice.finish()
        assertEquals(20, phone.came(me))
    }

    @Test fun anotherVoiceCanTakeThePlace() {
        val phone = Phone()
        phone.learn()
        assertEquals(0, phone.say(YOU, 40))
        phone.voice.again()
        assertEquals(40, phone.say(YOU, 40))
        phone.voice.understood()
        phone.quiet(1)
        assertEquals(listOf(LEARNED, OTHER, LEARNED), phone.news)
        assertEquals(0, phone.say(ME, 40))
        assertEquals(40, phone.say(YOU, 40))
    }

    @Test fun aPersonWhoIsNotHeardLearnsWhyButNotAllTheTime() {
        val phone = Phone()
        phone.learn()
        phone.say(YOU, 45)
        assertEquals(1, phone.news.count { it == OTHER })
        repeat(8) { phone.say(YOU, 45) }
        assertEquals(1, phone.news.count { it == OTHER })
        phone.say(ME, 20)
        repeat(3) { phone.say(YOU, 45) }
        // Not again within a minute.
        assertEquals(1, phone.news.count { it == OTHER })
        phone.quiet(1500)
        repeat(3) { phone.say(YOU, 45) }
        assertEquals(2, phone.news.count { it == OTHER })
    }

    @Test fun evenOneShortWordIsNotLostWithoutASign() {
        val phone = Phone()
        phone.learn()
        phone.say(YOU, 8)
        assertEquals(listOf(LEARNED, OTHER), phone.news)
        assertEquals(8, phone.voice.lostChunks)
        assertFalse(phone.voice.lostNearly)
        // Others who talk to each other are no reason to say it again and again.
        repeat(5) { phone.say(YOU, 8) }
        assertEquals(1, phone.news.count { it == OTHER })
        // While an answer is awaited every one counts, but not twice within three seconds.
        phone.awaited = true
        phone.quiet(75)
        phone.say(YOU, 8)
        assertEquals(2, phone.news.count { it == OTHER })
        phone.say(YOU, 8)
        assertEquals(2, phone.news.count { it == OTHER })
        phone.quiet(75)
        phone.say(YOU, 8)
        assertEquals(3, phone.news.count { it == OTHER })
        // What was heard needs no sign, and neither does a cough.
        phone.quiet(75)
        phone.say(ME, 8)
        phone.say(YOU, 3)
        assertEquals(3, phone.news.count { it == OTHER })
    }

    @Test fun theAssistantOutOfTheSpeakerIsNobodyWhoIsNotHeard() {
        val phone = Phone()
        phone.learn()
        phone.assistant = true
        repeat(3) { assertEquals(0, phone.say(YOU, 60)) }
        assertEquals(listOf(LEARNED), phone.news)
        assertEquals(180, phone.voice.refused)
    }

    @Test fun theLogCanTellACloseVoiceFromAStrangeOne() {
        fun like(alike: Float) = floatArrayOf(alike, sqrt(1 - alike * alike), 0f, 0f)
        val needed = OwnerVoice.needed(2f, 1.6f)
        for ((alike, nearly) in listOf(needed - .03f to true, needed - .2f to false)) {
            var now = like(1f)
            val voice = OwnerVoice({ now }, { _, _ -> })
            repeat(10) { voice.hear(ByteArray(CHUNK)) }
            repeat(40) { voice.hear(chunk(ME)) }
            repeat(20) { voice.hear(ByteArray(CHUNK)) }
            voice.understood()
            voice.hear(ByteArray(CHUNK))
            now = like(alike)
            repeat(30) { voice.hear(chunk(YOU)) }
            repeat(20) { voice.hear(ByteArray(CHUNK)) }
            assertEquals(30, voice.lostChunks)
            assertEquals("$alike", nearly, voice.lostNearly)
        }
    }

    @Test fun aSlowPhoneComparesLessOften() {
        var late = false
        var asked = 0
        val voice = OwnerVoice({ asked++; describe(it) }, { _, _ -> }, { late })
        repeat(10) { voice.hear(ByteArray(CHUNK)) }
        repeat(40) { voice.hear(chunk(ME)) }
        repeat(20) { voice.hear(ByteArray(CHUNK)) }
        voice.understood()
        fun cost(): Int { asked = 0; repeat(150) { voice.hear(chunk(ME)) }; repeat(20) { voice.hear(ByteArray(CHUNK)) }; return asked }
        val usual = cost()
        late = true
        val less = cost()
        assertTrue("$less of $usual", less < usual * 3 / 4 && less > 2)
    }

    @Test fun shorterWordsNeedLessLikeness() {
        for (learned in listOf(1f, 3f, 12f)) {
            assertTrue(OwnerVoice.needed(.2f, learned) < OwnerVoice.needed(.6f, learned))
            assertTrue(OwnerVoice.needed(.6f, learned) < OwnerVoice.needed(1.2f, learned))
            assertEquals(OwnerVoice.needed(1f, learned), OwnerVoice.needed(3f, learned), 0f)
        }
    }

    @Test fun aVoiceThatIsHardlyKnownNeedsLessLikeness() {
        for (said in listOf(.2f, .5f, 1.2f)) {
            assertTrue(OwnerVoice.needed(said, .5f) < OwnerVoice.needed(said, 2f))
            assertTrue(OwnerVoice.needed(said, 2f) < OwnerVoice.needed(said, 6f))
            assertEquals(OwnerVoice.needed(said, 6f), OwnerVoice.needed(said, 12f), 0f)
        }
    }

    /** The first word was short and later sentences sound a little different. What got through teaches the voice. */
    @Test fun aVoiceIsLearnedFurtherFromItsLaterSentences() {
        fun turned(by: Double) = floatArrayOf(Math.cos(by).toFloat(), Math.sin(by).toFloat(), 0f, 0f)
        var now = turned(0.0)
        val out = mutableListOf<Boolean>()
        val voice = OwnerVoice({ now }, { pcm, _ -> out.add(pcm.any { it != 0.toByte() }) })
        fun say(chunks: Int): Int { out.clear(); repeat(chunks) { voice.hear(chunk(ME)) }; repeat(20) { voice.hear(ByteArray(CHUNK)) }; return out.count { it } }
        repeat(10) { voice.hear(ByteArray(CHUNK)) }
        say(16); voice.understood(); voice.hear(ByteArray(CHUNK))
        // Less alike than 0.8.3 wanted for learning, so it would have stayed a stranger for good.
        now = turned(1.2)
        repeat(6) { assertEquals(30, say(30)) }
        now = turned(1.9)
        assertEquals("closer to what was learned since", 30, say(30))
        now = turned(3.0)
        assertEquals(0, say(30))
    }

    @Test fun withoutTheComparisonEverybodyIsHeardAsBefore() {
        val out = mutableListOf<ByteArray>()
        val reports = mutableListOf<VoiceCheck.Report>()
        val done = CountDownLatch(1)
        val check = VoiceCheck({ null }, { pcm, _ -> out.add(pcm) }, report = { reports.add(it) })
        val spoken = List(5) { chunk(YOU, it) }
        spoken.forEach(check::hear)
        check.rest { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        check.close()
        assertEquals(listOf(VoiceCheck.Report.MISSING), reports)
        assertEquals(5, out.size)
        assertTrue(out.zip(spoken).all { (a, b) -> a.contentEquals(b) })
        assertFalse(check.knows)
    }

    @Test fun edgesFollowTheRoom() {
        val edges = SpeechEdges()
        repeat(50) { edges.loud(chunk(400)) }
        assertFalse("A steady noise is the room itself", edges.loud(chunk(700)))
        edges.loud(chunk(ME)); edges.loud(chunk(ME))
        assertTrue(edges.talking)
        repeat(7) { edges.loud(chunk(400)) }
        assertTrue("A short pause does not end it", edges.talking)
        edges.loud(chunk(400))
        assertFalse(edges.talking)
    }
}
