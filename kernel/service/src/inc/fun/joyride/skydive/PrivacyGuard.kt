package inc.`fun`.joyride.skydive

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import inc.`fun`.joyride.GeminiKey
import inc.`fun`.joyride.skydive.PrivateWords.Kind
import java.util.concurrent.ConcurrentHashMap

/** Looks for bank apps, passwords and numbers of accounts, cards and people on the screen before anything of it
 * leaves the phone. What it reads is not kept, written down or sent. */
internal class PrivacyGuard(private val ax: SkydiveWindows) {
    /** `app` is the package that shows it. */
    data class Found(val kind: Kind, val app: String)

    private val settings = GeminiKey(ax)
    /** True when the user wants to be asked. Without that nothing private is ever let through. */
    val asks = settings.privacy == GeminiKey.Privacy.ASK
    private val names = ConcurrentHashMap<String, String>()
    private val shielded = ConcurrentHashMap<String, Boolean>()
    /** The app that the user let the swallow see, until they leave it. */
    @Volatile var allowed: String? = null

    fun name(app: String): String = names.getOrPut(app) {
        runCatching { ax.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() } }.getOrDefault(app)
    }
    fun shields(app: String) = shielded.getOrPut(app) { settings.shields(app, name(app)) }
    fun closed(app: String) = app != allowed && shields(app)

    sealed interface Look
    /** Something private is visible. */
    class Private(val found: Found) : Look
    data object Clean : Look
    /** A page could not be read, for example while it opens. It may hold anything. */
    data object Unsure : Look

    // Only for the thread that looks.
    private var doubtSince = 0L
    private var gaps = false

    /** What is visible now. Not on the main thread. `careful` while something private was there a moment ago. */
    fun look(careful: Boolean): Look {
        val start = SystemClock.uptimeMillis()
        gaps = false
        val seen = read(start + TIME_MS, careful)
        val now = SystemClock.uptimeMillis()
        if (now - start > SLOW_MS) Log.i("Joyride", "Looked for private things for ${now - start} ms")
        if (seen != Unsure && !gaps) { doubtSince = 0; return seen }
        if (seen is Private || seen == Unsure) return seen
        // Some apps never say everything. After a while what can be read has to do.
        if (doubtSince == 0L) doubtSince = start
        return if (now - doubtSince < DOUBT_MS) Unsure else Clean
    }

    private fun read(until: Long, careful: Boolean): Look {
        // An old copy of the page would speak for the wrong one.
        ax.clearCache()
        val whole = ax.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val screen = Rect()
        var inside = false
        var apps = 0
        var unread = false
        for (window in ax.windows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION && window.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            window.getBoundsInScreen(screen)
            if (screen.isEmpty) continue
            // The status bar and the bar of buttons. A message that drops in is higher.
            if (window.type == AccessibilityWindowInfo.TYPE_SYSTEM && screen.height() < whole.height() * 7 / 100) continue
            val application = window.type == AccessibilityWindowInfo.TYPE_APPLICATION
            val root = window.getRoot(AHEAD)
            val app = root?.packageName?.toString()
            if (root == null || app == null) {
                if (!application) continue
                apps++
                // This is most of what a picture would show.
                if (2L * screen.width() * screen.height() > 1L * whole.width() * whole.height()) unread = true else gaps = true
                continue
            }
            if (app == ax.packageName) continue
            if (application) {
                apps++
                if (app == allowed) inside = true
            }
            if (closed(app)) return Private(Found(Kind.APP, app))
            val kind = page(root, until, careful) ?: continue
            if (kind == Kind.PASSWORD || app != allowed) return Private(Found(kind, app))
        }
        if (unread) return Unsure
        // While one app replaces another, neither may be in the list.
        if (apps == 0) gaps = true
        else if (!inside) allowed = null
        return Clean
    }

    private fun page(root: AccessibilityNodeInfo, until: Long, careful: Boolean): Kind? {
        val items = mutableListOf<PrivateWords.Item>()
        var budget = LIMIT
        var secret = false
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (secret || budget-- <= 0 || depth > 80) return
            if (SystemClock.uptimeMillis() > until) { gaps = true; return }
            if (node.isVisibleToUser) {
                val hint = node.hintText?.toString().orEmpty()
                if (node.isPassword || node.isEditable && PrivateWords.password(hint)) {
                    // An empty field that nobody types in shows nothing yet.
                    if (node.isFocused || !node.isShowingHintText && !node.text.isNullOrEmpty()) { secret = true; return }
                } else {
                    val text = (if (node.isShowingHintText) null else node.text)?.toString().orEmpty().take(MAX_TEXT)
                    val said = node.contentDescription?.toString().orEmpty().take(MAX_TEXT)
                    if (text.isNotEmpty() || node.isEditable) items.add(PrivateWords.Item(text, node.isEditable, hint))
                    if (said.isNotEmpty() && said != text) items.add(PrivateWords.Item(said))
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i, AHEAD)
                if (child != null) walk(child, depth + 1) else if (careful) gaps = true
            }
        }
        walk(root, 0)
        return if (secret) Kind.PASSWORD else PrivateWords.page(items)
    }

    private companion object {
        const val AHEAD = AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID
        const val LIMIT = 2500
        const val TIME_MS = 2500L
        const val SLOW_MS = 300L
        const val DOUBT_MS = 5000L
        const val MAX_TEXT = 2000
    }
}
