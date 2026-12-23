package inc.`fun`.joyride.skydive

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** The labels of one app's page as Accessibility gives them. Nothing of it is kept or written down. */
internal class ScreenWords private constructor(val spots: List<Spot>) {
    /** One thing with words. `button` is what reacts to a touch there: itself or something around it. */
    class Spot(val node: AccessibilityNodeInfo, val label: String, val bounds: Rect, val visible: Boolean, val window: Int,
               val button: AccessibilityNodeInfo?, val pressable: Boolean, val control: Int)

    val places get() = spots.map { LabelMatch.Place(it.label, it.pressable, it.control, it.visible) }
    /** Changes when the page shows something else. */
    val print = spots.filter { it.visible }.fold(1) { sum, spot -> 31 * (31 * sum + spot.label.hashCode()) + spot.bounds.hashCode() }

    companion object {
        private const val LIMIT = 3000
        private const val TIME_MS = 1500L
        private const val AHEAD = AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID

        /** Slow on a long page, so never on the main thread. */
        fun read(windows: List<AccessibilityWindowInfo>, screen: Rect): ScreenWords {
            val spots = mutableListOf<Spot>()
            val until = SystemClock.uptimeMillis() + TIME_MS
            var budget = LIMIT
            fun walk(node: AccessibilityNodeInfo, window: Int, edge: Rect, around: AccessibilityNodeInfo?, depth: Int) {
                if (budget-- <= 0 || depth > 80 || SystemClock.uptimeMillis() > until) return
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
                for (i in 0 until node.childCount) node.getChild(i, AHEAD)?.let { walk(it, window, edge, button, depth + 1) }
            }
            for (window in windows) {
                val edge = Rect().also(window::getBoundsInScreen)
                if (!edge.intersect(screen)) continue
                walk(window.getRoot(AHEAD) ?: continue, window.id, edge, null, 0)
            }
            return ScreenWords(spots.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left })))
        }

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
