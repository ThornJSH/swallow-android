package inc.`fun`.joyride.skydive

import android.content.Context
import java.io.File

/** What was done and how it ended, kept on this phone only. An entry is a time, the name of a function or
 * event, one fixed word and a duration. There is no place in it for screen contents, typed text, numbers or keys. */
class ActionLog internal constructor(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "actions.log"))
    class Entry(val time: Long, val name: String, val code: String, val ms: Long)

    fun add(name: String, code: String, ms: Long = 0) {
        // Anything that is not a plain word was not made by this app, so it is not written down.
        if (!word.matches(name) || !word.matches(code)) return
        synchronized(lock) {
            try {
                if (file.length() > MAX_BYTES) file.writeText(file.readLines().takeLast(KEEP).joinToString("\n", postfix = "\n"))
                file.appendText("${clock()} $name $code ${ms.coerceIn(0, 999_999)}\n")
            } catch (_: java.io.IOException) { }
        }
    }

    /** Newest first. */
    fun read(): List<Entry> = synchronized(lock) {
        try { file.readLines() } catch (_: java.io.IOException) { emptyList() }
    }.mapNotNull { line ->
        val part = line.split(' ')
        if (part.size != 4) null else Entry(part[0].toLongOrNull() ?: return@mapNotNull null, part[1], part[2], part[3].toLongOrNull() ?: 0)
    }.asReversed()

    fun clear() = synchronized(lock) { file.delete() }

    private companion object {
        val lock = Any()
        val word = Regex("[a-z_]{1,40}")
        const val MAX_BYTES = 40_000L
        const val KEEP = 400
    }
}
