package inc.`fun`.joyride.skydive

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.R
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class OverlayTest {
    @Test fun connectionBubblePrecedesTheFirstTargetAndChangesInPlace() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val shown = CountDownLatch(1)
            lateinit var pointer: SkydivePointer
            lateinit var bubble: SkydiveAnnouncement
            scenario.onActivity { activity ->
                pointer = SkydivePointer(activity)
                pointer.connecting()
                bubble = pointer.getChildAt(1) as SkydiveAnnouncement
                bubble.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    if (bubble.isShown && bubble.width > bubble.paddingLeft + bubble.paddingRight)
                        shown.countDown()
                }
                activity.addContentView(pointer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            assertTrue(shown.await(3, TimeUnit.SECONDS))
            val frames = mutableListOf<Bitmap>()
            val positions = mutableSetOf<List<Float>>()
            repeat(8) {
                scenario.onActivity {
                    val words = bubble.getChildAt(0) as TextView
                    val joy = pointer.getChildAt(0)
                    assertTrue(bubble.left > joy.x + joy.width && bubble.right <= pointer.width)
                    assertEquals(pointer.height / 3f, bubble.y + bubble.height / 2f, 1f)
                    positions.add(listOf(bubble.x, bubble.y, words.x, words.y, joy.x, joy.y,
                        bubble.width.toFloat(), bubble.height.toFloat(), words.baseline.toFloat()))
                    val frame = Bitmap.createBitmap(words.width, words.height, Bitmap.Config.ARGB_8888)
                    words.draw(Canvas(frame))
                    frames.add(frame)
                }
                Thread.sleep(145)
            }
            assertEquals(1, positions.size)
            if (ValueAnimator.areAnimatorsEnabled()) assertTrue(frames.any { !it.sameAs(frames.first()) })
            scenario.onActivity {
                val words = bubble.getChildAt(0) as TextView
                val prefix = words.layout.getPrimaryHorizontal(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.connecting).length - 3).toInt() - 1
                val fixed = frames.map { Bitmap.createBitmap(it, 0, 0, prefix, it.height) }
                assertTrue(fixed.all { it.sameAs(fixed.first()) })
                assertEquals(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.connecting), words.text.toString())
                pointer.targetChanged(false)
                assertTrue(bubble.isShown)
                pointer.targetChanged(true)
                pointer.greet()
                assertTrue(bubble.isShown)
                assertEquals(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.voice_greeting), words.text.toString())
            }
            // The reading interval starts after the persistent connection message.
            // onActivity waits for a moment without animation, which never comes while the swallow moves.
            val driver = InstrumentationRegistry.getInstrumentation()
            Thread.sleep(1500)
            driver.runOnMainSync { assertTrue(bubble.isShown) }
            var gone = false
            for (i in 0 until 60) {
                Thread.sleep(100)
                driver.runOnMainSync { gone = !bubble.isShown }
                if (gone) break
            }
            assertTrue(gone)
        }
    }

    @Test fun bubblePaddingGrowsWithLargeTextAndKeepsTheOriginalMinimum() {
        val text = Paint().apply { typeface = SkydiveBubble.typeface }
        for ((size, side, height) in listOf(Triple(15, 12, 33), Triple(17, 12, 35), Triple(32, 23, 66))) {
            text.textSize = size.toFloat()
            val bubble = SkydiveBubble(1f, text)
            assertEquals(side, bubble.side)
            assertEquals(height, text.getFontMetricsInt(null) + bubble.top + bubble.bottom)
            bubble.fit(1, height)
            assertEquals(height / 2f, bubble.cornerRadius, .01f)
            bubble.fit(2, height + 36)
            assertTrue(bubble.cornerRadius < (height + 36) / 2f)
        }
    }

    @Test fun bubbleDrawsItsOutlineAndShadowOutsideTheTextBox() {
        val text = Paint().apply {
            typeface = SkydiveBubble.typeface
            textSize = 17f
        }
        val bubble = SkydiveBubble(1f, text)
        val height = text.getFontMetricsInt(null) + bubble.top + bubble.bottom
        assertEquals(35, height)
        assertEquals(12, bubble.side)
        assertEquals(0xf5111111.toInt(), bubble.paint.color)
        bubble.fit(1, height)
        bubble.setBounds(20, 20, 97, 20 + height)
        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        bubble.draw(Canvas(bitmap))
        // The outer edge is lighter than the fill, with a soft shadow offset below it.
        assertTrue(Color.red(bitmap.getPixel(19, 37)) > Color.red(bitmap.getPixel(20, 37)))
        val below = Color.alpha(bitmap.getPixel(58, 60))
        assertTrue(below in 1..64)
        assertTrue(below > Color.alpha(bitmap.getPixel(58, 14)))
        bitmap.recycle()
    }

    @Test fun voiceGreetingWaitsForJoyAndFadesOnTheFirstMove() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val driver = InstrumentationRegistry.getInstrumentation()
            val parked = CountDownLatch(1)
            val hidden = CountDownLatch(1)
            lateinit var pointer: SkydivePointer
            lateinit var greeting: SkydiveAnnouncement
            scenario.onActivity { activity ->
                pointer = SkydivePointer(activity)
                activity.addContentView(pointer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                pointer.greet()
                greeting = pointer.getChildAt(1) as SkydiveAnnouncement
                assertFalse(greeting.isShown)
                greeting.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    if (greeting.isShown && greeting.width > greeting.paddingLeft + greeting.paddingRight)
                        parked.countDown()
                }
                pointer.targetChanged(true)
            }
            assertTrue(parked.await(3, TimeUnit.SECONDS))
            // The swallow keeps animating, so don't wait for ActivityScenario's idle check.
            driver.runOnMainSync {
                val cursor = pointer.getChildAt(0)
                val text = greeting.getChildAt(0) as TextView
                assertEquals(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.voice_greeting), text.text.toString())
                assertEquals(Color.WHITE, text.currentTextColor)
                assertFalse(greeting.isClickable)
                assertEquals(pointer.width * .38f, cursor.x + cursor.width / 2f, 1f)
                assertEquals(pointer.height / 3f, greeting.y + greeting.height / 2f, 1f)
                assertTrue(greeting.left > cursor.x + cursor.width && greeting.right <= pointer.width)
                assertTrue(greeting.top < cursor.y + cursor.height / 2 && greeting.bottom > cursor.y)
                val radius = (greeting.background as SkydiveBubble).cornerRadius
                if (text.lineCount == 1) assertEquals(greeting.height / 2f, radius, .01f)
                else assertTrue(radius < greeting.height / 2f)
                pointer.point(100f, 200f)
                pointer.point(100f, 200f, press = true)
                if (ValueAnimator.areAnimatorsEnabled()) assertTrue(greeting.isShown)
                greeting.postOnAnimation(object : Runnable {
                    override fun run() {
                        if (!greeting.isShown) hidden.countDown()
                        else if (greeting.isAttachedToWindow) greeting.postOnAnimation(this)
                    }
                })
            }
            assertTrue(hidden.await(3, TimeUnit.SECONDS))
            driver.runOnMainSync {
                assertFalse(greeting.isShown)
                pointer.targetChanged(false)
                assertEquals(0f, pointer.getChildAt(0).rotation, 0f)
                pointer.targetChanged(true)
                pointer.greet()
                assertFalse(greeting.isShown)
                assertEquals(2, pointer.childCount)
                pointer.targetChanged(false)
            }
        }
    }

    @Test fun theBeakMarksThePressedPointOnLightAndDark() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val size = View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY)
            for (ground in listOf(Color.WHITE, 0xff111114.toInt())) {
                val picture = Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(picture)
                canvas.drawColor(ground)
                for ((x, y) in listOf(300f to 300f, 890f to 300f, 300f to 890f, 890f to 890f)) {
                    val pointer = SkydivePointer(context)
                    pointer.targetChanged(true)
                    pointer.measure(size, size)
                    pointer.layout(0, 0, 900, 900)
                    pointer.point(x, y, travelMs = 0)
                    pointer.getChildAt(0).apply { animate().cancel(); translationX = x - pivotX; translationY = y - pivotY }
                    pointer.draw(canvas)
                    assertNotEquals("Nothing drawn at $x, $y", ground, picture.getPixel(x.toInt(), y.toInt()))
                }
                context.openFileOutput(if (ground == Color.WHITE) "pointer-light.png" else "pointer-dark.png", 0).use {
                    picture.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                picture.recycle()
            }
        }
    }

    /** The real pointer in every state, at its real size, over a plain list. Kept as a picture to look at. */
    @Test fun everyStateReadsOnLightAndDark() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val d = context.resources.displayMetrics.density
            val w = (330 * d).toInt()
            val h = (296 * d).toInt()
            for (light in listOf(true, false)) {
                val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(picture)
                val ground = if (light) Color.WHITE else 0xff111114.toInt()
                canvas.drawColor(ground)
                val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 16 * d
                    color = if (light) 0xff202124.toInt() else 0xffe8eaed.toInt()
                }
                val states = SkydivePointer.Mood.entries.map { it to false } + (SkydivePointer.Mood.IDLE to true) + (null to false)
                states.forEachIndexed { i, (mood, press) ->
                    val x = (52 + i % 3 * 106) * d
                    val y = (48 + i / 3 * 92) * d
                    canvas.drawText(listOf("카메라", "설정", "지도", "달력", "전화", "사진", "메모")[i], x - 34 * d, y + 5 * d, pen)
                    val before = picture.copy(Bitmap.Config.ARGB_8888, false)
                    val pointer = SkydivePointer(context)
                    pointer.targetChanged(true)
                    if (mood == null) pointer.resting = true else pointer.cue(mood.name)
                    pointer.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    pointer.layout(0, 0, w, h)
                    pointer.point(x, y, press, travelMs = 0)
                    pointer.getChildAt(0).apply {
                        animate().cancel()
                        translationX = x - pivotX
                        translationY = y - pivotY
                        scaleX = if (scaleX < 0) -1f else 1f
                        scaleY = 1f
                    }
                    pointer.draw(canvas)
                    assertFalse(picture.sameAs(before))
                }
                context.openFileOutput(if (light) "states-light.png" else "states-dark.png", 0).use {
                    picture.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
    }

    @Test fun everyMoodHasAPictureAndDoneReturnsToIdle() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var pointer: SkydivePointer
            scenario.onActivity { activity ->
                pointer = SkydivePointer(activity)
                activity.addContentView(pointer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                pointer.targetChanged(true)
                for (mood in SkydivePointer.Mood.entries) {
                    pointer.cue(mood.name.lowercase())
                    assertEquals(mood, pointer.mood)
                    assertNotNull(activity.getDrawable(mood.picture))
                }
                pointer.cue("unknown")
                pointer.cue("done")
            }
            Thread.sleep(2500)
            scenario.onActivity { assertEquals(SkydivePointer.Mood.IDLE, pointer.mood) }
        }
    }

    @Test fun aTouchKnowsWhereTheWindowOverTheBirdWasAMomentAgo() {
        val way = WayClear(3000)
        val first = RectF(100f, 100f, 200f, 200f)
        way.moved(first, 1000)
        assertTrue(way.covers(150f, 150f))
        assertFalse(way.covers(200f, 150f))
        assertEquals(listOf(first), way.suspects(150f, 150f, 1000))
        val second = RectF(150f, 100f, 250f, 200f)
        way.moved(second, 2000)
        assertFalse(way.covers(120f, 150f))
        assertEquals(listOf(first), way.suspects(120f, 150f, 2000))
        assertEquals(listOf(first, second), way.suspects(160f, 150f, 4999))
        assertEquals(listOf(second), way.suspects(160f, 150f, 5000))
        assertTrue(way.suspects(300f, 150f, 5000).isEmpty())
        way.gone(listOf(first))
        way.moved(null, 6000)
        assertFalse(way.covers(160f, 150f))
        assertEquals(listOf(second), way.suspects(160f, 150f, 6000))
        assertTrue(way.suspects(160f, 150f, 9000).isEmpty())
        way.moved(first, 9000)
        way.moved(second, 9100)
        way.gone(listOf(first))
        assertTrue(way.suspects(120f, 150f, 9100).isEmpty())
    }

    /** The next touch of this app lands on the tip of the beak, so that point may never be part of the button. */
    @Test fun thePartToPressIsOnTheBirdAndNeverOnItsPoint() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val d = context.resources.displayMetrics.density
            val size = View.MeasureSpec.makeMeasureSpec((400 * d).toInt(), View.MeasureSpec.EXACTLY)
            for (x in 0..400 step 8) for (y in 0..400 step 8) {
                val pointer = SkydivePointer(context)
                pointer.targetChanged(true)
                pointer.measure(size, size)
                pointer.layout(0, 0, (400 * d).toInt(), (400 * d).toInt())
                pointer.point(x * d, y * d, travelMs = 0)
                val (box, tip) = pointer.body()!!
                assertEquals(x * d, tip.x, .01f)
                assertFalse("$x, $y in $box", box.contains(tip.x, tip.y))
                assertTrue("$x, $y: $box", box.width() >= 36 * d && box.height() >= 30 * d)
                assertTrue(box.left >= 0 && box.top >= 0 && box.right <= pointer.width && box.bottom <= pointer.height)
                pointer.targetChanged(false)
                assertNull(pointer.body())
            }
        }
    }

    @Test fun cursorPivotsOnTheTouchAndFlipsAtScreenEdges() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val size = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
                for (x in listOf(10f, 790f)) for (y in listOf(10f, 790f)) {
                    val pointer = SkydivePointer(activity)
                    val cursor = pointer.getChildAt(0)
                    // A first move can arrive before WindowManager has laid out the overlay.
                    pointer.targetChanged(true)
                    pointer.point(x, y)
                    pointer.measure(size, size)
                    pointer.layout(0, 0, 800, 800)
                    assertEquals(x, cursor.x + cursor.pivotX, .001f)
                    assertEquals(y, cursor.y + cursor.pivotY, .001f)
                    assertEquals(x > 400, cursor.scaleX < 0)
                    assertEquals(y > 400, abs(cursor.rotation) > 30)
                    assertTrue(cursor.scaleY > 0)
                    assertEquals(1f, cursor.alpha, 0f)
                    pointer.targetChanged(false)
                    assertEquals(0f, cursor.alpha, 0f)
                }
            }
        }
    }

    @Test fun cursorGlidesThroughAnImmediateTapAndOnlyShowsOnEligibleWindows() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val laidOut = CountDownLatch(1)
            val arrived = CountDownLatch(1)
            lateinit var pointer: SkydivePointer
            scenario.onActivity { activity ->
                pointer = SkydivePointer(activity)
                assertEquals(0f, pointer.getChildAt(0).alpha, 0f)
                pointer.targetChanged(true)
                pointer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> laidOut.countDown() }
                activity.addContentView(pointer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            assertTrue(laidOut.await(3, TimeUnit.SECONDS))
            val x = 80f
            val y = 210f
            scenario.onActivity {
                val cursor = pointer.getChildAt(0)
                assertEquals(1f, cursor.alpha, 0f)
                pointer.point(x, y)
                pointer.point(x, y, press = true)
                if (ValueAnimator.areAnimatorsEnabled()) assertTrue(cursor.x + cursor.pivotX > x)
                cursor.postOnAnimation(object : Runnable {
                    override fun run() {
                        if (abs(cursor.x + cursor.pivotX - x) < .001f &&
                            abs(cursor.y + cursor.pivotY - y) < .001f) arrived.countDown()
                        else if (cursor.isAttachedToWindow) cursor.postOnAnimation(this)
                    }
                })
            }
            assertTrue(arrived.await(3, TimeUnit.SECONDS))
            scenario.onActivity {
                val cursor = pointer.getChildAt(0)
                pointer.targetChanged(true)
                assertEquals(1f, cursor.alpha, 0f)
                pointer.targetChanged(false)
                pointer.point(25f, 30f)
                assertEquals(0f, cursor.alpha, 0f)
                pointer.targetChanged(true)
                assertEquals(1f, cursor.alpha, 0f)
                assertEquals(x, cursor.x + cursor.pivotX, .001f)
                assertEquals(y, cursor.y + cursor.pivotY, .001f)
            }
        }
    }

    @Test fun penAndCaptionShareDesktopColorsAndPreserveHex() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val ink = SkydiveInk(activity)
                ink.layout(0, 0, 540, 960)
                val bitmap = Bitmap.createBitmap(540, 960, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val pixels = IntArray(bitmap.width * bitmap.height)
                for ((name, hex) in listOf("OrAnGe" to "#FF8D28", "PINK" to "#FF2D55",
                        "primaryFill" to "#E6E6E6", "#FFA500" to "#FFA500")) {
                    val expected = Color.parseColor(hex)
                    val mark = JSONObject("""{"xy":[200,480],"size":32}""").put("color", name)
                    assertTrue(ink.add(mark, bitmap.width, bitmap.height))
                    ink.draw(canvas)
                    assertEquals(name, expected, bitmap.getPixel(200, 480))
                    ink.clear()
                    bitmap.eraseColor(Color.TRANSPARENT)

                    assertTrue(ink.add(mark.put("text", "Hello"), bitmap.width, bitmap.height))
                    ink.draw(canvas)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    assertTrue("Caption color $name", expected in pixels)
                    ink.clear()
                    bitmap.eraseColor(Color.TRANSPARENT)
                }
                bitmap.recycle()
            }
        }
    }

    @Test fun inkUsesTheEntireCapturedFrameIncludingSystemBars() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bounds = activity.windowManager.maximumWindowMetrics.bounds
                val w = bounds.width()
                val h = bounds.height()
                val pictureHeight = (540.0 * h / w / 2).toInt() * 2
                val ink = SkydiveInk(activity)
                ink.layout(0, 0, w, h)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val points = listOf(25 to pictureHeight/4, 270 to pictureHeight/2, 514 to pictureHeight-16)
                for ((x, y) in points) {
                    assertTrue(ink.add(JSONObject("""{"xy":[$x,$y],"size":4,"color":"blue"}"""), 540, pictureHeight))
                }
                ink.draw(canvas)
                for ((x, y) in points) {
                    assertEquals(0xff0088ff.toInt(), bitmap.getPixel(x * w / 540, y * h / pictureHeight))
                }
                ink.clear()
                bitmap.recycle()
            }
        }
    }

    @Test fun inkCaptionsPersistAloneAndExpireOlderBubbleWhenSuperseded() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                var now = 1_000L
                val ink = SkydiveInk(activity, supersededMs = 2_500L) { now }
                ink.layout(0, 0, 540, 1200)
                val bitmap = Bitmap.createBitmap(540, 1200, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                fun caption(text: String, y: Int) = JSONObject(
                    """{"xy":[120,$y],"size":24,"color":"white","text":"$text"}"""
                )
                assertTrue(ink.add(caption("First", 250), 540, 1200))
                // A sole caption stays visible until cleared or superseded.
                now = 60_000L
                ink.prune()
                bitmap.eraseColor(Color.TRANSPARENT)
                ink.draw(canvas)
                assertTrue(Color.alpha(bitmap.getPixel(120, 250)) > 0)

                // A second caption starts the first bubble's expiry timer while the second persists.
                assertTrue(ink.add(caption("Second", 600), 540, 1200))
                now = 62_500L
                ink.prune()
                bitmap.eraseColor(Color.TRANSPARENT)
                ink.draw(canvas)
                assertEquals(0, Color.alpha(bitmap.getPixel(120, 250)))
                assertTrue(Color.alpha(bitmap.getPixel(120, 600)) > 0)

                // The remaining second bubble stays visible until explicitly cleared.
                now = 120_000L
                ink.prune()
                bitmap.eraseColor(Color.TRANSPARENT)
                ink.draw(canvas)
                assertTrue(Color.alpha(bitmap.getPixel(120, 600)) > 0)

                ink.clear()
                bitmap.eraseColor(Color.TRANSPARENT)
                ink.draw(canvas)
                assertEquals(0, Color.alpha(bitmap.getPixel(120, 600)))
                bitmap.recycle()
            }
        }
    }

    @Test fun announcementWrapsUpdatesAndClears() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val laidOut = CountDownLatch(1)
            lateinit var banner: SkydiveAnnouncement
            scenario.onActivity { activity ->
                banner = SkydiveAnnouncement(activity, 6500)
                activity.addContentView(banner, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                banner.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> laidOut.countDown() }
                assertFalse(banner.show(" "))
                assertTrue(banner.show("Stopwatch ready"))
                assertTrue(banner.show("Tap Start to begin. ".repeat(25)))
            }
            assertTrue(laidOut.await(3, TimeUnit.SECONDS))
            scenario.onActivity { activity ->
                val words = banner.getChildAt(1) as TextView
                assertTrue(banner.isShown)
                assertTrue(banner.width in 1..activity.window.decorView.width)
                assertTrue(words.lineCount in 2..5)
                assertTrue(words.text.startsWith("Tap Start"))
                assertTrue((banner.background as SkydiveBubble).cornerRadius < banner.height / 2f)
                assertFalse(banner.isFocusable)
                assertFalse(banner.isClickable)
                banner.dismiss()
                assertEquals(View.INVISIBLE, banner.visibility)
                assertEquals("", words.text.toString())
            }
        }
    }
}
