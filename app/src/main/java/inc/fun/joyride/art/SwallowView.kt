package inc.`fun`.joyride.art

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import inc.`fun`.joyride.R
import kotlin.math.PI
import kotlin.math.sin

/** 동글 제비 under the sky of the app icon. A slow glide is its only motion. */
internal class SwallowView(context: Context, private val scene: Scene) : View(context) {
    enum class Scene { WELCOME, KEY, ACCESS, HOME }

    private val bird = requireNotNull(context.getDrawable(R.drawable.swallow_bird))
    private val pointer = requireNotNull(context.getDrawable(R.drawable.swallow_pressing))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sky = LinearGradient(0f, 0f, 0f, 240f, SKY_TOP, SKY, Shader.TileMode.CLAMP)
    private val disc = Path().apply { addCircle(120f, 120f, 118f, Path.Direction.CW) }
    private var time = 0f
    private val glide = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 5200L
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            time = it.animatedValue as Float
            // A calm picture needs no more than about 30 frames a second.
            if (++ticks % 2 == 0) invalidate()
        }
    }
    private var ticks = 0
    private var live = false

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** A ring around the sky shows that a session is running. */
    fun setLive(value: Boolean) {
        if (live == value) return
        live = value
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && ValueAnimator.areAnimatorsEnabled()) { if (!glide.isStarted) glide.start() }
        else glide.cancel()
    }

    override fun onDetachedFromWindow() {
        glide.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) = with(canvas) {
        val side = minOf(width, height) / 240f
        save()
        translate((width - side * 240f) / 2, (height - side * 240f) / 2)
        scale(side, side)
        paint.style = Paint.Style.FILL
        paint.shader = sky
        drawPath(disc, paint)
        paint.shader = null
        if (live) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 7f
            paint.color = RUST
            drawCircle(120f, 120f, 114f, paint)
            paint.style = Paint.Style.FILL
        }
        val wave = sin(2 * PI * time).toFloat()
        val tilt = sin(2 * PI * time + 1).toFloat()
        when (scene) {
            Scene.WELCOME -> fly(120f, 122f + 5 * wave, 186f, 2.5f * tilt)
            Scene.HOME -> fly(120f, 94f + 3 * wave, 150f, 2f * tilt)
            Scene.KEY -> {
                fly(112f, 100f + 4 * wave, 158f, 2f * tilt)
                key()
            }
            Scene.ACCESS -> phone()
        }
        restore()
    }

    private fun Canvas.fly(x: Float, y: Float, size: Float, angle: Float) {
        save()
        rotate(angle, x, y)
        bird.setBounds((x - size / 2).toInt(), (y - size / 2).toInt(), (x + size / 2).toInt(), (y + size / 2).toInt())
        bird.draw(this)
        restore()
    }

    private fun Canvas.box(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        paint.color = color
        drawRoundRect(l, t, r, b, radius, radius, paint)
    }

    /** A key on a tag, in the rust of the swallow's throat. */
    private fun Canvas.key() {
        paint.color = Color.WHITE
        drawCircle(172f, 172f, 33f, paint)
        paint.color = RUST
        drawCircle(172f, 172f, 29f, paint)
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        drawCircle(164f, 164f, 7.5f, paint)
        drawLine(169.5f, 169.5f, 184f, 184f, paint)
        drawLine(178f, 178f, 183f, 173f, paint)
        paint.style = Paint.Style.FILL
    }

    /** The beak of the on-screen swallow marks what it presses. */
    private fun Canvas.phone() {
        box(76f, 34f, 164f, 206f, 16f, NAVY)
        box(82f, 42f, 158f, 198f, 10f, Color.WHITE)
        for (y in listOf(56f, 76f, 96f)) {
            box(90f, y, 102f, y + 12f, 4f, SKY)
            box(108f, y + 3f, if (y == 76f) 138f else 148f, y + 9f, 3f, 0xffd5dde8.toInt())
        }
        box(92f, 124f, 148f, 144f, 10f, BLUE)
        // The tip of the beak is at (11, 19) of the 56 unit drawing.
        val unit = 1.8f
        val left = 112f - 11 * unit
        val top = 134f - 19 * unit
        pointer.setBounds(left.toInt(), top.toInt(), (left + 56 * unit).toInt(), (top + 56 * unit).toInt())
        pointer.draw(this)
    }

    companion object {
        const val NAVY = 0xff17294f.toInt()
        const val BLUE = 0xff3f6fc4.toInt()
        const val RUST = 0xffe2603a.toInt()
        const val SKY = 0xffbfe0f7.toInt()
        const val SKY_TOP = 0xffcbe7fa.toInt()
    }
}
