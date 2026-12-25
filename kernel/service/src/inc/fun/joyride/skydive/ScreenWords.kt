package inc.`fun`.joyride.skydive

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** The labels of one app's page as Accessibility gives them. Nothing of it is kept or written down. */
internal class ScreenWords private constructor(val spots: List<Spot>,
    /** False when the time was over before the end of the page. Then words can be there that are not in `spots`. */
    val whole: Boolean,
    /** The page itself says that something is still on its way: it shows a turning sign without an end. */
    val loading: Boolean) {
    /** One thing with words. `button` is what reacts to a touch there: itself or something around it. */
    class Spot(val node: AccessibilityNodeInfo, val label: String, val bounds: Rect, val visible: Boolean, val window: Int,
               val button: AccessibilityNodeInfo?, val pressable: Boolean, val control: Int)

    val places get() = spots.map { LabelMatch.Place(it.label, it.pressable, it.control, it.visible) }
    /** Changes when the page shows something else. */
    val print = spots.filter { it.visible }.fold(1) { sum, spot -> 31 * (31 * sum + spot.label.hashCode()) + spot.bounds.hashCode() }

    companion object {
        private const val LIMIT = 3000
        const val TIME_MS = 1500L
        // Every kind of page names its signs of progress like this: Android's own, Compose and web pages.
        private const val PROGRESS = "android.widget.ProgressBar"
        private const val AHEAD = AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID

        /** Slow on a long page, so never on the main thread. Ends early once it is not `wanted` any more. */
        fun read(windows: List<AccessibilityWindowInfo>, screen: Rect, time: Long = TIME_MS, wanted: () -> Boolean = { true }): ScreenWords {
            val spots = mutableListOf<Spot>()
            val until = SystemClock.uptimeMillis() + time
            var whole = true
            var loading = false
            var budget = LIMIT
            fun walk(node: AccessibilityNodeInfo, window: Int, edge: Rect, around: AccessibilityNodeInfo?, depth: Int) {
                if (SystemClock.uptimeMillis() > until || !wanted()) { whole = false; return }
                // An endless page is as complete as it gets.
                if (budget-- <= 0 || depth > 80) return
                loading = loading || turning(node)
                val button = if (reacts(node)) node else around
                val label = label(node)
                if (label.isNotEmpty()) {
                    val bounds = Rect().also(node::getBoundsInScreen)
                    val visible = node.isVisibleToUser && bounds.intersect(edge) && bounds.width() > 2 && bounds.height() > 2
                    // A whole page can react to touches too. That makes no button of everything in it.
                    val part = if (button == null || button === node) 0f else Rect().also(button::getBoundsInScreen)
                        .let { it.width().toFloat() * it.height() / (edge.width().toFloat() * edge.height()) }
                    spots.add(Spot(node, label, bounds, visible, window, button, button != null && part < .6f,
                        (if (button == null || part > .25f) node else button).hashCode()))
                }
                for (i in 0 until node.childCount) {
                    // Fetching the rest one by one would go on long after the time is over.
                    if (!whole) return
                    node.getChild(i, AHEAD)?.let { walk(it, window, edge, button, depth + 1) }
                }
            }
            for (window in windows) {
                val edge = Rect().also(window::getBoundsInScreen)
                if (!edge.intersect(screen)) continue
                walk(window.getRoot(AHEAD) ?: continue, window.id, edge, null, 0)
            }
            return ScreenWords(spots.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left })), whole, loading)
        }

        /** A sign that only turns. One that shows how far something is, such as a song or a download, has a range. */
        private fun turning(node: AccessibilityNodeInfo) = node.className?.toString() == PROGRESS && node.isVisibleToUser &&
            node.rangeInfo.let { it == null || it.type !in AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT..AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT }

        fun reacts(node: AccessibilityNodeInfo) = node.isClickable || node.isEditable

        fun label(node: AccessibilityNodeInfo): String {
            // The name of a password field is no secret. What stands in it is not even read.
            val hidden = node.isPassword
            // What somebody typed is no name of the field.
            val own = if (hidden) null else if (node.isEditable && !node.isShowingHintText && node.text?.isNotEmpty() == true) node.hintText else node.text
            return listOf(own, node.contentDescription, node.hintText, node.tooltipText)
                .firstNotNullOfOrNull { it?.toString()?.trim()?.ifEmpty { null } }.orEmpty().take(300)
        }
    }
}
