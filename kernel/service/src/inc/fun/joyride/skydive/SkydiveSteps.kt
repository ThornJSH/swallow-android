package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Runs the steps of steps.mjs. A target is looked up by its words at the moment it is pressed, and it is pressed
 * like a finger would, so the same rules and the same question before a risky button hold as for any other touch.
 * Main thread only, apart from reading the page. */
internal class SkydiveSteps(private val ax: SkydiveWindows, private val main: Handler, private val phone: Phone) : AutoCloseable {
    interface Phone {
        /** The page that may be touched now, or null for a protected one. */
        fun target(): SkydiveWindows.Target?
        val screen: Rect
        val busy: Boolean
        /** A number of an account, card or person, which is not typed for the user. */
        fun secret(target: SkydiveWindows.Target, text: String, replaces: Boolean): Boolean
        /** The user looks at the menu. Whatever is next waits. */
        val held: Boolean
        fun press(x: Int, y: Int, done: (Boolean) -> Unit)
        /** Asks the user on the phone. Answers "ok", "declined" or "changed". */
        fun ask(label: String, done: (String) -> Unit)
        fun open(name: String): String?
        fun edit(target: SkydiveWindows.Target, key: String?, text: String?, selected: Boolean = false): Boolean
        val sendsMessage: Boolean
        val sendLabel: String
    }
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "Skydive-words") }
    // Written on the main thread. A page that is being read looks at it too, so that a stop ends the reading.
    @Volatile private var turn = 0
    // What the page looked like before the last step, and since when a new one can be expected.
    private var before: Int? = null
    private var since = 0L

    /** The user stopped. A step that is still looking gives up without touching anything. */
    fun stop() { turn++ }

    override fun close() {
        turn++
        reader.shutdownNow()
    }

    fun run(name: String, p: JSONObject, done: (JSONObject) -> Unit) {
        val mine = ++turn
        val after = p.optBoolean("after")
        if (!after) before = null
        fun answer(code: String, more: JSONObject.() -> Unit = {}) = done(JSONObject().put("code", code).apply(more))
        fun stopped() = mine != turn
        try {
            when (name) {
                "step_tap" -> Look(mine, p, after, if (after) SOON_MS else NOW_MS, ::answer) { words, index -> press(mine, words.spots[index], words.print, ::answer) }.start()
                "step_wait" -> Look(mine, p, after, LOAD_MS, ::answer) { _, _ -> answer("ok") }.start()
                "step_type" -> type(mine, p, FIELD_TRIES, ::answer)
                "step_enter" -> field(mine, FIELD_TRIES, ::answer) { target ->
                    fun enter() = mark(mine, target, ::answer) { answer(if (phone.edit(target, "enter", null)) "ok" else "changed") }
                    if (phone.sendsMessage) phone.ask(phone.sendLabel) { if (stopped()) answer("stopped") else if (it == "ok") enter() else answer(it) }
                    else enter()
                }
                "step_back" -> back(mine, 3, ::answer)
                "step_open" -> {
                    val app = phone.open(p.getString("text")) ?: return answer("no_app")
                    arrive(mine, app, SystemClock.uptimeMillis() + OPEN_MS, ::answer)
                }
                else -> answer("unsupported")
            }
        } catch (_: Exception) { answer("failed") }
    }

    /** A place that the user could press. `node` has the same edges. `careful` marks what sends, pays, deletes or agrees. */
    class Place(val place: Rect, val careful: Boolean, val node: AccessibilityNodeInfo?, val print: Int, val words: String?)
    /** The words that the user can read on a button. Null for a picture, a name that only a screen reader hears, or many texts. */
    private fun readable(node: AccessibilityNodeInfo): String? {
        val texts = mutableListOf<String>()
        var budget = 30
        fun collect(node: AccessibilityNodeInfo) {
            if (budget-- <= 0 || texts.size > 1) return
            if (node.isPassword || node.isEditable) { budget = 0; texts.clear(); return }
            node.text?.toString()?.trim()?.takeIf { text -> text.any(Char::isLetter) }?.let(texts::add)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::collect)
        }
        collect(node)
        return texts.singleOrNull()?.takeIf { it.length <= 20 && PrivateWords.shown(it) == null }
    }

    /** Looks for a place by its words or its position and touches nothing. */
    fun find(p: JSONObject, done: (JSONObject, Place?) -> Unit) {
        val mine = ++turn
        before = null
        fun answer(code: String, more: JSONObject.() -> Unit = {}) = done(JSONObject().put("code", code).apply(more), null)
        if (p.has("text")) return Look(mine, p, false, POINT_MS, ::answer) { words, index ->
            val spot = words.spots[index]
            inspect(mine, spot, ::answer) { _, risky ->
                val node = spot.button?.takeIf { spot.pressable } ?: spot.node
                val box = Rect().also(node::getBoundsInScreen)
                if (!box.intersect(phone.screen)) answer("offscreen")
                else reader.execute {
                    val text = runCatching { readable(node) }.getOrNull()
                    main.post { if (mine != turn) answer("stopped") else done(JSONObject(), Place(box, risky != null, node, words.print, text)) }
                }
            }
        }.start()
        val screen = Rect(phone.screen)
        val x = p.getInt("x") * screen.width() / 1000
        val y = p.getInt("y") * screen.height() / 1000
        ready(mine, FIELD_TRIES, ::answer) { target ->
            reader.execute {
                val at = runCatching { RiskGuard.pathAt(ax.windows, x, y) }.getOrNull()
                // The smallest thing there that reacts. A whole page that does is no place to point at.
                val node = at?.path?.lastOrNull(ScreenWords::reacts)?.takeIf {
                    val box = Rect().also(it::getBoundsInScreen)
                    box.width() * 1L * box.height() < screen.width() * 1L * screen.height() * 2 / 5
                }
                val label = node?.let(RiskGuard::label).orEmpty()
                val careful = RiskGuard.risky(label) || at != null && RiskGuard.agrees(label) && RiskGuard.warns(ax.windows, at.window)
                val print = read(target, screen)?.print ?: 0
                val text = node?.let { runCatching { readable(it) }.getOrNull() }
                main.post {
                    if (mine != turn) return@post answer("stopped")
                    val box = if (node != null) Rect().also(node::getBoundsInScreen) else {
                        val half = screen.width() / 14
                        Rect(x - half, y - half, x + half, y + half)
                    }
                    if (!box.intersect(screen)) answer("offscreen") else done(JSONObject(), Place(box, careful, node, print, text))
                }
            }
        }
    }
    /** What the page looks like now, as one number. Not on the main thread. */
    fun print(target: SkydiveWindows.Target) = read(target, Rect(phone.screen))?.print

    /** While one page replaces another there is none to touch for a moment. A protected page stays. */
    private fun ready(mine: Int, tries: Int, answer: (String, JSONObject.() -> Unit) -> Unit, use: (SkydiveWindows.Target) -> Unit) {
        if (mine != turn) return answer("stopped") {}
        val target = phone.target()
        val rest = since + REACT_MS - SystemClock.uptimeMillis()
        if (rest > 0) main.postDelayed({ ready(mine, tries, answer, use) }, rest)
        else if (target != null) use(target)
        else if (tries <= 0) answer("protected") {}
        else main.postDelayed({ ready(mine, tries - 1, answer, use) }, POLL_MS)
    }

    /** The step before it may still be moving the pages. Then the new page is looked at again. */
    private fun back(mine: Int, tries: Int, answer: (String, JSONObject.() -> Unit) -> Unit): Unit = ready(mine, FIELD_TRIES, answer) { target ->
        val press = { answer(if (ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) "ok" else "failed") {} }
        if (tries > 0) mark(mine, target, answer, { back(mine, tries - 1, answer) }, press) else mark(mine, target, answer, act = press)
    }

    /** Remembers what the page looks like, then acts on that same page. */
    private fun mark(mine: Int, target: SkydiveWindows.Target, answer: (String, JSONObject.() -> Unit) -> Unit,
        moved: () -> Unit = { answer("changed") {} }, act: () -> Unit) {
        val screen = Rect(phone.screen)
        reader.execute {
            val print = read(target, screen)?.print
            main.post {
                if (mine != turn) answer("stopped") {}
                else if (phone.target()?.let { it.id == target.id && it.app == target.app } != true) moved()
                else {
                    before = print
                    since = SystemClock.uptimeMillis()
                    act()
                }
            }
        }
    }

    private fun arrive(mine: Int, app: String, until: Long, answer: (String, JSONObject.() -> Unit) -> Unit) {
        if (mine != turn) return answer("stopped") {}
        if (phone.target()?.app == app || SystemClock.uptimeMillis() > until) {
            since = SystemClock.uptimeMillis()
            before = null
            return answer("ok") {}
        }
        main.postDelayed({ arrive(mine, app, until, answer) }, POLL_MS)
    }

    /** Reads the page again and again until the words are there and stand still. Words that are not there are given up
     * only on a page that is complete and still, see LookWait. */
    private inner class Look(private val mine: Int, p: JSONObject, private val after: Boolean, wait: Long,
        private val answer: (String, JSONObject.() -> Unit) -> Unit, private val found: (ScreenWords, Int) -> Unit) {
        private val words = p.getString("text")
        private val which = p.optInt("which").takeIf { it > 0 }
        private val began = SystemClock.uptimeMillis()
        private val until = began + wait
        private val missing = LookWait(until, until + if (after) MORE_MS else STILL_MS, if (after) LookWait.LOOKS_AFTER_STEP else LookWait.LOOKS)
        private var last: Rect? = null
        private var lastFound: LabelMatch.Found? = null
        private var foundAt: Long? = null
        private var time = ScreenWords.TIME_MS

        fun start() {
            require(words.isNotBlank())
            val rest = if (after) since + REACT_MS - began else 0
            if (rest > 0) main.postDelayed(::next, rest) else next()
        }
        private fun next() {
            if (mine != turn) return answer("stopped") {}
            if (phone.busy) return answer("refused") {}
            if (phone.held) { main.postDelayed(::next, POLL_MS); return }
            val target = phone.target()
            if (target == null) {
                // One page may be replacing another. A protected page stays.
                if (SystemClock.uptimeMillis() > maxOf(until, began + SOON_MS)) return answer("protected") {}
                main.postDelayed(::next, POLL_MS)
                return
            }
            val screen = Rect(phone.screen)
            reader.execute {
                val page = read(target, screen, time) { mine == turn }
                val match = page?.let { LabelMatch.pick(words, it.places, which) }
                main.post { judge(page, match) }
            }
        }
        private fun judge(page: ScreenWords?, match: LabelMatch.Found?) {
            if (mine != turn) return answer("stopped") {}
            val now = SystemClock.uptimeMillis()
            val print = page?.print
            missing.look(now, print, page?.whole == true, page?.loading == true)
            // The same short time would end at the same place again.
            if (page?.whole == false) time = ScreenWords.TIME_MS * 2
            // Found, but it still moves, or reading the page takes long on this phone.
            val there = match is LabelMatch.Found.One || match is LabelMatch.Found.Several
            if (there && foundAt == null) foundAt = now
            val restless = foundAt?.let { now > maxOf(until, it) + STILL_MS } == true
            // After a step the old page can stay a moment longer, and it may have the same words.
            val old = after && before != null && print == before && now < since + CHANGE_MS
            if (page != null && !old) {
                val place = (match as? LabelMatch.Found.One)?.let { page.spots[it.index].bounds }
                if (place != null && place == last) {
                    return found(page, match.index)
                }
                last = place
                if (match is LabelMatch.Found.Several && (match == lastFound || restless)) return answer("several") { put("places", list(page, match)) }
                lastFound = match
            }
            if (there) {
                if (restless) return answer("changed") {}
            } else {
                val verdict = missing.verdict(now)
                if (verdict != LookWait.Verdict.WAIT) {
                    val late = verdict == LookWait.Verdict.UNSETTLED
                    if (late) Log.i("Joyride", "Gave up on a page that was not complete after ${now - began} ms")
                    return answer(when {
                        page == null -> "changed"
                        match is LabelMatch.Found.Offscreen -> "offscreen"
                        late -> "unsettled"
                        else -> "not_found"
                    }) { if (page != null && match is LabelMatch.Found.Nothing) put("words", JSONArray(there(page))) }
                }
            }
            main.postDelayed(::next, POLL_MS)
        }
        /** What can be pressed on the page now, from the top. The model sees the same page in its picture. */
        private fun there(page: ScreenWords) = page.spots.filter { it.visible && it.pressable && it.label.length <= 30 }
            .map { said(it.label) }.distinct().take(30)
        private fun list(page: ScreenWords, match: LabelMatch.Found.Several) = JSONArray().also { list ->
            match.indexes.take(8).forEachIndexed { i, at ->
                val spot = page.spots[at]
                list.put(JSONObject().put("which", i + 1).put("text", said(spot.label))
                    .put("x", spot.bounds.centerX() * 1000 / phone.screen.width()).put("y", spot.bounds.centerY() * 1000 / phone.screen.height()))
            }
        }
    }

    private fun read(target: SkydiveWindows.Target, screen: Rect, time: Long = ScreenWords.TIME_MS, wanted: () -> Boolean = { true }): ScreenWords? {
        val start = SystemClock.uptimeMillis()
        val page = runCatching { ScreenWords.read(pages(target), screen, time, wanted) }.getOrNull()
        val ms = SystemClock.uptimeMillis() - start
        if (ms > 500) Log.i("Joyride", "Reading ${page?.spots?.size} labels took $ms ms")
        return page
    }

    /** The page that has the focus, and what the same app shows over it, such as a list of suggestions. */
    private fun pages(target: SkydiveWindows.Target): List<AccessibilityWindowInfo> {
        val all = ax.windows
        val layer = all.firstOrNull { it.id == target.id }?.layer ?: return listOf()
        return all.filter { it.id == target.id || it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.layer > layer &&
            it.root?.packageName?.toString() == target.app }
    }

    /** The label of what a finger would hit in the middle of these words, or null when that is something else. */
    private fun hit(spot: ScreenWords.Spot): String? {
        val x = spot.bounds.centerX()
        val y = spot.bounds.centerY()
        val node = spot.node
        if (!node.refresh() || !node.isVisibleToUser || ScreenWords.label(node) != spot.label ||
            !Rect().also(node::getBoundsInScreen).contains(x, y)) return null
        val top = RiskGuard.pathAt(ax.windows, x, y) ?: return null
        if (top.window != spot.window) return null
        val reacts = top.path.lastOrNull(ScreenWords::reacts)
        // A picture or an empty layer over it lets the touch through. Another button does not.
        if (reacts != null && reacts != spot.button) return null
        return RiskGuard.label(reacts ?: top.path.last())
    }
    /** Looks at the page away from the main thread, then goes on if nothing stopped it meanwhile. */
    private fun <T> check(mine: Int, answer: (String, JSONObject.() -> Unit) -> Unit, look: () -> T, then: (T?) -> Unit) = reader.execute {
        val seen = runCatching(look).getOrNull()
        main.post { if (mine != turn) answer("stopped") {} else if (phone.target() == null) answer("protected") {} else then(seen) }
    }
    /** Goes on only when a finger there would reach these words. The second argument is the label if pressing it is risky. */
    private fun inspect(mine: Int, spot: ScreenWords.Spot, answer: (String, JSONObject.() -> Unit) -> Unit, then: (String, String?) -> Unit) = check(mine, answer, {
        val label = hit(spot)
        Triple(label, label != null && spot.node.isEnabled && spot.button?.isEnabled != false, listOfNotNull(spot.label, label).firstOrNull(RiskGuard::risky)
            ?: spot.label.takeIf { RiskGuard.agrees(it) && RiskGuard.warns(ax.windows, spot.window) })
    }) { seen ->
        val (label, enabled, risky) = seen ?: Triple(null, false, null)
        if (label == null) answer("covered") {} else if (!enabled) answer("disabled") {} else then(label, risky)
    }

    private fun press(mine: Int, spot: ScreenWords.Spot, print: Int, answer: (String, JSONObject.() -> Unit) -> Unit) {
        fun touch() {
            before = print
            phone.press(spot.bounds.centerX(), spot.bounds.centerY()) { ok ->
                since = SystemClock.uptimeMillis()
                answer(if (ok) "ok" else "changed") { if (ok) put("pressed", said(spot.label)) }
            }
        }
        inspect(mine, spot, answer) { label, risky ->
            if (risky == null) touch()
            else phone.ask(risky) { reply ->
                if (mine != turn) answer("stopped") {}
                else if (reply != "ok") answer(reply) {}
                // Press only the same control. The screen can change while the user reads.
                else check(mine, answer, { hit(spot) }) { if (it == label) touch() else answer("changed") {} }
            }
        }
    }

    /** Waits until a text field has the cursor. */
    private fun field(mine: Int, tries: Int, answer: (String, JSONObject.() -> Unit) -> Unit, use: (SkydiveWindows.Target) -> Unit) {
        if (mine != turn) return answer("stopped") {}
        if (phone.busy) return answer("refused") {}
        if (phone.held) { main.postDelayed({ field(mine, tries, answer, use) }, POLL_MS); return }
        val target = phone.target()
        val rest = since + REACT_MS - SystemClock.uptimeMillis()
        if (rest <= 0 && target != null && (target.editor != null || target.input != null)) return use(target)
        if (tries <= 0) return answer(if (target == null) "protected" else "no_field") {}
        main.postDelayed({ field(mine, tries - 1, answer, use) }, maxOf(POLL_MS, rest))
    }

    private fun type(mine: Int, p: JSONObject, tries: Int, answer: (String, JSONObject.() -> Unit) -> Unit) = field(mine, tries, answer) { target ->
        val text = p.getString("text")
        if (phone.secret(target, text, p.optBoolean("replace"))) return@field answer("private") {}
        val node = target.editor?.takeIf(AccessibilityNodeInfo::refresh)
        val filled = node != null && !node.isShowingHintText && !node.text.isNullOrEmpty()
        fun insert(selected: Boolean) = mark(mine, target, answer) { answer(if (phone.edit(target, null, text, selected)) "ok" else "changed") {} }
        when {
            !filled -> insert(false)
            !p.optBoolean("replace") -> answer("has_text") {}
            !phone.edit(target, "ctrl+a", null) -> answer("changed") {}
            // The editor needs a moment to select. The insertion checks the selection once more.
            else -> main.postDelayed({
                if (mine != turn) answer("stopped") {} else insert(true)
            }, SELECT_MS)
        }
    }

    private companion object {
        const val POLL_MS = 200L
        /** Nothing is looked for so soon after a step. */
        const val REACT_MS = 350L
        /** So long the old page is given to go away. A tap that changes nothing costs this much. */
        const val CHANGE_MS = 1500L
        const val NOW_MS = 1200L
        const val STILL_MS = 2500L
        const val SOON_MS = 5000L
        /** So much longer a page may take that still changes, loads or could not be read to its end. Never more. */
        const val MORE_MS = 5000L
        /** A learner waits for the answer, so a word that is not there is given up sooner. */
        const val POINT_MS = 3000L
        const val LOAD_MS = 8000L
        const val OPEN_MS = 5000L
        const val SELECT_MS = 250L
        const val FIELD_TRIES = 15
    }
    /** What the model hears of the words on a page never holds a number that this app stays away from. */
    private fun said(label: String) = if (PrivateWords.shown(label) != null) "(private)" else label.take(60)
}
