package inc.`fun`.joyride.skydive

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.*
import android.view.WindowManager.LayoutParams.*
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.LinearLayout
import android.widget.TextView
import inc.`fun`.joyride.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** What the small menu of the swallow can offer. */
internal enum class MenuChoice(val words: Int, val icon: Int) {
    WRITE(R.string.menu_write, R.drawable.menu_write),
    STOP(R.string.menu_stop, R.drawable.menu_stop),
    PAUSE(R.string.menu_pause, R.drawable.menu_pause),
    RESUME(R.string.menu_resume, R.drawable.menu_resume),
    MUTE(R.string.mute_microphone, R.drawable.menu_mic_off),
    UNMUTE(R.string.unmute_microphone, R.drawable.menu_mic),
    TALK(R.string.write_talk, R.drawable.menu_mic),
    ERASE(R.string.menu_erase, R.drawable.menu_erase),
    SHOW(R.string.menu_show, R.drawable.menu_show),
    TEACH(R.string.menu_teach, R.drawable.menu_teach),
    HELP(R.string.menu_help, R.drawable.menu_help),
    END(R.string.menu_end, R.drawable.menu_end);

    companion object {
        /** Only what makes sense now. `muted` is null when the session has no microphone. `shut` is true while the
         * screen holds something private, and `mayShow` when the user wants to decide about that. `writing` is null where
         * nobody can write, and true when the user wrote last, so that the microphone and the voice are off. */
        fun now(connected: Boolean, paused: Boolean, acting: Boolean, muted: Boolean?, drawn: Boolean, shut: Boolean = false, mayShow: Boolean = false,
            teaching: Boolean? = null, writing: Boolean? = null) =
            if (paused) listOf(RESUME, END) else if (shut) (if (mayShow) listOf(SHOW, END) else listOf(END)) else buildList {
                if (connected && writing != null) add(WRITE)
                if (connected && acting) add(STOP)
                if (connected) add(PAUSE)
                if (muted != null) add(if (connected && writing == true) TALK else if (muted) UNMUTE else MUTE)
                if (drawn) add(ERASE)
                if (connected && teaching != null) add(if (teaching) HELP else TEACH)
                add(END)
            }
    }
}

/** Where the clear window over the swallow is or was a moment ago. Times are uptime milliseconds. */
internal class WayClear(private val memoryMs: Long) {
    private class Left(val box: RectF, val at: Long)
    private var here: RectF? = null
    private val left = ArrayDeque<Left>()

    fun moved(box: RectF?, now: Long) {
        val old = here
        if (old == box) return
        if (old != null) left.addLast(Left(old, now))
        here = box
    }
    /** Another window of this app went away here, such as the menu. For some frames it can still catch a touch. */
    fun passed(box: RectF, now: Long) { left.addLast(Left(box, now)) }
    fun covers(x: Float, y: Float) = here?.let { inside(it, x, y) } == true
    /** Places that could still catch a touch at this point, because Android moves a window some frames after it was asked to. */
    fun suspects(x: Float, y: Float, now: Long): List<RectF> {
        while (left.isNotEmpty() && now - left.first().at >= memoryMs) left.removeFirst()
        return (left.map { it.box } + listOfNotNull(here)).filter { inside(it, x, y) }
    }
    /** Android said that nothing is there any more. */
    fun gone(boxes: List<RectF>) { left.removeAll { it.box in boxes } }
    private fun inside(b: RectF, x: Float, y: Float) = x >= b.left && x < b.right && y >= b.top && y < b.bottom
}

/** A clear window that follows the swallow, so that it can be pressed or dragged aside, and the menu it opens.
 * The swallow points with its beak, and that point always stays free. Main thread only. */
internal class SkydiveMenu(private val ax: SkydiveWindows, private val carry: (Float, Float) -> Unit,
    private val offer: () -> Pair<String, List<MenuChoice>>, private val changed: () -> Unit,
    private val choose: (MenuChoice) -> Unit) : AutoCloseable {
    private val wm = ax.getSystemService(WindowManager::class.java)!!
    private val main = Handler(Looper.getMainLooper())
    private val way = WayClear(WAY_MS)
    private var box: RectF? = null
    private var shownAt: RectF? = null
    private var stepAside = false
    private var hidden: RectF? = null
    /** The user touched something else. Android tells only that, not where. */
    var elsewhere: () -> Unit = {}
    /** Asked before the menu opens. True when the press only called the swallow, or opened the box to write in. */
    var called: () -> Boolean = { false }
    private var closed = false
    private var closedAt = 0L
    private var panel: View? = null
    val open get() = panel != null
    private val expiry = Runnable { dismiss() }
    private val back = Runnable { stepAside = false; place() }
    /** The last touch of this app itself. If Android was slow to move the window, it must not open the menu. */
    private var ours: Triple<Float, Float, Long>? = null
    private var caught = false

    private fun dp(v: Int) = (v * ax.resources.displayMetrics.density).roundToInt()
    private fun window(w: Int, h: Int, name: String, flags: Int = 0) = WindowManager.LayoutParams(w, h, TYPE_ACCESSIBILITY_OVERLAY,
        FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCH_MODAL or FLAG_LAYOUT_IN_SCREEN or flags, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = name
    }

    private val handle = object : View(ax) {
        private var downX = 0f
        private var downY = 0f
        private var baseX = 0f
        private var baseY = 0f
        private var dragging = false
        private val slop = ViewConfiguration.get(ax).scaledTouchSlop
        init {
            contentDescription = ax.getString(R.string.menu_handle)
            filterTouchesWhenObscured = true
        }
        @SuppressLint("ClickableViewAccessibility") // performClick runs when the finger did not move.
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> { elsewhere(); return false }
                MotionEvent.ACTION_DOWN -> {
                    ours?.let { (x, y, at) ->
                        if (hypot(e.rawX - x, e.rawY - y) < 3 && e.downTime - at < OURS_MS) {
                            caught = true
                            return false
                        }
                    }
                    downX = e.rawX
                    downY = e.rawY
                    baseX = tipX
                    baseY = tipY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && hypot(e.rawX - downX, e.rawY - downY) > slop) {
                        dragging = true
                        dismiss()
                    }
                    if (dragging) carry(baseX + e.rawX - downX, baseY + e.rawY - downY)
                }
                MotionEvent.ACTION_UP -> if (dragging) carry(baseX + e.rawX - downX, baseY + e.rawY - downY) else performClick()
            }
            return true
        }
        override fun performClick(): Boolean {
            super.performClick()
            // The same press already closed the menu as a touch outside it.
            if (open || SystemClock.uptimeMillis() - closedAt < REOPEN_MS) dismiss() else if (!called()) show()
            return true
        }
    }
    private var tipX = 0f
    private var tipY = 0f

    /** The swallow is here now, or nowhere. */
    fun follow(body: RectF?, x: Float, y: Float) {
        box = body
        tipX = x
        tipY = y
        if (body == null) dismiss()
        place()
    }

    /** Nothing of this window may lie here, because the user should press it. */
    fun away(from: RectF?) {
        if (hidden == from) return
        hidden = from
        place()
    }

    private fun place() {
        val next = box?.takeUnless { stepAside || closed || hidden?.let { h -> RectF.intersects(h, it) } == true }
        if (next == shownAt) return
        way.moved(next, SystemClock.uptimeMillis())
        shownAt = next
        if (next == null) {
            if (handle.parent != null) wm.removeViewImmediate(handle)
            return
        }
        val params = window((next.right - next.left).roundToInt(), (next.bottom - next.top).roundToInt(), "Swallow handle", FLAG_WATCH_OUTSIDE_TOUCH).apply {
            x = next.left.roundToInt()
            y = next.top.roundToInt()
            // The window must be where it says at once. A slow slide would catch touches on the way.
            windowAnimations = 0
        }
        if (handle.parent == null) wm.addView(handle, params) else wm.updateViewLayout(handle, params)
    }

    /** Runs `go` once a touch at this point can't land on the window over the swallow. It gets false when Android
     * still shows the window there after a long wait, and then nothing may be pressed. */
    fun makeWay(x: Float, y: Float, go: (Boolean) -> Unit) {
        val suspects = way.suspects(x, y, SystemClock.uptimeMillis())
        fun start(clear: Boolean) {
            ours = Triple(x, y, SystemClock.uptimeMillis())
            caught = false
            go(clear)
        }
        if (suspects.isEmpty()) return start(true)
        if (way.covers(x, y)) {
            stepAside = true
            place()
        }
        if (stepAside) {
            main.removeCallbacks(back)
            main.postDelayed(back, ASIDE_MS)
        }
        val from = SystemClock.uptimeMillis()
        fun look() {
            if (closed) return start(false)
            if (suspects.none(::shown)) {
                way.gone(suspects)
                return start(true)
            }
            if (SystemClock.uptimeMillis() - from > GIVE_UP_MS) {
                Log.w("Joyride", "The swallow is still in the way")
                return start(false)
            }
            main.postDelayed(::look, LOOK_MS)
        }
        main.postDelayed(::look, LOOK_MS)
    }
    /** Asks Android itself. Its list of windows comes from the same place that decides where a touch goes. */
    private fun shown(box: RectF): Boolean {
        ax.clearCache()
        val at = Rect()
        return ax.windows.any {
            if (it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return@any false
            it.getBoundsInScreen(at)
            abs(at.left - box.left) < 3 && abs(at.top - box.top) < 3 && abs(at.right - box.right) < 3 && abs(at.bottom - box.bottom) < 3
        }
    }
    /** True when the last touch of this app landed on the swallow after all, so the page never got it. */
    fun missed() = caught.also { caught = false }

    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun show() {
        if (open) return
        val body = box ?: return
        val (note, choices) = offer()
        val view = LinearLayout(ax).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xfa181820.toInt(), 22).apply { setStroke(maxOf(1, dp(1)), 0x33ffffff) }
            setPadding(dp(8), dp(8), dp(8), dp(8))
            accessibilityPaneTitle = ax.getString(R.string.menu_handle)
            addView(TextView(ax).apply {
                text = note
                textSize = 14f
                setTextColor(0xffc8c8d0.toInt())
                setPadding(dp(14), dp(6), dp(14), dp(6))
            })
            for (choice in choices) addView(TextView(ax).apply {
                val ink = if (choice == MenuChoice.END) 0xffff9b8a.toInt() else Color.WHITE
                setText(choice.words)
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ink)
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(14), dp(6), dp(18), dp(6))
                val icon = ax.getDrawable(choice.icon)!!.mutate().apply { setTint(ink); setBounds(0, 0, dp(24), dp(24)) }
                setCompoundDrawablesRelative(icon, null, null, null)
                compoundDrawablePadding = dp(14)
                background = RippleDrawable(ColorStateList.valueOf(0x44ffffff), null, round(Color.WHITE, 16))
                // Ignore a touch that passes through another window drawn over this one.
                filterTouchesWhenObscured = true
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = "android.widget.Button"
                    }
                }
                setOnClickListener { dismiss(); choose(choice) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            @SuppressLint("ClickableViewAccessibility")
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) dismiss(); false }
        }
        val screen = wm.maximumWindowMetrics.bounds
        val bars = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val gap = dp(6)
        view.measure(View.MeasureSpec.makeMeasureSpec(minOf(screen.width() - 2 * dp(12), dp(320)), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val w = view.measuredWidth
        val h = view.measuredHeight
        val at = menuAt(body.left, body.top, body.right, body.bottom, w, h, screen.width(), bars.top + gap, screen.height() - bars.bottom - gap, gap)
        wm.addView(view, window(w, h, "Swallow menu", FLAG_WATCH_OUTSIDE_TOUCH).apply {
            x = at.first
            y = at.second
        })
        panel = view
        main.postDelayed(expiry, SHOWN_MS)
        changed()
    }

    private fun dismiss() {
        main.removeCallbacks(expiry)
        val view = panel ?: return
        panel = null
        closedAt = SystemClock.uptimeMillis()
        passed(view)
        if (view.parent != null) wm.removeViewImmediate(view)
        changed()
    }

    /** Call this before a window of this app goes away, so that the next touch waits until it really has. */
    fun passed(view: View) {
        val at = IntArray(2).also(view::getLocationOnScreen)
        way.passed(RectF(at[0].toFloat(), at[1].toFloat(), (at[0] + view.width).toFloat(), (at[1] + view.height).toFloat()), SystemClock.uptimeMillis())
    }

    /** Nothing may stay on the screen after the session. */
    override fun close() {
        closed = true
        dismiss()
        place()
        main.removeCallbacksAndMessages(null)
    }

    internal companion object {
        private const val SHOWN_MS = 8_000L
        private const val REOPEN_MS = 400L
        /** Longer than Android needs to move a window, even on a slow phone. */
        private const val WAY_MS = 3_000L
        private const val LOOK_MS = 40L
        private const val GIVE_UP_MS = 2_500L
        private const val ASIDE_MS = 700L
        private const val OURS_MS = 500L

        /** Under the swallow, else over it, and always whole on the screen. */
        fun menuAt(left: Float, top: Float, right: Float, bottom: Float, w: Int, h: Int, width: Int, from: Int, to: Int, gap: Int): Pair<Int, Int> {
            val x = ((left + right) / 2 - w / 2).roundToInt().coerceIn(gap, maxOf(gap, width - w - gap))
            val under = bottom.roundToInt() + gap
            val over = top.roundToInt() - gap - h
            val y = if (under + h <= to) under else if (over >= from) over else maxOf(from, to - h)
            return x to y
        }
    }
}
