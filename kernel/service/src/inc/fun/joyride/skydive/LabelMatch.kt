package inc.`fun`.joyride.skydive

/** Finds the place that has the words the assistant asked for. A guess between several places is no match. */
internal object LabelMatch {
    /** `pressable` marks something that reacts to a touch. `control` is the same for all parts of one button. */
    data class Place(val label: String, val pressable: Boolean, val control: Int, val visible: Boolean = true)

    sealed interface Found {
        data class One(val index: Int) : Found
        /** Indexes from the first to the last. */
        data class Several(val indexes: List<Int>) : Found
        data object Offscreen : Found
        data object Nothing : Found
    }

    private val extra = Regex("(버튼|단추|메뉴|탭|아이콘|칸|창|button|tab|icon|field|menu)$")
    private fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    /** `places` in reading order. `which` counts from 1 among equals. */
    fun pick(words: String, places: List<Place>, which: Int? = null): Found {
        // A label that is only a sign, such as + or ×, has no letters to compare.
        val bare = plain(words).isEmpty()
        val wanted = if (bare) words.trim() else plain(words)
        if (wanted.isEmpty()) return Found.Nothing
        val shorter = if (bare) "" else wanted.replace(extra, "")
        var hidden = false
        for (query in listOf(wanted, shorter).distinct()) {
            if (query.isEmpty()) continue
            // The same words, first on something that can be pressed. Then a longer label, but only on such a thing.
            for (rule in listOf<(Place, String) -> Boolean>(
                { place, label -> place.pressable && label == query },
                { _, label -> label == query },
                { place, label -> query.length >= 2 && place.pressable && query in label })) {
                val hits = places.indices.filter { rule(places[it], if (bare) places[it].label.trim() else plain(places[it].label)) }
                hidden = hidden || hits.isNotEmpty()
                val shown = hits.filter { places[it].visible }.distinctBy { places[it].control }
                if (shown.isEmpty()) continue
                if (which != null) return shown.getOrNull(which - 1)?.let { Found.One(it) } ?: Found.Several(shown)
                return if (shown.size == 1) Found.One(shown[0]) else Found.Several(shown)
            }
        }
        return if (hidden) Found.Offscreen else Found.Nothing
    }
}
