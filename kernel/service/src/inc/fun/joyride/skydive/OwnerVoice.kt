package inc.`fun`.joyride.skydive

import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/** Lets one voice through: the one that Gemini understood first in this session. Any other voice becomes silence of the
 * same length, before it leaves the phone. Speech waits here until it was compared, and then leaves in one go.
 *
 * What is kept are 192 numbers for that one voice, in memory only. Other voices are compared and forgotten.
 * Everything except `understood` and `again` runs on one thread, in 40 ms chunks of 16 kHz PCM16. */
internal class OwnerVoice(private val describe: (ShortArray) -> FloatArray?, private val send: (ByteArray, Boolean) -> Unit,
    private val behind: () -> Boolean = { false }, private val speaking: () -> Boolean = { false },
    /** The assistant has said something and waits for an answer. */
    private val awaited: () -> Boolean = { false }, private val tell: (News) -> Unit = {}) {
    enum class News { LEARNED, OTHER }

    /** `early` was already sent as silence, before anybody knew that speech begins. `echo`: the assistant spoke meanwhile. */
    private class Chunk(val pcm: ByteArray, val loud: Boolean, val early: Boolean = false, val echo: Boolean = false)
    private val edges = SpeechEdges()
    private val before = ArrayDeque<Chunk>()
    /** The speech since it began, as far as it still matters. The last `waiting` of it are not decided. */
    private val speech = ArrayDeque<Chunk>()
    private var waiting = 0
    private var fresh = 0
    private var last: Float? = null
    private var skipped = false
    private var talking = false

    private var owner: FloatArray? = null
    private var learned = 0f
    private var now = 0L
    private var ownerAt = 0L
    private var strange = 0
    /** Of the speech since it began: what went out, what was held back, and how close that came. */
    private var passed = 0
    private var lost = 0
    private var closest = -1f
    private var toldAt = -TELL_AGAIN
    private var told = false
    @Volatile private var sure = false
    @Volatile private var answered = false
    @Volatile private var forget = false
    /** Speech that was held back, in chunks. Only for tests and the log. */
    var refused = 0
        private set
    /** The speech that was held back last: how long it was, and whether it almost was the known voice. Set before `tell`. */
    var lostChunks = 0
        private set
    var lostNearly = false
        private set

    /** Gemini wrote down words or did something, so what it heard before was somebody talking to it and no noise. */
    fun understood() { answered = true }
    /** Forgets the voice. The next one takes its place. */
    fun again() { forget = true }

    fun hear(pcm: ByteArray) {
        now++
        if (forget) {
            forget = false
            owner = null
            learned = 0f
            sure = false
            told = false
            strange = 0
        }
        if (owner == null) answered = false
        else if (answered && !sure) {
            sure = true
            tell(News.LEARNED)
        }
        val loud = edges.loud(pcm)
        if (!talking && edges.talking) begin()
        if (!talking) {
            send(ByteArray(pcm.size), false)
            before.addLast(Chunk(pcm, loud, early = true))
            if (before.size > BEFORE) before.removeFirst()
            return
        }
        speech.addLast(Chunk(pcm, loud, echo = speaking()))
        waiting++
        fresh++
        if (!edges.talking) return finish()
        if (fresh == BLOCK) {
            fresh = 0
            // The part before this one has now been heard with what came before it and with what came after it.
            // At a change of speakers one of the two holds only its own voice, so the owner does not lose a first word.
            if (!sure) {
                // Nothing waits yet. The whole first sentence is used to know the voice.
                if (speech.size >= 2 * BLOCK) compare()
            } else if (waiting > BLOCK + BEFORE) {
                // A slow phone compares every second time.
                skipped = !skipped && last != null && behind()
                val score = if (skipped) last else compare()
                release(waiting - BLOCK, best(last, score))
                last = score
            }
        }
        // Nobody to compare with yet, so nobody is held back either.
        if (!sure) release(waiting, 1f)
        while (speech.size > waiting + 2 * BLOCK) speech.removeFirst()
    }

    /** The speech is over, or the microphone goes off. */
    fun finish() {
        if (!talking) return
        val score = compare()
        release(waiting - fresh, best(last, score))
        release(waiting, score)
        // Nothing of it was heard. Even one short word must not get lost without a sign.
        if (passed == 0 && lost >= A_WORD) missed()
        talking = false
        speech.clear()
        edges.reset()
    }

    private fun begin() {
        talking = true
        // Nobody answered this voice for a while. It may have been a door or a television.
        if (owner != null && !sure && now - ownerAt > UNSURE) owner = null
        speech.clear()
        speech.addAll(before)
        waiting = before.size
        before.clear()
        fresh = 0
        last = null
        skipped = false
        passed = 0
        lost = 0
        closest = -1f
    }

    private fun best(a: Float?, b: Float?) = if (a == null) b else if (b == null) a else maxOf(a, b)

    private fun release(count: Int, score: Float?) {
        if (count <= 0) return
        val mine = !sure || score != null && score >= 0
        for (chunk in speech.subList(speech.size - waiting, speech.size - waiting + count)) {
            if (mine) send(chunk.pcm, chunk.loud) else if (!chunk.early) send(ByteArray(chunk.pcm.size), false)
            if (!chunk.loud || !sure) continue
            if (mine) { strange = 0; told = false; passed++ }
            else {
                refused++
                // What comes back out of the speaker is nobody who waits for an answer.
                if (!chunk.echo) { strange++; lost++; closest = maxOf(closest, score ?: -1f) }
            }
        }
        waiting -= count
        if (strange >= TELL_AFTER) missed()
    }

    /** Perhaps the owner is not recognized. A person who speaks to the phone in vain has to learn it at once: every time
     * while an answer is awaited. Otherwise others are talking to each other, and one sign a minute is enough.
     * Asking less only of the voice that says it again was measured too: it let more strangers in and not one owner. */
    private fun missed() {
        val since = now - toldAt
        if (if (awaited()) since < TELL_NEXT else told || since < TELL_AGAIN) return
        told = true
        toldAt = now
        lostChunks = maxOf(lost, 1)
        lostNearly = closest >= -NEARLY
        tell(News.OTHER)
    }

    /** How much more than needed the last moments sound like the owner. Below 0 it is somebody else. */
    private fun compare(): Float? {
        val part = speech.takeLast(2 * BLOCK).dropWhile { !it.loud }.dropLastWhile { !it.loud }
        val voiced = part.count { it.loud } * SECONDS
        if (part.size < SHORTEST) return null
        // A little of the quiet around a short word helps, more would hide it.
        val at = speech.indexOf(part.first())
        val from = maxOf(0, at - EDGE)
        val to = minOf(speech.size, at + part.size + EDGE)
        val found = describe(samples(speech.subList(from, to))) ?: return null
        val known = owner
        if (known == null) {
            // The voice of the assistant itself can come back through the microphone.
            if (voiced < FIRST || speaking()) return null
            owner = found
            learned = voiced
            ownerAt = now
            answered = false
            return null
        }
        val alike = alike(known, found)
        val over = alike - needed(voiced, learned)
        // The voice becomes better known while it talks. Only what clearly belongs to it is added. How clearly depends on how
        // well it is known too, or a voice that began with a short word could never be learned from its later sentences.
        if (learned < ENOUGH && over >= CLEARLY) {
            owner = FloatArray(known.size) { (known[it] * learned + found[it] * voiced) / (learned + voiced) }.also(::unit)
            learned += voiced
            if (!sure) ownerAt = now
        }
        return over
    }

    companion object {
        const val SECONDS = .04f
        const val BLOCK = 15
        private const val BEFORE = 6
        private const val EDGE = 2
        private const val SHORTEST = 3
        /** Seconds of voice that are enough to know somebody at first, and when nothing more is learned. */
        private const val FIRST = .5f
        private const val ENOUGH = 12f
        private const val CLEARLY = .08f
        private const val UNSURE = 75L
        private const val TELL_AFTER = 50
        private const val TELL_AGAIN = 1500L
        private const val TELL_NEXT = 75L
        /** Less than this can be a cough or a cup. */
        private const val A_WORD = 5
        private const val NEARLY = .1f

        /** Short words say less about a voice, so less is asked of them. The same holds for a voice of which only a word or
         * two was heard so far: asking as much as later kept the owner out. See 시험기록 for the measurements. */
        fun needed(seconds: Float, learned: Float): Float {
            val known = ((learned - FIRST) / WELL).coerceIn(0f, 1f)
            val short = NEW_SHORT + (SHORT - NEW_SHORT) * known
            val long = NEW_LONG + (LONG - NEW_LONG) * known
            return short + (long - short) * ((seconds - .3f) / .4f).coerceIn(0f, 1f)
        }
        private const val NEW_SHORT = .17f
        private const val SHORT = .22f
        private const val NEW_LONG = .18f
        private const val LONG = .28f
        /** This many seconds after the first words it is known well. */
        private const val WELL = 5f

        fun alike(a: FloatArray, b: FloatArray): Float { var sum = 0f; for (i in a.indices) sum += a[i] * b[i]; return sum }
        private fun unit(v: FloatArray) { val n = sqrt(alike(v, v)); if (n > 0) for (i in v.indices) v[i] /= n }
        private fun samples(chunks: List<Chunk>): ShortArray {
            val all = ShortArray(chunks.sumOf { it.pcm.size } / 2)
            var at = 0
            for (c in chunks) for (i in 0 until c.pcm.size - 1 step 2) all[at++] = (c.pcm[i].toInt() and 255 or (c.pcm[i + 1].toInt() shl 8)).toShort()
            return all
        }
    }
}

/** Finds where speech begins and ends. It rather takes a noise for speech than the other way round, because OwnerVoice compares it anyway. */
internal class SpeechEdges {
    private val recent = DoubleArray(FLOOR_CHUNKS) { Double.MAX_VALUE }
    private var at = 0
    private var run = 0
    private var quiet = 0
    var talking = false
        private set

    /** One 40 ms chunk of PCM16. True when it is louder than the room. */
    fun loud(pcm: ByteArray): Boolean {
        val level = loudness(pcm)
        recent[at] = level
        at = (at + 1) % recent.size
        val loud = level > maxOf(QUIET, recent.min() * 2)
        run = if (loud) run + 1 else 0
        quiet = if (loud) 0 else quiet + 1
        if (run >= BEGIN) talking = true else if (quiet >= END) talking = false
        return loud
    }
    fun reset() { talking = false; run = 0 }

    companion object {
        private const val FLOOR_CHUNKS = 200
        private const val QUIET = 120.0
        private const val BEGIN = 2
        private const val END = 8
        fun loudness(pcm: ByteArray): Double {
            var sum = 0.0
            for (i in 0 until pcm.size - 1 step 2) {
                val v = (pcm[i].toInt() and 255 or (pcm[i + 1].toInt() shl 8)).toDouble()
                sum += v * v
            }
            return sqrt(sum / maxOf(1, pcm.size / 2))
        }
    }
}

/** Runs OwnerVoice next to the microphone, which must never wait. Without `open` working everything passes, as if it were switched off. */
internal class VoiceCheck(private val open: () -> VoicePrint?, private val send: (ByteArray, Boolean) -> Unit, private val speaking: () -> Boolean = { false },
    private val awaited: () -> Boolean = { false }, private val report: (Report) -> Unit) : AutoCloseable {
    enum class Report { READY, MISSING, LEARNED, OTHER }
    private val queue = LinkedBlockingQueue<Any>()
    private val level = VoiceLevel()
    @Volatile private var closed = false
    @Volatile private var owner: OwnerVoice? = null
    /** True once a voice is known, so that it makes sense to choose another. */
    @Volatile var knows = false
        private set
    /** The longest comparison, and how much speech of other people stayed here. For the log on this phone. */
    @Volatile var slowestMs = 0L
        private set
    /** About the speech behind the last OTHER. */
    @Volatile var lostMs = 0L
        private set
    @Volatile var lostNearly = false
        private set
    val refusedMs get() = (owner?.refused ?: 0) * 40L

    private val thread = Thread({
        val print = open()
        val voice = print?.let { OwnerVoice(describe = { sound ->
            val began = System.nanoTime()
            it.describe(sound).also { slowestMs = maxOf(slowestMs, (System.nanoTime() - began) / 1_000_000) }
        }, send = send, behind = { queue.size > BEHIND }, speaking = speaking, awaited = awaited, tell = { news ->
            if (news == OwnerVoice.News.LEARNED) knows = true
            else owner?.let { lostMs = it.lostChunks * 40L; lostNearly = it.lostNearly }
            report(if (news == OwnerVoice.News.LEARNED) Report.LEARNED else Report.OTHER)
        }) }
        owner = voice
        report(if (voice == null) Report.MISSING else Report.READY)
        try {
            while (!closed) when (val next = queue.take()) {
                is ByteArray -> if (voice != null) voice.hear(next) else send(next, level.heard(next))
                is Runnable -> { voice?.finish(); next.run() }
            }
        } catch (_: InterruptedException) {
        } finally { print?.close() }
    }, "Voice-check").also { it.start() }

    fun hear(pcm: ByteArray) { if (!closed) queue.offer(pcm) }
    /** The microphone went off. What was said before is still decided and sent, and then `after` runs. */
    fun rest(after: () -> Unit) { queue.offer(Runnable { after() }) }
    fun understood() { owner?.understood() }
    fun again() {
        knows = false
        owner?.again()
    }
    override fun close() {
        closed = true
        thread.interrupt()
    }

    private companion object { const val BEHIND = 25 }
}
