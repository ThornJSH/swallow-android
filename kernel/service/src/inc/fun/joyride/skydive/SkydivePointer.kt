package inc.`fun`.joyride.skydive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import inc.`fun`.joyride.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The tip of the swallow's beak and the injected touch share the same screen coordinate.
 * Only the picture moves. Gesture delivery never waits for an animation. */
internal class SkydivePointer(context: Context) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val glide = PathInterpolator(.2f, 0f, .15f, 1f)
    // A visual position only. Input authorization and gesture coordinates belong to the current window.
    private var destination: PointF? = null
    private var available = false
    private var greeting: SkydiveAnnouncement? = null
    private var greetingPending = false
    private var connecting = false
    // The tip of the beak is at (TIP_X, TIP_Y) inside its 56 dp box, as drawn by design/make.py.
    private val cursor = ImageView(context).apply {
        setImageResource(R.drawable.swallow_idle)
        setLayerType(LAYER_TYPE_SOFTWARE, Paint().apply {
            setShadowLayer(2.5f*d, 0f, 1f*d, 0xbd10142c.toInt())
        })
    }
    // Animate only rotation, around the tip. Gliding and pressing own translation and scale.
    private val idle = CursorIdle()
    private val rocking: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = CursorIdle.PERIOD_MS
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { turn() }
    }
    /** One picture per state, so that new art only replaces drawables. */
    enum class Mood(val picture: Int) {
        IDLE(R.drawable.swallow_idle), LISTENING(R.drawable.swallow_listening), THINKING(R.drawable.swallow_thinking),
        DONE(R.drawable.swallow_done), ASKING(R.drawable.swallow_asking)
    }
    internal var mood = Mood.IDLE
        private set
    private var pressing = false
    /** The session is paused. The bird sleeps, whatever it did before. */
    var resting = false
        set(value) {
            field = value
            draw()
        }
    /** It listens now, and nobody has to call it. Then the bird at rest looks like one that listens. */
    var attentive = false
        set(value) {
            if (field == value) return
            field = value
            draw()
            if (value) dip(1)
        }
    /** Learning mode. The bird wears a cap. */
    var teaching = false
        set(value) {
            field = value
            cursor.foreground = if (value) context.getDrawable(R.drawable.swallow_cap) else null
        }
    /** While the user should press something, the bird sits beside that place and is not in the way of the finger. */
    private var perch: Perch? = null
    fun sit(next: Perch?) {
        val before = perch
        perch = next
        if (next != null) { if (available) { dismissGreeting(); move(next.x, next.y, false, 260) } }
        else if (before != null) destination?.let { move(it.x, it.y, false, 0, turned = true) }
    }
    /** The bird stands somewhere else now, or is gone. */
    var settled: () -> Unit = {}
    private var shown = 0
    private val settle = Runnable { feel(Mood.IDLE) }
    private val lift = Runnable { pressing = false; draw() }
    private fun draw() {
        val picture = when {
            resting -> R.drawable.swallow_paused
            pressing -> R.drawable.swallow_pressing
            // Near the right edge the bird is mirrored. Its question mark still has to read.
            mood == Mood.ASKING && cursor.scaleX < 0 -> R.drawable.swallow_asking_flipped
            mood == Mood.IDLE && attentive -> Mood.LISTENING.picture
            else -> mood.picture
        }
        if (shown != picture) cursor.setImageResource(picture)
        shown = picture
    }
    private fun feel(next: Mood) {
        removeCallbacks(settle)
        mood = next
        draw()
        if (next == Mood.DONE) postDelayed(settle, DONE_MS)
    }
    // One dip of the wings when a request was heard, two quick ones when it is done.
    private var nod = 0f
    // Near the bottom edge the bird looks down at the point instead of hanging below the screen.
    private var lean = 0f
    private var nods = 1
    private val nodding = ValueAnimator.ofFloat(0f, 1f).apply {
        addUpdateListener {
            val t = it.animatedFraction
            nod = (NOD_DEGREES * (1 - t) * sin(2 * PI * nods * t)).toFloat()
            turn()
        }
    }
    private fun turn() {
        cursor.rotation = lean + nod + if (rocking.isStarted) idle.angle(rocking.currentPlayTime) else 0f
    }

    fun cue(kind: String) {
        val next = Mood.entries.firstOrNull { it.name.equals(kind, true) } ?: return
        val same = next == mood
        feel(next)
        if (same || next != Mood.LISTENING && next != Mood.DONE) return
        dip(if (next == Mood.DONE) 2 else 1)
    }
    private fun dip(times: Int) {
        if (cursor.alpha == 0f || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return
        nodding.cancel()
        nods = times
        nodding.duration = if (times == 2) 760L else 460L
        nodding.start()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        clipChildren = false // Let the greeting's shadow extend beyond the text view.
        // Touch coordinates and the parked cursor are measured from the left edge.
        layoutDirection = LAYOUT_DIRECTION_LTR
        addView(cursor, (56*d).toInt(), (56*d).toInt())
        cursor.pivotX = TIP_X * d
        cursor.pivotY = TIP_Y * d
        targetChanged(false)
    }

    /** Where the bird and its bubble are drawn now, soft shadows included. */
    fun parts(): MutableList<RectF> {
        val parts = mutableListOf<RectF>()
        if (cursor.alpha > 0f) parts.add(RectF(0f, 0f, cursor.width.toFloat(), cursor.height.toFloat()).also {
            cursor.matrix.mapRect(it)
            it.offset(cursor.left.toFloat(), cursor.top.toFloat())
        })
        greeting?.takeIf { it.visibility == VISIBLE }?.let {
            parts.add(RectF(it.x - 12*d, it.y - 12*d, it.x + it.width + 12*d, it.y + it.height + 16*d))
        }
        return parts
    }

    private fun prepareBubble() {
        if (greeting != null) return
        greeting = SkydiveAnnouncement(context, GREETING_MS, besideCursor = true).apply {
            // Keep the moving tip in front. A separate alpha layer would clip the soft shadow.
            translationZ = -1f
            forceHasOverlappingRendering(false)
        }
        addView(greeting, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            rightMargin = (12*d).roundToInt()
        })
    }

    fun connecting() {
        prepareBubble()
        connecting = true
        greetingPending = true
        showIfReady()
    }

    fun greet() {
        if (greeting != null && !connecting) return
        prepareBubble()
        connecting = false
        greetingPending = true
        if (!available) targetChanged(false) else showIfReady()
    }

    fun finishConnecting() {
        connecting = false
        dismissGreeting()
        if (!available) targetChanged(false)
    }

    fun dismissGreeting() {
        greetingPending = false
        greeting?.fadeOut()
    }

    fun targetChanged(available: Boolean) {
        this.available = available
        if (available || connecting) {
            showIfReady()
        } else {
            greeting?.dismiss()
            cursor.animate().cancel()
            cursor.alpha = 0f
            stopIdle()
        }
        settled()
    }

    /** The part of the bird that can be pressed, and where its beak points. The point itself stays outside,
     * because the next touch of this app lands there. */
    fun body(): Pair<RectF, PointF>? {
        val tip = destination ?: return null
        if (!available || cursor.alpha == 0f || width == 0) return null
        val side = if (perch?.mirrored ?: (tip.x + RIGHT*d > width)) -1 else 1
        val angle = lean * PI / 180
        val x = tip.x + ((BODY_X*side * cos(angle) - BODY_Y * sin(angle)) * d).toFloat()
        val y = tip.y + ((BODY_X*side * sin(angle) + BODY_Y * cos(angle)) * d).toFloat()
        val box = RectF(x - HALF_WIDTH*d, y - HALF_HEIGHT*d, x + HALF_WIDTH*d, y + HALF_HEIGHT*d)
        if (side > 0) box.left = maxOf(box.left, tip.x + FREE*d) else box.right = minOf(box.right, tip.x - FREE*d)
        box.set(maxOf(0f, box.left), maxOf(0f, box.top), minOf(width.toFloat(), box.right), minOf(height.toFloat(), box.bottom))
        return if (box.isEmpty) null else box to PointF(tip.x, tip.y)
    }

    /** The user drags the bird aside. It points at nothing meanwhile. */
    fun carry(x: Float, y: Float) { perch = null; point(x.coerceIn(0f, width - 1f), y.coerceIn(0f, height - 1f), travelMs = 0) }

    private fun stopIdle() {
        rocking.cancel()
        nodding.cancel()
        nod = 0f
        idle.reset()
        turn()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(settle)
        removeCallbacks(lift)
        stopIdle()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 && oldh > 0) {
            cursor.animate().cancel()
            cursor.alpha = 0f
            destination = null
            if (connecting) greetingPending = true else dismissGreeting()
        }
        showIfReady()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val bubble = greeting ?: return
        if (bubble.visibility == VISIBLE) {
            // Align the middle of the bubble with the swallow's body, including wrapped text.
            val top = (cursor.y + BODY*d - bubble.height / 2f).roundToInt()
            bubble.offsetTopAndBottom(top - bubble.top)
        }
    }

    private fun showIfReady() {
        if ((!available && !connecting) || width == 0 || height == 0) return
        // Show connection status before Home is ready without enabling input.
        if (cursor.alpha == 0f) {
            val last = destination
            // Park just left of center, one-third down the screen.
            val startX = width * .38f - cursor.measuredWidth / 2f + cursor.pivotX
            val startY = height / 3f - BODY*d + cursor.pivotY
            move(last?.x ?: startX, last?.y ?: startY, false, 0)
        }
        val bubble = greeting ?: return
        if (!isAttachedToWindow) return
        if (!rocking.isStarted && ValueAnimator.areAnimatorsEnabled()) rocking.start()
        if (!greetingPending) return
        // onSizeChanged runs after measuring the children. Change the text outside that layout.
        if (isInLayout) {
            post { showIfReady() }
            return
        }
        val params = bubble.layoutParams as LayoutParams
        params.leftMargin = (cursor.x + cursor.width + 8*d).roundToInt()
        val text = if (connecting) R.string.connecting else R.string.voice_greeting
        greetingPending = !bubble.show(context.getString(text), persistent = connecting)
    }

    fun point(x: Float, y: Float, press: Boolean = false, travelMs: Long = 100) {
        if (!available) return
        dismissGreeting()
        perch = null
        move(x, y, press, travelMs)
    }

    private fun move(x: Float, y: Float, press: Boolean, travelMs: Long, turned: Boolean = false) {
        val moved = turned || destination?.equals(x, y) != true
        if (moved) destination = PointF(x, y)
        if (width == 0 || height == 0) return
        if (rocking.isStarted && (moved || press)) {
            idle.move(rocking.currentPlayTime, if (press) maxOf(travelMs, PRESS_MS) else travelMs)
        }
        val left = x - cursor.pivotX
        val top = y - cursor.pivotY
        val sx = if (perch?.mirrored ?: (x + RIGHT*d > width)) -1f else 1f
        val dip = perch?.lean ?: if (y + BELOW*d > height) -LEAN * sx else 0f
        // A move and its click often arrive before the same display frame. Scale independently
        // so the click never cancels the trip to the point or delays the injected gesture.
        if (moved || cursor.alpha == 0f) {
            cursor.animate().cancel()
            cursor.scaleX = sx
            cursor.scaleY = 1f
            lean = dip
            turn()
            draw()
            if (cursor.alpha == 0f) {
                cursor.translationX = left
                cursor.translationY = top
                cursor.alpha = 1f
            } else {
                cursor.animate().translationX(left).translationY(top)
                    .setDuration(travelMs).setInterpolator(glide).start()
            }
            settled()
        }
        if (!press) return
        pressing = true
        draw()
        removeCallbacks(lift)
        postDelayed(lift, travelMs + PRESSED_MS)
        cursor.scaleX = sx * .82f
        cursor.scaleY = .74f
        cursor.animate().scaleX(sx).scaleY(1f).setDuration(PRESS_MS)
            .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
    }

    private companion object {
        const val GREETING_MS = 3_000L
        const val PRESS_MS = 190L
        const val PRESSED_MS = 320L // How long the picture of a press stays. It delays no gesture.
        const val DONE_MS = 1_400L
        const val TIP_X = 11
        const val TIP_Y = 19
        const val BODY = 30
        const val RIGHT = 47
        const val BELOW = 29
        const val LEAN = 40f
        const val NOD_DEGREES = 13.0
        // The middle of the body, seen from the tip of the beak, and the size of the part to press.
        const val BODY_X = 29
        const val BODY_Y = 9
        const val HALF_WIDTH = 23
        const val HALF_HEIGHT = 28
        const val FREE = 5
    }
}
