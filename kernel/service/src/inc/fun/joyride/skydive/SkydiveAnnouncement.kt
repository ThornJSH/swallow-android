package inc.`fun`.joyride.skydive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.CharacterStyle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import inc.`fun`.joyride.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/** A transient message. Replacing the text starts a fresh reading interval. */
internal class SkydiveAnnouncement(context: Context, private val durationMs: Long,
    private val besideCursor: Boolean = false) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private val words = TextView(context).apply {
        maxLines = LINES
        ellipsize = TextUtils.TruncateAt.END
        textSize = SkydiveBubble.TEXT_SIZE
        typeface = SkydiveBubble.typeface
        setTextColor(Color.WHITE)
        includeFontPadding = false
    }
    private val bubble = SkydiveBubble(resources.displayMetrics.density, words.paint)
    private var dots: ValueAnimator? = null

    // Change only the paint of the existing glyphs. Their advances and baseline stay fixed.
    private class Dot : CharacterStyle() {
        var opacity = 255
        override fun updateDrawState(paint: TextPaint) { paint.alpha = opacity }
    }

    private fun showConnecting(value: String) {
        val text = SpannableString(value)
        val marks = List(3) { i ->
            val start = value.length - 3 + i
            Dot().also { text.setSpan(it, start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
        words.text = text
        dots = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1050L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { animation ->
                marks.forEachIndexed { i, dot ->
                    val phase = animation.animatedFraction - i * 0.18
                    dot.opacity = (166 + 89 * cos(2 * PI * phase)).roundToInt()
                }
                words.invalidate()
            }
            start()
        }
    }

    private var fading = false
    /** What stays until it is taken away. Other messages only cover it for a while. */
    var standing: String? = null
        set(value) {
            field = value
            if (value != null) show(value, persistent = true, lines = standingLines) else dismiss()
        }
    /** Set before `standing`. */
    var standingLines = LINES
    private val expiry = Runnable { standing?.let { show(it, persistent = true, lines = standingLines) } ?: if (besideCursor) fadeOut() else dismiss() }

    init {
        visibility = INVISIBLE
        gravity = Gravity.CENTER_VERTICAL
        background = bubble
        words.setLineSpacing(bubble.lineGap.toFloat(), 1f)
        if (!besideCursor) addView(ImageView(context).apply {
            setImageResource(R.drawable.swallow_bird)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, dp(24), dp(24))
        addView(words, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            if (!besideCursor) marginStart = dp(8)
        })
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        bubble.fit(words.lineCount, height)
    }

    /** `lines`: how many may show. An answer in writing gets more room, and more time in `ms`. */
    fun show(value: String, persistent: Boolean = false, ms: Long = durationMs, lines: Int = LINES): Boolean {
        if (!isAttachedToWindow || value.isBlank() || value.length > 8192) return false
        dots?.cancel()
        dots = null
        words.maxLines = lines
        if (besideCursor && persistent && value.endsWith("...") && ValueAnimator.areAnimatorsEnabled()) {
            showConnecting(value)
        } else words.text = value.trim()
        removeCallbacks(expiry)
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            if (!besideCursor) {
                alpha = 0f
                translationY = -dp(8).toFloat()
                animate().alpha(1f).translationY(0f).setDuration(140).start()
            }
        }
        if (!persistent) postDelayed(expiry, ms)
        return true
    }

    fun shows(value: String) = visibility == VISIBLE && words.text.toString() == value
    /** Takes this one message away, if it is still the one that shows. */
    fun end(value: String) { if (shows(value)) expiry.run() }

    fun fadeOut() {
        if (visibility != VISIBLE || fading) return
        fading = true
        removeCallbacks(expiry)
        animate().alpha(0f).setDuration(160).withEndAction { dismiss() }.start()
    }

    fun dismiss() {
        if (visibility != VISIBLE) return
        removeCallbacks(expiry)
        dots?.cancel()
        dots = null
        animate().cancel()
        visibility = INVISIBLE
        fading = false
        alpha = 1f
        words.text = null
    }

    override fun onDetachedFromWindow() {
        dismiss()
        super.onDetachedFromWindow()
    }

    companion object {
        const val LINES = 5
        /** For an answer to somebody who can't hear it. */
        const val ANSWER_LINES = 9
        private const val LETTER_MS = 90L
        /** Time to read an answer. */
        fun readingMs(length: Int, least: Long) = (length * LETTER_MS).coerceIn(least, 30_000L)
    }
}
