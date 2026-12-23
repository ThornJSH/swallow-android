package inc.`fun`.joyride.skydive

/** Pick one installed app for a spoken name. A guess between two apps is not a match. */
internal object AppMatch {
    private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    fun <T> pick(name: String, apps: List<Pair<String, T>>): T? {
        val wanted = plain(name)
        if (wanted.isEmpty()) return null
        fun only(test: (String) -> Boolean) = apps.filter { test(plain(it.first)) }.map { it.second }.distinct()
        for (found in listOf(only { it == wanted }, only { it.startsWith(wanted) },
            only { wanted.length >= 2 && wanted in it })) {
            if (found.isNotEmpty()) return found.singleOrNull()
        }
        // The request can hold extra words, as in "설정 앱". Prefer the most specific name inside it.
        val inside = apps.map { plain(it.first) to it.second }.filter { it.first.length >= 2 && it.first in wanted }
        val longest = inside.maxOfOrNull { it.first.length }
        return inside.filter { it.first.length == longest }.map { it.second }.distinct().singleOrNull()
    }
}
