package inc.`fun`.joyride

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.CharacterStyle
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.VideoView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.art.HomeView
import inc.`fun`.joyride.art.GalaxyGuideView
import inc.`fun`.joyride.art.SetupView
import inc.`fun`.joyride.art.RestrictedGuideView
import inc.`fun`.joyride.art.WelcomeView
import inc.`fun`.joyride.art.dp
import inc.`fun`.joyride.skydive.SkydiveWindows
import java.util.Locale
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

class SetupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val setup = context.getSharedPreferences("setup", Context.MODE_PRIVATE)
    private val account = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    // Simulate only the presence of a key. No browser, network, access grant or projection.
    private fun withSetup(welcomed: Boolean, signedIn: Boolean, finished: Boolean = false, body: () -> Unit) {
        assumeFalse(account.contains("key"))
        val saved = setup.all
        try {
            setup.edit().putBoolean("welcomed", welcomed).putBoolean("finished", finished).commit()
            if (signedIn) account.edit().putString("key", "test-only").commit()
            body()
        } finally {
            if (account.getString("key", null) == "test-only") account.edit().remove("key").commit()
            val editor = setup.edit()
            for (key in listOf("welcomed", "finished", "widget_offer")) {
                editor.remove(key)
                (saved[key] as? Boolean)?.let { editor.putBoolean(key, it) }
            }
            editor.commit()
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
        }
    }

    private fun MainActivity.controls() = window.decorView.descendants().filter { it.isShown }
    private fun MainActivity.button(name: String) = controls().filterIsInstance<Button>().single { it.text == name }
    private fun ActivityScenario<MainActivity>.awaitText(text: String) {
        val deadline = SystemClock.uptimeMillis() + 4000
        while (SystemClock.uptimeMillis() < deadline) {
            var found = false
            onActivity { a -> found = a.controls().filterIsInstance<TextView>().any { it.text.toString() == text } }
            if (found) return
            SystemClock.sleep(40)
        }
        fail("Never saw $text")
    }

    @Test fun bottomButtonsAndCaptionBaselinesMatchAcrossPages() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val width = context.dp(412)
            val height = context.dp(860)
            fun ViewGroup.footer(label: String): Rect {
                measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                layout(0, 0, width, height)
                val view = descendants().filterIsInstance<TextView>().single { it.text.toString() == label }
                val lastBaseline = view.baseline + view.layout.getLineBaseline(view.lineCount - 1) -
                    view.layout.getLineBaseline(0)
                return Rect(0, lastBaseline, view.width, view.height).also { offsetDescendantRectToMyCoords(view, it) }
            }
            val welcome = WelcomeView(context) {}
            val signIn = SetupView(context, false, {}, {}, {}).apply { showKey("Gemini", "", "", "Continue", "Create a key", false) }
            val access = SetupView(context, true, {}, {}, {}).apply { show("Apps", "", "Enable", true) }
            val home = HomeView(context, {}, {}, {}, {})
            val next = welcome.footer(context.getString(R.string.next))
            assertEquals(height - context.dp(24), next.bottom)
            assertEquals(next, signIn.footer("Create a key"))
            assertEquals(next, access.footer(context.getString(R.string.skip)))
            assertTrue(home.footer(context.getText(R.string.home_credit).toString()).bottom <= height)
        }
    }

    @Test fun galaxyGuideKeepsSettingsAndRetryActionsDistinct() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (profile in AccessGuide.entries.filter { it != AccessGuide.ANDROID }) {
                val config = Configuration(context.resources.configuration).apply { setLocale(Locale.KOREA) }
                val korean = context.createConfigurationContext(config)
                val taps = mutableListOf<String>()
                val view = SetupView(korean, true, {}, { taps.add("access") }, { taps.add("skip") })
                fun press(label: String) {
                    val button = view.descendants().filterIsInstance<Button>().single { it.text == label }
                    assertEquals(View.VISIBLE, button.visibility)
                    assertTrue(button.performClick())
                }
                fun help(retry: Boolean) = view.showAccessHelp(retry, { taps.add("info") }, { taps.add("guide") }, profile)
                view.show("Apps", "", "Enable", canSkip = true)
                assertTrue(view.descendants().none { it is GalaxyGuideView || it is RestrictedGuideView })
                press(korean.getString(R.string.skip))
                press("Enable")
                help(false)
                val animation = view.descendants().filterIsInstance<GalaxyGuideView>().single()
                help(false)
                assertSame(animation, view.descendants().filterIsInstance<GalaxyGuideView>().single())
                assertTrue(view.descendants().none { it is RestrictedGuideView })
                press(korean.getString(R.string.open_accessibility))
                press(korean.getString(R.string.open_app_info))
                help(true)
                assertTrue(view.descendants().none { it is GalaxyGuideView || it is RestrictedGuideView })
                assertTrue(view.descendants().filterIsInstance<TextView>().any { korean.getString(R.string.galaxy_installed_apps) in it.text })
                press(korean.getString(R.string.open_accessibility))
                press(korean.getString(R.string.still_blocked))
                help(false)
                press(korean.getString(R.string.open_app_info))
                assertEquals(1, view.descendants().count { it is GalaxyGuideView })
                assertEquals(listOf("skip", "access", "access", "info", "access", "guide", "info"), taps)
            }
        }
    }

    @Test fun stockGuideIsDrawnOnlyForRestrictedSettings() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = SetupView(context, true, {}, {}, {})
            assertTrue(view.descendants().none { it is GalaxyGuideView || it is RestrictedGuideView })
            view.showAccessHelp(false, {}, {})
            assertEquals(1, view.descendants().count { it is RestrictedGuideView })
            view.showAccessHelp(true, {}, {})
            assertTrue(view.descendants().none { it is RestrictedGuideView })
        }
    }

    @Test fun homeCreditLinksToTheOriginalProject() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val credit = HomeView(context, {}, {}, {}, {}).descendants().filterIsInstance<TextView>()
                .single { it.text.toString() == context.getText(R.string.home_credit).toString() }
            assertEquals("https://github.com/fundotinc/joyride", credit.urls.single().url)
            assertTrue(credit.movementMethod is LinkMovementMethod)
        }
    }

    @Test fun theFirstPageOpensDirectlyAndRequiresAKey() = withSetup(false, false) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.greeting))
            scenario.recreate()
            scenario.awaitText(context.getString(R.string.greeting))
            val glowing = context.getString(R.string.intro_glow)
            val sentence = context.getString(R.string.intro_plain) + " " + glowing
            scenario.awaitText(sentence)
            scenario.onActivity { a ->
                val text = a.controls().filterIsInstance<TextView>().single { it.text.toString() == sentence }.text as Spanned
                val glow = text.getSpans(0, text.length, CharacterStyle::class.java).single()
                assertEquals(sentence.indexOf(glowing), text.getSpanStart(glow))
                assertEquals(sentence.length, text.getSpanEnd(glow))
                a.button(context.getString(R.string.next)).performClick()
                assertTrue(a.button(context.getString(R.string.key_save)).isShown)
                assertTrue(a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
            scenario.awaitText(context.getString(R.string.sharing_notice))
            scenario.onActivity { a ->
                // An empty field is refused on the phone, without asking the network.
                a.button(context.getString(R.string.key_save)).performClick()
            }
            scenario.awaitText(context.getString(R.string.key_malformed))
            scenario.onActivity { a ->
                a.controls().single { it.contentDescription == context.getString(R.string.back) }.performClick()
                assertTrue(a.button(context.getString(R.string.next)).isShown)
                assertTrue(a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE == 0)
            }
        }
    }

    @Test fun aRefusedKeyReplacesStartOnHomeAcrossRotation() = withSetup(true, true, true) {
        val reason = context.getString(R.string.key_rejected)
        // Session startup has already sent the activity to the background.
        InstrumentationRegistry.getInstrumentation().runOnMainSync { MainActivity.keyRejected(reason) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun checkHome() = scenario.onActivity { activity ->
                val home = activity.window.decorView.descendants().filterIsInstance<HomeView>().single()
                val texts = home.descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
                for (id in listOf(R.string.key_problem_title, R.string.change_key, R.string.privacy_title))
                    assertTrue(context.getString(id) in texts)
                assertTrue(reason in texts)
                assertTrue(activity.controls().none { it is Button && it.text == context.getString(R.string.start) })
            }
            checkHome()
            scenario.recreate()
            checkHome()
            assertEquals("test-only", account.getString("key", null))
        }
    }

    @Test fun keysAreStoredEncryptedAndReadBack() = withSetup(true, false) {
        val settings = GeminiKey(context)
        val key = "test-key-for-this-device-only-0000"
        try {
            settings.save(key)
            assertEquals(key, settings.read())
            assertFalse(account.all.values.any { key in it.toString() })
        } finally { settings.forget() }
        assertFalse(settings.saved)
    }

    @Test fun skipPersistsAndStartCanRecoverAccess() = withSetup(true, true) {
        assumeFalse(SkydiveWindows.instance != null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.access_title))
            scenario.awaitText(context.getString(R.string.enable_controls, context.getString(R.string.controls_name)))
            scenario.onActivity { a ->
                assertTrue(a.controls().none { it is GalaxyGuideView || it is RestrictedGuideView })
                assertTrue(a.button(context.getString(R.string.access_enable)).isEnabled)
                a.button(context.getString(R.string.skip)).performClick()
            }
            scenario.awaitText(context.getString(R.string.start))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                assertTrue(setup.getBoolean("finished", false))
                assertEquals(1, a.controls().filterIsInstance<Button>().count())
                assertTrue(a.controls().none { it is EditText })
                val start = a.button(context.getString(R.string.start))
                assertEquals(context.getString(R.string.start_voice), start.contentDescription)
                assertTrue(start.isLongClickable)
                start.performClick()
                assertTrue(a.button(context.getString(R.string.access_enable)).isEnabled)
                a.button(context.getString(R.string.skip)).performClick()
                assertTrue(a.button(context.getString(R.string.start)).isEnabled)
            }
        }
    }

    @Test fun bothShortcutsOpenTheSameMenuBelowMoreOptions() = withSetup(true, true, true) {
        for (longPress in listOf(false, true)) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { a ->
                    val anchor = a.controls().single { it.contentDescription == context.getString(R.string.more_options) }
                    val version = context.getString(R.string.version, context.packageManager.getPackageInfo(context.packageName, 0).versionName)
                    assertTrue(version, a.window.decorView.descendants().any { it is android.widget.TextView && it.isShown && it.text.toString() == version })
                    if (longPress) assertTrue(a.button(context.getString(R.string.start)).performLongClick())
                    else assertTrue(anchor.performClick())
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { a ->
                    val list = WindowInspector.getGlobalWindowViews().asSequence()
                        .flatMap { it.descendants() }.filterIsInstance<ListView>().single { it.isShown }
                    val labels = (0 until list.count).map { (list.getItemAtPosition(it) as MenuItem).title }
                    assertEquals(listOf(R.string.add_widget, R.string.add_tile, R.string.replay_setup, R.string.change_key,
                        R.string.choose_model, R.string.switch_models, R.string.auto_end, R.string.replies, R.string.one_voice, R.string.pause_while_speaking,
                        R.string.sensitive_title, R.string.usage_title, R.string.log_title, R.string.licenses, R.string.forget_key).map(context::getString), labels)
                    val anchor = a.controls().single { it.contentDescription == context.getString(R.string.more_options) }
                    val buttonPosition = IntArray(2).also(anchor::getLocationOnScreen)
                    val menuPosition = IntArray(2).also(list::getLocationOnScreen)
                    val gap = menuPosition[1] - buttonPosition[1] - anchor.height
                    assertTrue("Gap below the options button was $gap px", gap in 0..a.dp(16))
                    val replay = labels.indexOf(context.getString(R.string.replay_setup))
                    assertTrue(list.performItemClick(list.getChildAt(replay), replay, list.getItemIdAtPosition(replay)))
                    assertFalse("The popup should close immediately", list.isAttachedToWindow)
                }
                scenario.onActivity { a -> assertTrue(a.controls().any { it is WelcomeView }) }
            }
        }
    }

    @Test fun theLicencesOfEverythingIncludedShipWithTheApp() {
        fun read(name: String) = context.assets.open("licenses/$name.txt").bufferedReader().use { it.readText() }
        assertTrue("Copyright (c) 2026 Thomas Dimson and contributors" in read("joyride"))
        assertTrue("https://github.com/fundotinc/joyride" in read("joyride"))
        assertTrue("Fabrice Bellard" in read("engine") && "Evan Teran" in read("engine"))
        assertTrue("END OF TERMS AND CONDITIONS" in read("apache-2.0"))
        assertTrue("OkHttp" in read("libraries") && "Mozilla Public License 2.0" in read("libraries"))
    }

    @Test fun accessibilityStepsAreShownBeforeTheFirstAttempt() = withSetup(true, true) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a -> assertTrue(a.button(context.getString(R.string.access_enable)).performClick()) }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                val shown = WindowInspector.getGlobalWindowViews().asSequence().flatMap { it.descendants() }
                    .filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
                assertTrue(context.getString(R.string.access_steps_title) in shown)
                assertTrue(shown.any { context.getString(R.string.controls_name) in it && "^1" !in it && "4." in it })
            }
        }
    }

    @Test fun widgetOfferAppearsAtMostOnceAndSkipsExistingWidgets() = withSetup(true, true, true) {
        setup.edit().remove("widget_offer").commit()
        val manager = AppWidgetManager.getInstance(context)
        val provider = android.content.ComponentName(context, StartWidget::class.java)
        assertFalse(StartWidget.takeOffer(context, setup))
        StartWidget.sessionCompleted(context)
        assertEquals(manager.isRequestPinAppWidgetSupported && manager.getAppWidgetIds(provider).isEmpty(),
            StartWidget.takeOffer(context, setup))
        StartWidget.sessionCompleted(context)
        assertFalse(StartWidget.takeOffer(context, setup))
    }

    @Test fun quickSettingsTileIsDiscoverableAndSystemProtected() {
        val query = Intent(TileService.ACTION_QS_TILE).setPackage(context.packageName)
        val service = context.packageManager.queryIntentServices(query, PackageManager.GET_META_DATA).single().serviceInfo
        assertTrue(service.metaData.getBoolean(TileService.META_DATA_TOGGLEABLE_TILE))
        assertEquals(StartTile::class.java.name, service.name)
        assertTrue(service.exported)
        assertEquals(android.Manifest.permission.BIND_QUICK_SETTINGS_TILE, service.permission)
        val start = StartWidget.startIntent(context)
        assertTrue(start.isActivity)
        assertTrue(start.isImmutable)
    }

    @Test fun liveWidgetIsInvisibleAndInertUntilJoyReturns() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val idle = StartWidget.views(context, live = false)
            val live = StartWidget.views(context, live = true)
            val widget = idle.apply(context, FrameLayout(context))
            fun checkIdle() {
                assertEquals(View.VISIBLE, widget.visibility)
                assertEquals(context.getString(R.string.widget_name), widget.contentDescription)
                assertTrue(widget.hasOnClickListeners())
            }
            checkIdle()
            live.reapply(context, widget)
            assertEquals(View.INVISIBLE, widget.visibility)
            assertNull(widget.contentDescription)
            assertFalse(widget.hasOnClickListeners())
            assertFalse(widget.performClick())
            idle.reapply(context, widget)
            checkIdle()
        }
    }

    @Test fun widgetRequestsOneCellAndUsesTheSameAccessGate() = withSetup(true, true, true) {
        assumeFalse(SkydiveWindows.instance != null)
        val provider = AppWidgetManager.getInstance(context).installedProviders
            .single { it.provider.packageName == context.packageName }
        assertEquals(context.getString(R.string.app_name), context.applicationInfo.loadLabel(context.packageManager).toString())
        assertEquals(context.getString(R.string.widget_name), provider.loadLabel(context.packageManager))
        assertEquals(context.getString(R.string.widget_description), provider.loadDescription(context).toString())
        assertEquals(1, provider.targetCellWidth)
        assertEquals(1, provider.targetCellHeight)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                val widget = StartWidget.views(a, live = true).apply(a, FrameLayout(a))
                assertFalse(widget.performClick())
                StartWidget.views(a).reapply(a, widget)
                assertTrue(widget.performClick())
            }
            scenario.awaitText(context.getString(R.string.access_enable))
            scenario.onActivity { it.button(context.getString(R.string.skip)).performClick() }
            scenario.recreate()
            scenario.onActivity { assertTrue(it.button(context.getString(R.string.start)).isEnabled) }
        }
    }
}
