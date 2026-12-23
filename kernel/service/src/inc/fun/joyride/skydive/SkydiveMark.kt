package inc.`fun`.joyride.skydive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Where the bird sits while the user should press something: beside the place, never on it. Plain numbers in pixels. */
internal class Perch(val x: Float, val y: Float, val mirrored: Boolean, val lean: Float) {
    companion object {
        /** `d` is the density. The box is what the bird covers, seen from the tip of its beak. */
        fun at(left: Float, top: Float, right: Float, bottom: Float, width: Float, height: Float, d: Float): Perch? {
            val gap = GAP * d
            val cx = (left + right) / 2
            val cy = (top + bottom) / 2
            // Near a corner it moves in, so that all of it stays on the screen.
            val under = cx.coerceIn(minOf(32 * d, width / 2), maxOf(width - 32 * d, width / 2))
            val spots = listOf(
                // Its beak looks to the left, so beside the place needs no turning.
                Perch(right + gap, cy, false, 0f), Perch(left - gap, cy, true, 0f),
                // Under and over it the bird turns until its beak looks at the place.
                Perch(under, bottom + gap, false, UP), Perch(under, top - gap, false, DOWN), Perch(under, bottom + gap, true, -UP), Perch(under, top - gap, true, -DOWN))
            return spots.firstOrNull { p ->
                val b = body(p.x, p.y, p.mirrored, p.lean, d)
                b[0] >= 0 && b[1] >= 0 && b[2] <= width && b[3] <= height && (b[2] <= left || b[0] >= right || b[3] <= top || b[1] >= bottom)
            }
        }
        /** left, top, right, bottom of the whole drawn bird around its middle. */
        fun body(x: Float, y: Float, mirrored: Boolean, lean: Float, d: Float): FloatArray {
            val side = if (mirrored) -1 else 1
            val a = lean * PI / 180
            val mx = x + ((BODY_X * side * cos(a) - BODY_Y * sin(a)) * d).toFloat()
            val my = y + ((BODY_X * side * sin(a) + BODY_Y * cos(a)) * d).toFloat()
            // Along its own length it is a little longer than high. Turned upright that swaps.
            val upright = kotlin.math.abs(sin(a)) > .7
            val w = (if (upright) HALF_HIGH else HALF_LONG) * d
            val h = (if (upright) HALF_LONG else HALF_HIGH) * d
            return floatArrayOf(mx - w, my - h, mx + w, my + h)
        }
        const val GAP = 8
        const val UP = 70f
        const val DOWN = -95f
        const val BODY_X = 24
        const val BODY_Y = 9
        const val HALF_LONG = 24
        const val HALF_HIGH = 22
    }
}

/** The ring around the place to press, or an arrow for the way to move the finger. It lets every touch through. */
internal class SkydiveMark(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private var mark: SkydiveLesson.Mark? = null
    private var wave = 0f
    private val waves = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900
        addUpdateListener { wave = it.animatedValue as Float; invalidate() }
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }

    fun show(next: SkydiveLesson.Mark?) {
        val fresh = next != null && (mark == null || mark?.say != next.say)
        mark = next
        if (next == null) waves.cancel() else if (fresh) call()
        invalidate()
    }
    fun shows(say: String) = mark?.say == say
    /** A few waves that catch the eye, then it stands still. */
    fun call() {
        if (mark == null || !ValueAnimator.areAnimatorsEnabled()) return
        waves.cancel()
        waves.repeatCount = 4
        waves.start()
    }
    override fun onDetachedFromWindow() { waves.cancel(); super.onDetachedFromWindow() }

    /** Everything that is drawn, waves included. */
    fun part(): RectF? = mark?.let { RectF(it.place).apply { inset(-26 * d, -26 * d) } }

    override fun onDraw(canvas: Canvas) {
        val now = mark ?: return
        val tint = if (now.careful) CAREFUL else NORMAL
        val moving = waves.isRunning
        if (now.swipe != null) return arrow(canvas, now, tint, if (moving) wave else 0f)
        val edge = 3 * d
        fun box(out: Float) = RectF(maxOf(edge, now.place.left - out), maxOf(edge, now.place.top - out),
            minOf(width - edge, now.place.right + out), minOf(height - edge, now.place.bottom + out))
        val round = 14 * d
        if (moving) {
            line.color = tint
            line.alpha = ((1 - wave) * 200).toInt()
            line.strokeWidth = 4 * d
            box((4 + 18 * wave) * d).let { canvas.drawRoundRect(it, round, round, line) }
        }
        val still = box(3 * d)
        line.color = Color.WHITE
        line.strokeWidth = 8 * d
        canvas.drawRoundRect(still, round, round, line)
        line.color = tint
        line.strokeWidth = 5 * d
        canvas.drawRoundRect(still, round, round, line)
    }

    private fun arrow(canvas: Canvas, now: SkydiveLesson.Mark, tint: Int, t: Float) {
        val p = now.place
        val cx = p.exactCenterX()
        val cy = p.exactCenterY()
        val (from, to) = when (now.swipe) {
            "up" -> PointF(cx, p.bottom.toFloat()) to PointF(cx, p.top.toFloat())
            "down" -> PointF(cx, p.top.toFloat()) to PointF(cx, p.bottom.toFloat())
            "left" -> PointF(p.right.toFloat(), cy) to PointF(p.left.toFloat(), cy)
            else -> PointF(p.left.toFloat(), cy) to PointF(p.right.toFloat(), cy)
        }
        val head = 26 * d
        val angle = kotlin.math.atan2(to.y - from.y, to.x - from.x)
        val path = Path().apply {
            moveTo(from.x, from.y)
            lineTo(to.x, to.y)
            for (turn in listOf(2.5f, -2.5f)) {
                moveTo(to.x, to.y)
                lineTo(to.x + head * cos(angle + turn), to.y + head * sin(angle + turn))
            }
        }
        line.color = Color.WHITE
        line.strokeWidth = 14 * d
        canvas.drawPath(path, line)
        line.color = tint
        line.strokeWidth = 9 * d
        canvas.drawPath(path, line)
        // A fingertip that runs along the arrow.
        val x = from.x + (to.x - from.x) * t
        val y = from.y + (to.y - from.y) * t
        line.style = Paint.Style.FILL
        line.color = Color.WHITE
        canvas.drawCircle(x, y, 17 * d, line)
        line.color = tint
        canvas.drawCircle(x, y, 13 * d, line)
        line.style = Paint.Style.STROKE
    }

    private companion object {
        const val NORMAL = 0xff1668e3.toInt()
        const val CAREFUL = 0xffe0560f.toInt()
    }
}
