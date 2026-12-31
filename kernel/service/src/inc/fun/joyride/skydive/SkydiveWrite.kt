package inc.`fun`.joyride.skydive

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.*
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import inc.`fun`.joyride.R
import kotlin.math.roundToInt

/** A box over the app that the user is in. It is the only window of this app that takes the focus, because the keyboard
 * needs it. The app under it stays where it is. `leaves` hears of the box before it goes away. */
internal class SkydiveWrite(private val ax: SkydiveWindows, private val desk: WritePad.Desk, private val leaves: (View) -> Unit) : WritePad {
    private val wm = ax.getSystemService(WindowManager::class.java)!!
    private val main = Handler(Looper.getMainLooper())
    private var panel: Panel? = null
    override val open get() = panel != null

    private fun dp(v: Int) = (v * ax.resources.displayMetrics.density).roundToInt()
    private fun round(color: Int, radius: Int, line: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (line != 0) setStroke(maxOf(1, dp(1)), line)
    }
    private fun words(size: Float, color: Int) = TextView(ax).apply {
        textSize = size
        setTextColor(color)
    }
    private fun button(words: Int, strong: Boolean = false, press: () -> Unit) = words(if (strong) 17f else 15f, if (strong) Color.BLACK else Color.WHITE).apply {
        setText(words)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = RippleDrawable(ColorStateList.valueOf(0x44888888), round(if (strong) Color.WHITE else 0xff34343e.toInt(), 24), null)
        // Ignore a touch that passes through another window drawn over this one.
        filterTouchesWhenObscured = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
        setOnClickListener { press() }
    }

    private inner class Panel(page: WritePad.Page) : LinearLayout(ax) {
        private val back = OnBackInvokedCallback { close() }
        private val began = SystemClock.uptimeMillis()
        private var told = false
        private val said = words(15f, 0xffc8c8d0.toInt())
        private val history = object : ScrollView(ax) {
            // A long answer scrolls, and the box stays small enough for the keyboard.
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(dp(120), MeasureSpec.AT_MOST))
        }.apply { addView(said) }
        private val note = words(14f, 0xffffc48a.toInt()).apply {
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = GONE
        }
        val field = EditText(ax).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            setHintTextColor(0xff9a9aa6.toInt())
            setHint(R.string.write_hint)
            background = round(0xff26262e.toInt(), 14, 0x55ffffff)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minimumHeight = dp(52)
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            // On its side the phone would otherwise cover everything with a page of the keyboard.
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(LONGEST))
            setText(page.draft)
            setSelection(text.length)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (told) tell(null)
                    desk.typing()
                }
            })
        }
        private val stop = button(R.string.write_stop) {
            desk.stop()
            hideStop()
        }
        private fun hideStop() { stop.visibility = GONE }

        init {
            orientation = VERTICAL
            background = round(0xfa181820.toInt(), 22, 0x33ffffff)
            setPadding(dp(14), dp(10), dp(14), dp(12))
            accessibilityPaneTitle = ax.getString(R.string.menu_write)
            isFocusableInTouchMode = false
            addView(LinearLayout(ax).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(history, LayoutParams(0, WRAP_CONTENT, 1f))
                addView(words(20f, 0xffc8c8d0.toInt()).apply {
                    text = "✕"
                    contentDescription = ax.getString(R.string.write_close)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(44)
                    minimumWidth = dp(44)
                    filterTouchesWhenObscured = true
                    setOnClickListener { close() }
                })
            })
            addView(LinearLayout(ax).apply {
                gravity = Gravity.BOTTOM
                addView(field, LayoutParams(0, WRAP_CONTENT, 1f))
                addView(button(R.string.write_send, strong = true) { send() }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
            addView(note, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            addView(LinearLayout(ax).apply {
                fun cell() = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) }
                if (page.talks) addView(button(R.string.write_talk) { desk.talk() }, cell())
                addView(stop, cell())
                addView(button(R.string.write_menu) { desk.menu() }, cell())
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            if (!page.stops) hideStop()
            show(page.answer.ifEmpty { ax.getString(if (page.first) R.string.write_first else R.string.voice_greeting) })
        }

        fun show(text: String) {
            said.text = text
            history.post { history.fullScroll(FOCUS_DOWN) }
        }
        fun tell(text: String?) {
            told = text != null
            note.text = text
            note.visibility = if (text == null) GONE else VISIBLE
        }
        private fun send() {
            // A syllable that the keyboard still puts together is part of the text already.
            val text = field.text.toString().trim()
            if (text.isEmpty()) return tell(ax.getString(R.string.write_empty))
            desk.send(text)?.let(::tell)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        }
        override fun onDetachedFromWindow() {
            findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(back)
            super.onDetachedFromWindow()
        }
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP) close()
            return true
        }
        override fun onWindowFocusChanged(focused: Boolean) {
            super.onWindowFocusChanged(focused)
            if (focused) keyboard()
        }
        fun keyboard() {
            field.requestFocus()
            ax.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0)
        }

        private var found = false
        private var missed = false
        /** Android tells a window over the apps nothing about the keyboard, so its place is asked for. */
        fun stand() {
            val screen = wm.maximumWindowMetrics.bounds
            val bars = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val keys = keyboardTop()
            val missing = ax.getString(R.string.write_no_keyboard)
            if (keys != null && !found) {
                found = true
                desk.keyboard(true)
                // It came late, as it does on a slow phone.
                if (missed && note.text.toString() == missing) tell(null)
            } else if (!found && !missed && SystemClock.uptimeMillis() - began > KEYBOARD_MS) {
                missed = true
                desk.keyboard(false)
                tell(missing)
            }
            val gap = dp(6)
            val floor = WritePlace.floor(screen.height(), screen.height() - bars.bottom, keys)
            val from = bars.top + gap
            val room = if (floor - from < dp(250)) GONE else VISIBLE
            if (said.visibility != room) said.visibility = room
            val width = minOf(screen.width() - 2 * gap, dp(560))
            if (this.height == 0) measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val h = if (this.height == 0) measuredHeight else this.height
            val at = place(width, (screen.width() - width) / 2, WritePlace.top(floor, from, h, gap))
            if (parent == null) wm.addView(this, at)
            else if ((layoutParams as WindowManager.LayoutParams).let { it.x != at.x || it.y != at.y || it.width != at.width }) wm.updateViewLayout(this, at)
        }
        private fun place(w: Int, left: Int, y0: Int) = WindowManager.LayoutParams(w, WRAP_CONTENT, TYPE_ACCESSIBILITY_OVERLAY,
            FLAG_NOT_TOUCH_MODAL or FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = SOFT_INPUT_STATE_ALWAYS_VISIBLE or SOFT_INPUT_ADJUST_NOTHING
            windowAnimations = 0
            x = left
            y = y0
            title = "Swallow writing"
        }
    }

    private fun keyboardTop(): Int? {
        val box = Rect()
        runCatching { ax.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.getBoundsInScreen(box) }
        return box.top.takeUnless { box.isEmpty }
    }

    private val watch = object : Runnable {
        override fun run() {
            val view = panel ?: return
            view.stand()
            main.postDelayed(this, WATCH_MS)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun open(page: WritePad.Page) {
        if (open) return
        val view = Panel(page)
        // Nothing counts as open when Android refuses the window.
        view.stand()
        panel = view
        main.postDelayed(watch, WATCH_MS)
    }

    override fun answered(text: String) { panel?.show(text) }

    override fun close() {
        val view = panel ?: return
        panel = null
        main.removeCallbacks(watch)
        val draft = view.field.text.toString()
        runCatching { ax.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0) }
        leaves(view)
        if (view.parent != null) wm.removeViewImmediate(view)
        desk.closed(draft)
    }

    private companion object {
        const val WATCH_MS = 120L
        /** Longer than a keyboard needs on a slow phone. */
        const val KEYBOARD_MS = 2_500L
        const val LONGEST = 2_000
    }
}
