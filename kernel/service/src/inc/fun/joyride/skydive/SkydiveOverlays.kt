package inc.`fun`.joyride.skydive

import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.view.WindowManager.LayoutParams.*
import android.widget.*
import android.os.SystemClock
import inc.`fun`.joyride.R
import org.json.JSONObject
import kotlin.math.roundToInt

/** The cursor, ink and messages never intercept user touches. Only the clear window of SkydiveMenu does. */
internal class SkydiveOverlays(private val ax: SkydiveWindows, announcementMs: Long,
    offer: () -> Pair<String, List<MenuChoice>>, changed: () -> Unit, choose: (MenuChoice) -> Unit) : AutoCloseable {
    private val wm = ax.getSystemService(WindowManager::class.java)!!
    private fun dp(v: Int) = (v * ax.resources.displayMetrics.density).roundToInt()
    private fun layout(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(w, h, TYPE_ACCESSIBILITY_OVERLAY,
        FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or flags, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
    private val topInset = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
        WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
    private val readMs = announcementMs
    private val banner = SkydiveAnnouncement(ax, announcementMs)
    private val ink = SkydiveInk(ax)
    private val pointer = SkydivePointer(ax)
    private val ring = SkydiveMark(ax)
    private val layer = FrameLayout(ax).apply {
        clipChildren = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(ink, MATCH_PARENT, MATCH_PARENT)
        addView(ring, MATCH_PARENT, MATCH_PARENT)
        addView(pointer, MATCH_PARENT, MATCH_PARENT)
        addView(banner, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { setMargins(dp(16), topInset + dp(8), dp(16), dp(48)) })
    }
    /** The moving parts of this app, so that they don't count as a change of the user's screen. */
    val own = OwnParts(SystemClock::uptimeMillis)
    private var measured = 0f
    private var statusBar = 0f
    private val watch = ViewTreeObserver.OnPreDrawListener { own.put(parts()); true }

    private fun parts(): List<Part> {
        val w = layer.width.toFloat()
        val h = layer.height.toFloat()
        if (w == 0f || h == 0f) return emptyList()
        val edge = dp(4)
        val boxes = pointer.parts()
        ring.part()?.let(boxes::add)
        if (banner.visibility == View.VISIBLE) boxes.add(RectF(banner.x, banner.y, banner.x + banner.width, banner.y + banner.height))
        // Android counts the seconds of screen sharing up there, and an overlay isn't told whether the bar shows.
        if (measured != h) {
            measured = h
            statusBar = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top.toFloat()
        }
        boxes.add(RectF(0f, 0f, w, statusBar))
        return boxes.map { Part((it.left - edge) / w, (it.top - edge) / h, (it.right + edge) / w, (it.bottom + edge) / h) }
    }

    val menu = SkydiveMenu(ax, pointer::carry, offer, changed, choose)
    val drawn get() = ink.drawn
    /** The model works on something, as far as the bird shows. */
    val thinking get() = pointer.mood == SkydivePointer.Mood.THINKING || pointer.mood == SkydivePointer.Mood.ASKING
    /** The model is at work, and not only waiting for an answer. */
    val thinks get() = pointer.mood == SkydivePointer.Mood.THINKING
    fun rest(value: Boolean) { pointer.resting = value }
    fun erase() = ink.clear()
    /** It listens to whoever speaks, and the bird shows it. */
    fun attend(value: Boolean) { pointer.attentive = value }
    var teaching
        get() = pointer.teaching
        set(value) { pointer.teaching = value }
    fun nudge() = ring.call()

    /** Marks a place for the user's own finger. Neither the bird nor a message may lie on it. `floor` is where the
     * keyboard or the buttons of the phone begin. */
    fun mark(mark: SkydiveLesson.Mark?, floor: Int) {
        val same = mark != null && ring.shows(mark.say)
        waits = false
        asked = null
        banner.standingLines = SkydiveAnnouncement.LINES
        marked = mark != null
        ring.show(mark)
        if (mark == null) {
            pointer.sit(null)
            menu.away(null)
            banner.standing = null
            return settle(true, 0)
        }
        val p = mark.place
        val w = layer.width.toFloat()
        val h = layer.height.toFloat()
        val d = ax.resources.displayMetrics.density
        // The bird watches from the side of an arrow.
        val spot = if (mark.swipe == "up" || mark.swipe == "down") Perch.at(p.left.toFloat() - 20*d, p.exactCenterY() - 1, p.right.toFloat() + 20*d, p.exactCenterY() + 1, w, h, d)
            else Perch.at(p.left.toFloat(), p.top.toFloat(), p.right.toFloat(), p.bottom.toFloat(), w, h, d)
        pointer.sit(spot)
        // Where the bird finds no room beside the place, it can't be pressed for now. The place always can.
        menu.away(RectF(p))
        settle(p.top > topInset + dp(150), layer.height - floor)
        if (!same) banner.standing = mark.say
    }
    private fun settle(above: Boolean, below: Int) {
        val at = banner.layoutParams as FrameLayout.LayoutParams
        val gravity = (if (above) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        val bottom = if (above) dp(48) else below + dp(24)
        if (at.gravity == gravity && at.bottomMargin == bottom) return
        at.gravity = gravity
        at.bottomMargin = bottom
        banner.layoutParams = at
    }

    init {
        pointer.settled = { pointer.body().let { menu.follow(it?.first, it?.second?.x ?: 0f, it?.second?.y ?: 0f) } }
        layer.viewTreeObserver.addOnPreDrawListener(watch)
        pointer.connecting()
        wm.addView(layer, layout(MATCH_PARENT, MATCH_PARENT, FLAG_NOT_TOUCHABLE or FLAG_KEEP_SCREEN_ON))
    }

    fun connected(voice: Boolean) {
        if (voice) pointer.greet() else pointer.finishConnecting()
    }

    fun dismissGreeting() = pointer.dismissGreeting()

    /** It already says what is going on. */
    val explains get() = waits
    private var waits = false
    private val calm = Runnable { if (waits) { waits = false; banner.standing = null } }
    /** Stays until the assistant says or shows something, but not for long. A new page does not take it away. */
    fun waiting(value: String) {
        layer.removeCallbacks(calm)
        waits = true
        banner.standing = value
        layer.postDelayed(calm, 10_000)
    }
    private var marked = false
    private var asked: String? = null
    /** An answer for somebody who reads it. A question stays until it is answered, unless a lesson has its own words there. */
    fun answer(value: String, asks: String?) {
        calm.run()
        answered()
        if (asks != null && !marked) {
            asked = value + "\n" + asks
            banner.standingLines = SkydiveAnnouncement.ANSWER_LINES
            banner.standing = asked
            pointer.dismissGreeting()
        } else if (banner.show(value, ms = SkydiveAnnouncement.readingMs(value.length, readMs), lines = SkydiveAnnouncement.ANSWER_LINES)) pointer.dismissGreeting()
    }
    /** The question is answered, or no longer matters. */
    fun answered() {
        if (asked == null) return
        asked = null
        banner.standingLines = SkydiveAnnouncement.LINES
        banner.standing = null
    }
    /** Android tells of the next frame only when something moves, and a picture after the box has to be a new one. */
    fun refresh() {
        layer.invalidate()
        pointer.invalidate()
        banner.invalidate()
    }
    private var slow: String? = null
    /** Stays until the assistant goes on, and gives the place back to the instruction that stood there. Null takes it away. */
    fun slow(value: String?) {
        val old = slow
        slow = value
        if (value != null) { if (banner.show(value, persistent = true)) pointer.dismissGreeting() }
        else if (old != null) banner.end(old)
    }
    fun announce(value: String): Boolean {
        calm.run()
        return say(value)
    }
    private fun say(value: String) = banner.show(value).also { if (it) pointer.dismissGreeting() }

    fun draw(params: JSONObject, width: Int, height: Int): Boolean {
        if (!layer.isAttachedToWindow) return false
        if (params.optBoolean("clear")) {
            ink.clear()
            banner.dismiss()
            return true
        }
        return ink.add(params, width, height).also { if (it) pointer.dismissGreeting() }
    }

    fun point(x: Float, y: Float, press: Boolean, travelMs: Long = 100) {
        pointer.point(x, y, press, travelMs)
    }

    fun cue(kind: String) = pointer.cue(kind)

    fun targetChanged(available: Boolean) {
        ink.clear()
        pointer.targetChanged(available)
        // The keyboard opening is no reason to take an instruction away.
        val late = slow?.takeIf(banner::shows)
        banner.standing.let { if (it != null && available) banner.standing = it else banner.dismiss() }
        if (late != null && available) banner.show(late, persistent = true)
    }

    fun showEndPill(message: String): Boolean {
        if (SkydiveWindows.instance !== ax || layer.parent == null ||
            ax.getSystemService(android.app.KeyguardManager::class.java)!!.isKeyguardLocked ||
            !ax.getSystemService(android.os.PowerManager::class.java)!!.isInteractive) return false
        close()
        val icon = ax.getDrawable(R.drawable.notification_swallow)!!.apply { setBounds(0, 0, dp(18), dp(18)) }
        val notice = TextView(ax).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            background = GradientDrawable().apply {
                setColor(0xff101014.toInt())
                cornerRadius = dp(32).toFloat()
                setStroke(maxOf(1, dp(1) - 1), 0x55ffffff)
            }
            text = message
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(7)
            setPadding(dp(17), dp(8), dp(17), dp(8))
            minimumHeight = dp(36)
        }
        wm.addView(notice, layout(WRAP_CONTENT, WRAP_CONTENT, FLAG_NOT_TOUCHABLE).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topInset + dp(6)
            title = "Session end"
        })
        ax.keepEndPill(notice, 5_000L)
        return true
    }

    override fun close() {
        targetChanged(false)
        menu.close()
        if (layer.parent != null) wm.removeViewImmediate(layer)
    }
}
