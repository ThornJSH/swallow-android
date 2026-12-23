package inc.`fun`.joyride.skydive

import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.util.concurrent.Executors

/** Decides what a touch of the user meant while one place is marked. Times are uptime milliseconds. */
internal class LessonWatch(private val swipe: Boolean, private val free: Boolean = false) {
    enum class Deed { PRESSED, OTHER, CHANGED, BESIDE, SCROLLED }
    /** The place has served. Nothing more is told about it. */
    var over = false
        private set
    private var touchedAt = NEVER
    private var otherAt = NEVER
    private var idle = 0

    private fun end(deed: Deed) = deed.also { over = true }

    fun touched(now: Long) { touchedAt = now }
    /** An app said that something was pressed. `on` is true when that was the marked place. */
    fun pressed(on: Boolean, now: Long): Deed? = when {
        over -> null
        on && !swipe -> end(Deed.PRESSED)
        // One press can be told by several parts of a page.
        now - otherAt < AGAIN_MS -> null
        else -> { otherAt = now; idle = 0; Deed.OTHER }
    }
    /** The first touch on a text field gives it the focus and is not told as a press. Pages move the focus by themselves too. */
    fun focused(on: Boolean, now: Long): Deed? = if (over || swipe || !on || now - touchedAt > FINGER_MS) null else end(Deed.PRESSED)
    /** The page moved. Only a finger makes that the user's doing. */
    fun scrolled(now: Long): Deed? = if (over || !swipe || now - touchedAt > FINGER_MS) null else end(Deed.SCROLLED)
    /** The page was compared some time after a touch that no app said anything about. */
    fun compared(changed: Boolean, now: Long): Deed? = when {
        over || now - otherAt < AGAIN_MS -> null
        changed -> end(if (swipe) Deed.SCROLLED else Deed.CHANGED)
        free -> null
        ++idle >= 2 -> { idle = 0; Deed.BESIDE }
        else -> null
    }
    /** Another page or app is there now. */
    fun left(now: Long): Deed? = when {
        over -> null
        // The wrong press was told already, and this is what it did.
        now - otherAt < LEFT_MS -> { over = true; null }
        else -> end(Deed.CHANGED)
    }

    companion object {
        private const val NEVER = Long.MIN_VALUE / 2
        const val AGAIN_MS = 1500L
        const val FINGER_MS = 4000L
        const val LEFT_MS = 5000L
    }
}

/** Marks one place for the user's own finger and notices what they do there. It never touches the screen itself.
 * What the user pressed elsewhere is not kept, written down or told by name. Main thread only, apart from reading the page. */
internal class SkydiveLesson(private val ax: SkydiveWindows, private val main: Handler, private val steps: SkydiveSteps,
    private val stage: Stage) : AutoCloseable {
    interface Stage {
        val screen: Rect
        fun target(): SkydiveWindows.Target?
        /** `null` takes the mark away. */
        fun mark(mark: Mark?)
        /** An instruction that uses the words on the place itself. */
        fun say(words: String): String
        fun nudge()
        /** `loose` means that no place was marked. */
        fun report(deed: LessonWatch.Deed, loose: Boolean)
    }
    /** `swipe` is up, down, left or right, or null for a place to press. */
    data class Mark(val place: Rect, val say: String, val careful: Boolean, val swipe: String? = null)

    /** `mark` is null while nothing is marked and only a change of the page counts. */
    private class Shown(val mark: Mark?, val watch: LessonWatch, val target: SkydiveWindows.Target, val node: AccessibilityNodeInfo?, var print: Int?)
    private var shown: Shown? = null
    private var serial = 0
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "Skydive-lesson") }
    val active get() = shown?.mark != null

    fun show(p: JSONObject, done: (JSONObject) -> Unit) {
        clear()
        val mine = serial
        val gesture = p.optString("gesture", "tap")
        val say = p.getString("say")
        fun put(place: Rect, careful: Boolean, swipe: String?, node: AccessibilityNodeInfo?, print: Int?, words: String?) {
            val target = stage.target()
            if (mine != serial) return done(JSONObject().put("code", "stopped"))
            if (target == null) return done(JSONObject().put("code", "protected"))
            // The model may call the place by a name that it only remembers. The sentence on the screen must be right.
            val mark = Mark(place, if (words == null || plain(words) in plain(say)) say else stage.say(words), careful, swipe)
            shown = Shown(mark, LessonWatch(swipe != null), target, node, print)
            listen(true)
            stage.mark(mark)
            main.postDelayed(follow, FOLLOW_MS)
            if (print == null) remember()
            done(JSONObject().put("code", "ok").put("careful", careful).put("words", words))
        }
        if (gesture.startsWith("swipe_")) {
            // An arrow through the middle, long enough to see and away from the edges, which Android keeps for itself.
            val s = stage.screen
            val upright = gesture == "swipe_up" || gesture == "swipe_down"
            val half = if (upright) s.height() / 6 else s.width() / 4
            val wide = s.width() / 16
            val place = if (upright) Rect(s.centerX() - wide, s.centerY() - half, s.centerX() + wide, s.centerY() + half)
                else Rect(s.centerX() - half, s.centerY() - wide, s.centerX() + half, s.centerY() + wide)
            return put(place, false, gesture.removePrefix("swipe_"), null, null, null)
        }
        steps.find(p) { answer, found ->
            if (found == null) done(answer) else put(found.place, found.careful, null, found.node, found.print, found.words)
        }
    }

    private fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    /** Nothing is marked, but the user may press what the assistant only spoke of. No event of an app is listened to for that. */
    fun await(done: (JSONObject) -> Unit) {
        if (active) return done(JSONObject().put("code", "ok"))
        clear()
        val target = stage.target() ?: return done(JSONObject().put("code", "protected"))
        shown = Shown(null, LessonWatch(false, free = true), target, null, null)
        remember()
        done(JSONObject().put("code", "ok"))
    }

    /** The user hesitates. */
    fun nudge() { if (active) stage.nudge() }

    fun clear() {
        serial++
        main.removeCallbacks(follow)
        main.removeCallbacks(compare)
        main.removeCallbacks(leave)
        val marked = active
        shown = null
        if (!marked) return
        listen(false)
        stage.mark(null)
    }
    override fun close() {
        clear()
        reader.shutdownNow()
    }

    /** Apps tell what is pressed only while a place is marked. */
    private fun listen(on: Boolean) = runCatching {
        ax.serviceInfo = ax.serviceInfo.apply { eventTypes = if (on) eventTypes or PRESSES else eventTypes and PRESSES.inv() }
    }

    private fun tell(deed: LessonWatch.Deed?) {
        if (deed == null) return
        val loose = !active
        if (shown?.watch?.over == true) clear()
        stage.report(deed, loose)
    }

    /** Something other than the bird was touched. Android does not say where. */
    fun touched() {
        val now = shown ?: return
        now.watch.touched(SystemClock.uptimeMillis())
        main.removeCallbacks(compare)
        main.postDelayed(compare, COMPARE_MS)
    }

    /** True for an event that only a lesson listens to. */
    fun heard(event: AccessibilityEvent): Boolean {
        val kind = event.eventType
        if (kind == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            // Others wait for this event too.
            val now = shown ?: return false
            val field = event.source ?: return false
            if (field.isEditable && now.node != null) tell(now.watch.focused(field == now.node, SystemClock.uptimeMillis()))
            return false
        }
        if (kind and PRESSES == 0) return false
        val now = shown ?: return true
        val from = event.packageName?.toString()
        if (from == ax.packageName || from == keyboard()) return true
        val mark = now.mark ?: return true
        val time = SystemClock.uptimeMillis()
        if (kind == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // Until the page stands still.
            if (mark.swipe != null) { main.removeCallbacks(settled); main.postDelayed(settled, SETTLED_MS) }
            return true
        }
        val source = event.source
        val on = if (source != null) {
            val box = Rect().also(source::getBoundsInScreen)
            val place = mark.place
            source == now.node || box.contains(place.centerX(), place.centerY()) && box.width() * 1L * box.height() <= 4L * place.width() * place.height() ||
                place.contains(box.centerX(), box.centerY())
        } else false
        // A page that is gone already can't say where it was pressed. Then the change of the page counts.
        if (source == null) return true
        main.removeCallbacks(compare)
        tell(now.watch.pressed(on, time))
        return true
    }
    private val settled = Runnable { shown?.let { tell(it.watch.scrolled(SystemClock.uptimeMillis())) } }

    /** The window that has the focus may be another one now. */
    fun observe(target: SkydiveWindows.Target?) {
        val now = shown ?: return
        main.removeCallbacks(leave)
        // The press itself is often told a moment later.
        if (target == null || target.id != now.target.id || target.app != now.target.app) main.postDelayed(leave, LEAVE_MS)
    }
    private val leave = Runnable {
        val now = shown ?: return@Runnable
        val deed = now.watch.left(SystemClock.uptimeMillis())
        clear()
        if (deed != null) stage.report(deed, now.mark == null)
    }

    private val compare = Runnable {
        val now = shown ?: return@Runnable
        val mine = serial
        val before = now.target.keyboard != null
        val after = stage.target()?.keyboard != null
        val typing = before || after
        reader.execute {
            val print = runCatching { steps.print(now.target) }.getOrNull()
            // Every key is a touch too. While the keyboard is open only the marked place itself counts.
            val gone = now.node != null && !(now.node.refresh() && now.node.isVisibleToUser)
            main.post {
                if (mine != serial) return@post
                // The keyboard went away, for example because a menu took its place.
                val changed = if (typing) gone || before && !after else gone || print != null && now.print != null && print != now.print
                if (print != null) now.print = print
                if (!typing || changed) tell(now.watch.compared(changed, SystemClock.uptimeMillis()))
            }
        }
    }
    private fun remember() {
        val now = shown ?: return
        reader.execute { runCatching { steps.print(now.target) }.getOrNull()?.let { print -> main.post { if (now.print == null) now.print = print } } }
    }

    /** The page can move under the mark, for example when the keyboard opens. */
    private val follow: Runnable = object : Runnable {
        override fun run() {
            val now = shown ?: return
            val node = now.node ?: return
            val mark = now.mark ?: return
            val mine = serial
            val screen = Rect(stage.screen)
            reader.execute {
                val box = Rect()
                val there = node.refresh() && node.isVisibleToUser && box.also(node::getBoundsInScreen).intersect(screen) && box.width() > 2 && box.height() > 2
                main.post {
                    if (mine != serial) return@post
                    if (there && box != mark.place) {
                        val moved = mark.copy(place = box)
                        shown = Shown(moved, now.watch, now.target, node, now.print)
                        stage.mark(moved)
                    }
                    main.postDelayed(this, FOLLOW_MS)
                }
            }
        }
    }

    private fun keyboard() = android.provider.Settings.Secure.getString(ax.contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')

    private companion object {
        const val PRESSES = AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_LONG_CLICKED or AccessibilityEvent.TYPE_VIEW_SCROLLED
        const val FOLLOW_MS = 400L
        const val COMPARE_MS = 1200L
        const val SETTLED_MS = 700L
        const val LEAVE_MS = 500L
    }
}
