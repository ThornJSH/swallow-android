package inc.`fun`.joyride.skydive

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.*
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import inc.`fun`.joyride.R
import kotlin.math.roundToInt

/** The only overlay that takes touches. SkydiveForeground injects no gesture while it is open,
 * so only the person holding the phone can answer. */
internal class SkydiveConfirm(private val ax: SkydiveWindows, private val leaves: (View) -> Unit = {}) : AutoCloseable {
    private val wm = ax.getSystemService(WindowManager::class.java)!!
    private val main = Handler(Looper.getMainLooper())
    private var panel: View? = null
    private var answer: ((Boolean) -> Unit)? = null
    private val expiry = Runnable { reply(false) }
    val open get() = panel != null

    private fun dp(v: Int) = (v * ax.resources.displayMetrics.density).roundToInt()
    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun button(words: Int, fill: Int, ink: Int, value: Boolean) = Button(ax).apply {
        setText(words)
        isAllCaps = false
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ink)
        background = round(fill, 28)
        stateListAnimator = null
        minimumHeight = dp(60)
        // Ignore a touch that passes through another window drawn over this one.
        filterTouchesWhenObscured = true
        setOnClickListener { reply(value) }
    }

    fun ask(label: String, done: (Boolean) -> Unit) = ask(ax.getString(R.string.confirm_title, label.replace('\n', ' ').take(40)),
        ax.getString(R.string.confirm_detail), R.string.confirm_yes, done)

    fun ask(question: String, detail: String, yes: Int, done: (Boolean) -> Unit) = ask(question, detail, yes, R.string.confirm_no, done)
    fun ask(question: String, detail: String, yes: Int, no: Int, done: (Boolean) -> Unit) {
        if (open) return done(false)
        val view = LinearLayout(ax).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xf5181820.toInt(), 28)
            setPadding(dp(20), dp(22), dp(20), dp(20))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
            addView(TextView(ax).apply {
                text = question
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            addView(TextView(ax).apply {
                text = detail
                textSize = 16f
                setTextColor(0xffc8c8d0.toInt())
                setPadding(0, dp(8), 0, dp(18))
            })
            addView(LinearLayout(ax).apply {
                fun cell(margin: Int) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = margin }
                addView(button(no, 0xff3a3a44.toInt(), Color.WHITE, false), cell(0))
                addView(button(yes, Color.WHITE, Color.BLACK, true), cell(dp(12)))
            })
        }
        val width = minOf(wm.maximumWindowMetrics.bounds.width() - dp(24), dp(480))
        wm.addView(view, WindowManager.LayoutParams(width, WRAP_CONTENT, TYPE_ACCESSIBILITY_OVERLAY,
            FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(28)
            title = "Action confirmation"
        })
        panel = view
        answer = done
        main.postDelayed(expiry, TIMEOUT_MS)
    }

    private fun reply(value: Boolean) {
        main.removeCallbacks(expiry)
        val view = panel ?: return
        panel = null
        leaves(view)
        if (view.parent != null) wm.removeViewImmediate(view)
        val done = answer
        answer = null
        done?.invoke(value)
    }

    override fun close() = reply(false)

    private companion object { const val TIMEOUT_MS = 20_000L }
}
