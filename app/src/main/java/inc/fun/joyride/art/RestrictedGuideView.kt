package inc.`fun`.joyride.art

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator
import inc.`fun`.joyride.R

/** A drawn example of the App info page on stock Android: the three dots, then Allow restricted settings. */
internal class RestrictedGuideView(context: Context) : View(context) {
    private val icon = requireNotNull(context.getDrawable(R.mipmap.ic_launcher))
    private val name = context.getString(R.string.app_name)
    private val info = context.getString(R.string.stock_app_info)
    private val allow = context.getString(R.string.galaxy_allow_restricted)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val steps = ValueAnimator.ofFloat(0f, 2f).apply {
        duration = 4400L
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { invalidate() }
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && ValueAnimator.areAnimatorsEnabled()) { if (!steps.isStarted) steps.start() } else steps.cancel()
    }

    override fun onDetachedFromWindow() {
        steps.cancel()
        super.onDetachedFromWindow()
    }

    // Without animation the second step shows, because it also contains the first.
    override fun onDraw(canvas: Canvas) = drawFrame(canvas, if (steps.isStarted) steps.animatedValue as Float else 1.5f)

    internal fun drawFrame(canvas: Canvas, at: Float) = with(canvas) {
        val side = minOf(width / 360f, height / 230f)
        save()
        translate((width - 360f * side) / 2, (height - 230f * side) / 2)
        scale(side, side)
        box(0f, 0f, 360f, 230f, 22f, 0xff15181d.toInt())
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.4f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.WHITE
        drawLine(22f, 34f, 38f, 34f, paint)
        drawLine(22f, 34f, 29f, 27f, paint)
        drawLine(22f, 34f, 29f, 41f, paint)
        paint.style = Paint.Style.FILL
        label(info, 54f, 34f, 18f, bold = true)
        paint.color = Color.WHITE
        for (i in -1..1) drawCircle(332f, 34f + 6.5f * i, 2f, paint)
        icon.setBounds(150, 72, 210, 132)
        icon.draw(this)
        label(name, 180f, 152f, 18f, bold = true, center = true)
        for (x in listOf(40f, 140f, 240f)) box(x, 178f, x + 80f, 206f, 14f, 0xff2b3442.toInt())
        val phase = at % 1f
        if (at < 1f) ring(332f, 34f, 19f, phase)
        else {
            box(150f, 54f, 348f, 104f, 10f, 0xff303844.toInt())
            label(allow, 166f, 79f, 16f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f
            paint.color = SwallowView.SKY
            drawRoundRect(150f, 54f, 348f, 104f, 10f, 10f, paint)
            paint.style = Paint.Style.FILL
            ring(300f, 79f, 14f, phase)
        }
        restore()
    }

    private fun Canvas.ring(x: Float, y: Float, radius: Float, phase: Float) {
        val fade = 1 - ((phase - .3f) / .6f).coerceIn(0f, 1f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = SwallowView.SKY
        paint.alpha = (255 * fade).toInt()
        drawCircle(x, y, radius + 6f * (1 - fade), paint)
        paint.style = Paint.Style.FILL
        paint.alpha = 255
    }

    private fun Canvas.box(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        paint.color = color
        drawRoundRect(l, t, r, b, radius, radius, paint)
    }

    private fun Canvas.label(value: String, x: Float, cy: Float, size: Float, bold: Boolean = false, center: Boolean = false) {
        paint.color = Color.WHITE
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textSize = size
        paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
        drawText(value, x, cy - (paint.ascent() + paint.descent()) / 2, paint)
        paint.textAlign = Paint.Align.LEFT
    }
}
