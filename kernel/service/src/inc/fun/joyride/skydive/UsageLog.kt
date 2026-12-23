package inc.`fun`.joyride.skydive

import android.content.Context
import inc.`fun`.joyride.R
import java.io.File
import java.time.LocalDate

/** How much was used on each day, kept on this phone only. A line is a date and six sums. */
class UsageLog internal constructor(private val file: File, private val now: () -> LocalDate = LocalDate::now) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "usage.txt"))

    /** Times are milliseconds. `ms` leaves out pauses. `tokens` is what Google counted, or 0 when it did not say. */
    data class Sums(val sessions: Long = 0, val ms: Long = 0, val pictures: Long = 0, val sentMs: Long = 0,
        val heardMs: Long = 0, val tokens: Long = 0) {
        operator fun plus(o: Sums) = Sums(sessions + o.sessions, ms + o.ms, pictures + o.pictures, sentMs + o.sentMs,
            heardMs + o.heardMs, tokens + o.tokens)
        internal val fields get() = listOf(sessions, ms, pictures, sentMs, heardMs, tokens)
    }
    class Day(val date: LocalDate, val sums: Sums)

    fun add(more: Sums) {
        if (more == Sums()) return
        synchronized(lock) {
            val date = now()
            val days = read().toMutableList()
            val at = days.indexOfFirst { it.date == date }
            if (at < 0) days.add(Day(date, more)) else days[at] = Day(date, days[at].sums + more)
            val text = days.sortedByDescending { it.date }.take(KEEP_DAYS)
                .joinToString("") { "${it.date} ${it.sums.fields.joinToString(" ")}\n" }
            try {
                // A process that dies while it writes must not take the older days with it.
                val next = File(file.path + ".new")
                next.writeText(text)
                next.renameTo(file)
            } catch (_: java.io.IOException) { }
        }
    }

    /** Newest first. */
    fun read(): List<Day> = synchronized(lock) {
        try { file.readLines() } catch (_: java.io.IOException) { emptyList() }
    }.mapNotNull { line ->
        val part = line.split(' ')
        val n = part.drop(1).map { it.toLongOrNull()?.takeIf { v -> v >= 0 } ?: return@mapNotNull null }
        if (n.size != 6) return@mapNotNull null
        Day(runCatching { LocalDate.parse(part[0]) }.getOrNull() ?: return@mapNotNull null, Sums(n[0], n[1], n[2], n[3], n[4], n[5]))
    }

    fun today() = now().let { date -> read().firstOrNull { it.date == date }?.sums ?: Sums() }
    /** Today and the six days before it, without the empty ones. */
    fun week() = now().let { date -> read().filter { it.date > date.minusDays(7) && it.date <= date } }
    fun month() = now().let { date -> read().filter { it.date.year == date.year && it.date.month == date.month } }
        .fold(Sums()) { sum, day -> sum + day.sums }

    fun clear() = synchronized(lock) { file.delete() }

    private companion object {
        val lock = Any()
        const val KEEP_DAYS = 62
    }
}

/** Counts one session. The microphone, the pictures and the connection report from their own threads. */
internal class UsageCount(private val clock: () -> Long) {
    private var sums = UsageLog.Sums()
    private var sentBytes = 0L
    private var since = -1L
    private var turnTokens = 0L
    /** All of this session, pauses left out. */
    private var spent = 0L

    @Synchronized fun begin() { sums = sums.copy(sessions = sums.sessions + 1); since = clock() }
    @Synchronized fun pause(value: Boolean) { settle(); since = if (value) -1L else clock() }
    @Synchronized fun picture() { sums = sums.copy(pictures = sums.pictures + 1) }
    /** 16 kHz PCM16. */
    @Synchronized fun sent(bytes: Int) { sentBytes += bytes }
    @Synchronized fun heard(bytes: Int, rate: Int) { sums = sums.copy(heardMs = sums.heardMs + bytes * 500L / rate) }
    /** Google repeats a growing number during a turn. The last one of the turn counts. */
    @Synchronized fun tokens(value: Long, over: Boolean) {
        if (value > 0) turnTokens = value
        if (over) endTurn()
    }
    private fun endTurn() { sums = sums.copy(tokens = sums.tokens + turnTokens); turnTokens = 0 }
    private fun settle() {
        if (since < 0) return
        val now = clock()
        sums = sums.copy(ms = sums.ms + now - since)
        spent += now - since
        since = now
    }
    @Synchronized fun spentMs(): Long { settle(); return spent }

    /** What is new since the last call. */
    @Synchronized fun take(last: Boolean = false): UsageLog.Sums {
        settle()
        if (last) { endTurn(); since = -1L }
        val ms = sentBytes / BYTES_PER_MS
        sentBytes -= ms * BYTES_PER_MS
        return sums.copy(sentMs = ms).also { sums = UsageLog.Sums() }
    }
    private companion object { const val BYTES_PER_MS = 32 }
}

object UsageWords {
    /** The two largest units, such as 1시간 5분, 12분 40초 or 40초. */
    fun time(context: Context, ms: Long): String {
        val seconds = ms / 1000
        val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
        return when {
            h > 0 -> context.getString(R.string.time_hours, h, m)
            m > 0 -> context.getString(R.string.time_minutes, m, s)
            else -> context.getString(R.string.time_seconds, s)
        }
    }
}
