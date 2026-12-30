package inc.`fun`.joyride.skydive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import java.io.ByteArrayOutputStream

/** Decide when the next picture is due. Times are uptime milliseconds. */
internal class PictureSchedule {
    companion object {
        /** The Live API accepts at most one picture per second. */
        const val INTERVAL_MS = 1000L
        /** Give a new window time to draw before a picture speaks for it. */
        const val WINDOW_SETTLE_MS = 300L
        /** Refresh a still screen now and then so the connection and context stay current. */
        const val STILL_MS = 20_000L
        /** A window of this app is gone from the frames after this long. */
        const val PASSED_MS = 300L
    }
    private var lastSent = -INTERVAL_MS
    private var dirty = false
    private var requested = -1L
    private var window = -1L
    private var windowAt = 0L
    private var sentWindow = -2L

    fun changed() { dirty = true }
    /** A change can only matter once another picture may be sent. */
    fun ready(now: Long) = !dirty && now - lastSent >= INTERVAL_MS
    fun request(at: Long) { requested = maxOf(requested, at) }

    /** `generation` is negative while the current screen must not be shared. */
    fun due(now: Long, generation: Long): Boolean {
        if (generation != window) {
            window = generation
            windowAt = now
        }
        if (generation < 0 || now - lastSent < INTERVAL_MS || now - windowAt < WINDOW_SETTLE_MS) return false
        if (requested >= 0) return now >= requested
        return dirty || generation != sentWindow || now - lastSent >= STILL_MS
    }

    fun sent(now: Long) {
        lastSent = now
        dirty = false
        requested = -1
        sentWindow = window
    }

    private var pausedAt = false
    private var openAt = 0L
    /** What stood on the screen during a pause, such as the box that the user writes in, is in no picture. Only a frame
     * from some time after it may be sent. */
    fun pause(paused: Boolean, now: Long) {
        if (pausedAt && !paused) openAt = now + PASSED_MS
        pausedAt = paused
    }
    fun usable(frameAt: Long) = frameAt >= openAt

    /** The picture was refused after encoding. Keep the rate limit but owe another one. */
    fun refused() { sentWindow = -2 }
}

/** The screen as JPEG pictures, at most one per second. Only the newest frame is kept, in memory. */
internal class GeminiScreen(private val context: Context, permission: Intent, private var size: Pair<Int, Int>,
    private val generation: () -> Long, private val own: () -> List<Part>, private val editing: () -> Boolean,
    private val guard: PrivacyGuard, private val found: (PrivacyGuard.Found?) -> Unit,
    private val picture: (ByteArray, Long, Long, Int, Int) -> Unit,
    private val stopped: () -> Unit, private val resized: () -> Unit, private val failed: () -> Unit) : AutoCloseable {
    companion object {
        /** Keep the short edge at 640 pixels and both edges even. */
        fun captureSize(width: Int, height: Int): Pair<Int, Int> {
            val longEdge = (320L * maxOf(width, height) / minOf(width, height) * 2).toInt()
            return if (width > height) longEdge to 640 else 640 to longEdge
        }
        private const val POLL_MS = 100L
        private const val QUALITY = 80
        private const val LOOK_MS = 500L
        /** The picture runs a little behind the words of the page. */
        private const val OPEN_MS = 500L
        /** What `generation` says during a pause or while the menu is open. */
        const val PAUSED = -2L
    }

    private val thread = HandlerThread("Gemini-screen").apply { start() }
    private val handler = Handler(thread.looper)
    private val schedule = PictureSchedule()
    private val projection = context.getSystemService(MediaProjectionManager::class.java)!!
        .getMediaProjection(Activity.RESULT_OK, permission)!!
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var held: Image? = null
    private val change = ScreenChange()
    private val caret = CaretWait()
    /** A text cursor is about 2 dp wide. A typed letter also moves the cursor, which is wider than this. */
    private val caretSize = context.resources.displayMetrics.run {
        val pixelsPerDp = 640 * density / minOf(widthPixels, heightPixels)
        (4 * pixelsPerDp).toInt() + 1 to (48 * pixelsPerDp).toInt()
    }
    /** A frame arrived that was not compared yet. */
    private var fresh = false
    private var lastStamp = 0L
    private var heldAt = 0L
    /** Something private is on the screen, so no picture leaves until it is gone. */
    private var shut = false
    private var lookedAt = 0L
    private var cleans = 0
    private var lookedEpoch = -1L
    /** When the page was found clean before a picture of it, or -1. */
    private var cleanAt = -1L
    private var openAt = 0L
    @Volatile private var closed = false
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { if (!closed) stopped() }
        override fun onCapturedContentResize(width: Int, height: Int) { if (!closed) resized() }
    }

    fun start() = onThread {
        projection.registerCallback(callback, handler)
        val surface = open()
        display = projection.createVirtualDisplay("Gemini-screen", size.first, size.second,
            context.resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, handler)
        poll()
    }

    private fun onThread(work: () -> Unit) {
        handler.post {
            if (closed) return@post
            try { work() }
            catch (e: Exception) {
                android.util.Log.w("Joyride", "Screen capture failed: " + e.javaClass.simpleName)
                failed()
            }
        }
    }

    private fun open() = ImageReader.newInstance(size.first, size.second, PixelFormat.RGBA_8888, 3).also { next ->
        reader = next
        next.setOnImageAvailableListener({ source ->
            if (closed || source !== reader) return@setOnImageAvailableListener
            // Hold the newest frame without copying it. Most frames are never sent.
            val image = try { source.acquireLatestImage() } catch (_: IllegalStateException) { null }
            if (image != null) {
                held?.close()
                held = image
                heldAt = android.os.SystemClock.uptimeMillis()
                fresh = true
            }
        }, handler)
    }.surface

    // The projection permission is single use. Resize its display instead of opening another one.
    fun resize(next: Pair<Int, Int>) = onThread {
        if (next == size) return@onThread
        size = next
        held?.close()
        held = null
        change.forget()
        val old = reader
        display?.resize(next.first, next.second, context.resources.displayMetrics.densityDpi)
        display?.surface = open()
        old?.close()
    }

    fun request(delayMs: Long) {
        val at = android.os.SystemClock.uptimeMillis() + delayMs
        handler.post { schedule.request(at) }
    }
    fun refused() { handler.post { schedule.refused() } }

    private fun poll() {
        if (closed) return
        val now = android.os.SystemClock.uptimeMillis()
        val epoch = generation()
        val image = held
        schedule.pause(epoch == PAUSED, now)
        // Also while no picture is due, because the microphone must not hear what is private either.
        if ((shut || epoch < 0) && epoch != PAUSED && now - lookedAt >= LOOK_MS) check(now)
        // A new window is looked at when it opens, so that the microphone does not wait for the next picture.
        else if (epoch >= 0 && epoch != lookedEpoch) { lookedEpoch = epoch; check(now) }
        // Every wing beat of the pointer is a new frame. Only what the user's apps show makes a new picture due.
        // While nothing may be sent, what the pictures show, such as this app's own menu, is no change either.
        if (fresh && epoch >= 0 && image != null && schedule.ready(now)) {
            fresh = false
            val kind = change.compare(pixels(image), stride(image), image.width, image.height, own(), caretSize.takeIf { editing() })
            if (caret.seen(kind, now)) schedule.changed()
        }
        if (caret.stayed(now)) schedule.changed()
        val due = schedule.due(now, epoch) && image != null && !shut && schedule.usable(heldAt)
        if (!due) cleanAt = -1
        // The page is read before and after its picture is taken, and both times nothing private may be there.
        // After something private the picture must be newer than the page without it.
        else if (cleanAt < 0) { if (check(now)) cleanAt = now }
        else if (heldAt >= openAt && check(now)) {
            val jpeg = encode(image)
            cleanAt = -1
            schedule.sent(now)
            fresh = false
            caret.sent()
            change.sent(pixels(image), stride(image), image.width, image.height, own())
            // Two pictures can never share an identifier.
            lastStamp = maxOf(System.currentTimeMillis(), lastStamp + 1)
            if (epoch == generation()) picture(jpeg, epoch, lastStamp, size.first, size.second) else schedule.refused()
        }
        again()
    }
    private fun again() { handler.postDelayed({ onThread(::poll) }, POLL_MS) }

    private fun check(now: Long): Boolean {
        lookedAt = now
        // The page may have been closed off by its name before it was ever looked at here.
        val closed = shut || generation() < 0
        val seen = guard.look(careful = closed)
        // A page that can't be read gets no picture, and what was closed off stays closed off.
        if (seen == PrivacyGuard.Unsure) { cleans = 0; return false }
        val private = (seen as? PrivacyGuard.Private)?.found
        // One look could fall between two pages. The second one is half a second later.
        if (private == null && closed && ++cleans < 2) return false
        cleans = 0
        if (private == null && closed) openAt = android.os.SystemClock.uptimeMillis() + OPEN_MS
        shut = private != null
        found(private)
        return !shut
    }

    private fun stride(image: Image) = image.planes[0].run { rowStride / pixelStride }
    private fun pixels(image: Image) = image.planes[0].buffer.apply { rewind() }.asIntBuffer()

    private fun encode(image: Image): ByteArray {
        val plane = image.planes[0]
        val stride = stride(image)
        val padded = Bitmap.createBitmap(stride, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer.apply { rewind() })
        val bitmap = if (stride == image.width) padded else Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        return ByteArrayOutputStream(128 * 1024).also { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
            .toByteArray().also {
                if (bitmap !== padded) bitmap.recycle()
                padded.recycle()
            }
    }

    override fun close() {
        if (closed) return
        closed = true
        handler.post {
            runCatching { display?.release() }
            held?.close()
            reader?.close()
            runCatching { projection.unregisterCallback(callback) }
            runCatching { projection.stop() }
            thread.quitSafely()
        }
    }
}
