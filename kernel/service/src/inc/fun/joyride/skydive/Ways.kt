package inc.`fun`.joyride.skydive

import org.json.JSONArray

/** The ways of the user (내 방식): short lines in their own words about how they like things done. They go to the model
 * with every start. Nothing on this phone reads them, so no line can switch off what asks before a button is pressed. */
internal object Ways {
    const val MOST = 20
    const val LONGEST = 100
    enum class Result { OK, SAME, FULL, PRIVATE, NOT_FOUND, EMPTY }

    private val space = Regex("[\\[\\]\uFF3B\uFF3D\u3010\u3011\\p{C}\\s]+")
    /** One line that can't pass for a heading among the instructions. The engine cleans it in the same way. */
    fun clean(text: String) = text.replace(space, " ").trim().take(LONGEST).trim()

    /** The list after `action`, which is add, change or remove. `old` is the line that it is about. */
    fun change(ways: List<String>, action: String, text: String, old: String): Pair<Result, List<String>> {
        val at = ways.indexOf(old)
        if (action != "add" && at < 0) return Result.NOT_FOUND to ways
        if (action == "remove") return Result.OK to ways.filterIndexed { i, _ -> i != at }
        val line = clean(text)
        return when {
            line.isEmpty() -> Result.EMPTY to ways
            PrivateWords.typed(line) != null -> Result.PRIVATE to ways
            line in ways -> Result.SAME to ways
            action == "change" -> Result.OK to ways.mapIndexed { i, way -> if (i == at) line else way }
            ways.size >= MOST -> Result.FULL to ways
            else -> Result.OK to ways + line
        }
    }

    fun write(ways: List<String>): String = JSONArray(ways).toString()
    fun read(text: String?): List<String> = runCatching {
        val list = JSONArray(text.orEmpty())
        List(list.length()) { clean(list.optString(it)) }.filter(String::isNotEmpty).take(MOST)
    }.getOrDefault(emptyList())
}
