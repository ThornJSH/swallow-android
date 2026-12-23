package inc.`fun`.joyride.skydive

import java.nio.IntBuffer

/** A part of the screen, as fractions of its width and height. */
internal class Part(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Where this app's own moving things are and were a moment ago. A picture can be a few frames older than
 * the position reported here, so the last places count too. */
internal class OwnParts(private val clock: () -> Long) {
    private var places = listOf<Pair<Long, List<Part>>>()

    @Synchronized fun put(parts: List<Part>) {
        val now = clock()
        // The newest place from before the window was still showing when the window began.
        val from = places.indexOfLast { now - it.first > KEEP_MS }.coerceAtLeast(0)
        places = places.drop(from) + (now to parts)
    }

    @Synchronized fun recent(): List<Part> {
        val now = clock()
        return places.drop(places.indexOfLast { now - it.first > KEEP_MS }.coerceAtLeast(0)).flatMap { it.second }.distinct()
    }

    private companion object { const val KEEP_MS = 600L }
}

/** Tells whether anything but this app's own pointer and bubbles differs from the last picture that was sent. */
internal class ScreenChange {
    private var base = IntArray(0)
    private var width = 0
    private var own = listOf<Part>()

    /** Remember a sent picture. `stride` is the length of one row in the buffer. */
    fun sent(pixels: IntBuffer, stride: Int, width: Int, height: Int, own: List<Part>) {
        if (base.size != width * height) base = IntArray(width * height)
        this.width = width
        this.own = own
        for (y in 0 until height) {
            pixels.position(y * stride)
            pixels.get(base, y * width, width)
        }
    }

    fun forget() { base = IntArray(0) }

    /** CARET is a difference no bigger than the blinking cursor of a text field. */
    enum class Kind { SAME, CARET, CHANGED }

    /** `caret` is the largest width and height in pixels that still counts as a cursor, or null when no text field has the focus. */
    fun compare(pixels: IntBuffer, stride: Int, width: Int, height: Int, own: List<Part>, caret: Pair<Int, Int>? = null): Kind {
        if (base.size != width * height || width != this.width) return Kind.CHANGED
        // Whole pixels around each part, with one more for the soft edge that scaling leaves.
        val skip = (own + this.own).map { intArrayOf((it.left * width).toInt() - 1, (it.top * height).toInt() - 1,
            (it.right * width).toInt() + 2, (it.bottom * height).toInt() + 2) }
        val row = IntArray(width)
        var left = width
        var right = -1
        var top = -1
        for (y in 0 until height) {
            pixels.position(y * stride)
            pixels.get(row, 0, width)
            val at = y * width
            var x = 0
            while (x < width) {
                if (row[x] == base[at + x]) { x++; continue }
                val past = skip.firstOrNull { x >= it[0] && x < it[2] && y >= it[1] && y < it[3] }?.get(2)
                if (past != null) { x = past; continue }
                if (top < 0) top = y
                left = minOf(left, x)
                right = maxOf(right, x)
                if (caret == null || right - left >= caret.first || y - top >= caret.second) return Kind.CHANGED
                x++
            }
        }
        return if (right < 0) Kind.SAME else Kind.CARET
    }
}

/** A cursor that blinks is back to the pictured state within half a second. A thin change that stays is a real one. */
internal class CaretWait {
    private var since = -1L

    /** The newest frame was compared. True when it needs a new picture at once. */
    fun seen(kind: ScreenChange.Kind, now: Long): Boolean {
        since = if (kind != ScreenChange.Kind.CARET) -1 else if (since >= 0) since else now
        return kind == ScreenChange.Kind.CHANGED
    }
    /** True once a thin change stayed. No new frame arrives while nothing moves, so this is asked again and again. */
    fun stayed(now: Long) = since >= 0 && now - since >= STAY_MS
    fun sent() { since = -1 }

    companion object {
        /** Android and web pages turn the cursor on and off every 500 ms. */
        const val STAY_MS = 900L
    }
}
