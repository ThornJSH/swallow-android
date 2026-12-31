package inc.`fun`.joyride

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.app.StatusBarManager
import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.DecelerateInterpolator
import android.text.TextUtils
import android.widget.*
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import inc.`fun`.joyride.art.*
import inc.`fun`.joyride.skydive.ActionLog
import inc.`fun`.joyride.skydive.SkydiveForeground
import inc.`fun`.joyride.skydive.UsageLog
import inc.`fun`.joyride.skydive.Ways
import inc.`fun`.joyride.skydive.UsageWords
import inc.`fun`.joyride.skydive.SkydiveWindows
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private enum class Page { WELCOME, KEY, ACCESS, HOME }
    private val gemini by lazy { GeminiKey(applicationContext) }
    private val setup by lazy { getSharedPreferences("setup", MODE_PRIVATE) }
    private val live get() = SkydiveForeground.active != null
    private val connected get() = SkydiveWindows.instance != null
    private val controls by lazy { ComponentName(this, SkydiveWindows::class.java) }
    private val accessGuide = AccessGuide.current()
    // A service can still be enabled while Android is rebinding it after an update.
    private val controlsEnabled get() = connected || isServiceEnabled(contentResolver, controls)
    private val controlsWait = ControlsWait()
    private val main = Handler(Looper.getMainLooper())
    private val reconnectTimeout = Runnable { refresh() }
    private val back = OnBackInvokedCallback { goBack() }
    private lateinit var container: ScrollView
    private lateinit var pages: FrameLayout
    private val current get() = pages.getChildAt(pages.childCount - 1)
    private lateinit var page: Page
    private enum class AccessStep { INTRO, GUIDE, RETRY }
    private var accessStep = AccessStep.INTRO
    private var keyProblem = ""
    /** The key page was opened from the menu, so it returns to Home. */
    private var changingKey = false
    private var widgetStart = false
    private var offerWidget = false
    private var pendingStart = false
    /** The start that is under way needs no microphone. */
    private var pendingWriting = false
    private var popup: PopupMenu? = null
    private var dialog: AlertDialog? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        container = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                val pad = ((windowManager.currentWindowMetrics.bounds.width() - safe.left - safe.right - dp(520)) / 2).coerceAtLeast(0)
                v.setPadding(safe.left + pad, safe.top, safe.right + pad, safe.bottom)
                insets
            }
        }
        pages = FrameLayout(this)
        container.addView(pages, MATCH_PARENT, MATCH_PARENT)
        setContentView(container)
        accessStep = state?.getString("accessStep")?.let(AccessStep::valueOf) ?: AccessStep.INTRO
        pendingStart = state?.getBoolean("pendingStart") == true
        pendingWriting = state?.getBoolean("pendingWriting") == true
        controlsWait.deadline = state?.getLong("controlsDeadline") ?: 0L
        keyProblem = state?.getString("keyProblem").orEmpty()
        changingKey = state?.getBoolean("changingKey") == true
        widgetStart = state?.getBoolean("widgetStart") ?: isWidgetStart(intent)
        val saved = state?.getString("page")?.let(Page::valueOf)
        show(when {
            live -> Page.HOME
            saved != null -> saved
            !setup.getBoolean("welcomed", false) -> Page.WELCOME
            !gemini.saved -> Page.KEY
            !setup.getBoolean("finished", false) -> Page.ACCESS
            else -> Page.HOME
        })
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("page", page.name)
        out.putString("accessStep", accessStep.name)
        out.putString("keyProblem", keyProblem)
        out.putBoolean("changingKey", changingKey)
        out.putBoolean("widgetStart", widgetStart)
        out.putBoolean("pendingStart", pendingStart)
        out.putBoolean("pendingWriting", pendingWriting)
        out.putLong("controlsDeadline", controlsWait.deadline)
    }

    private fun show(next: Page, rebuild: Boolean = false) {
        if (::page.isInitialized && page == next && !rebuild) return
        offerWidget = false
        page = next
        val intro = (current as? WelcomeView)?.takeIf {
            next == Page.KEY && it.width > 0 && ValueAnimator.areAnimatorsEnabled()
        }
        if (intro == null) pages.removeAllViews()
        val screen = when (next) {
            Page.WELCOME -> WelcomeView(this) {
                setup.edit().putBoolean("welcomed", true).apply()
                show(Page.KEY)
            }
            Page.KEY -> SetupView(this, false, ::goBack, ::saveKey) { browse(Uri.parse(GeminiKey.CREATE_URL)) }
            Page.ACCESS -> SetupView(this, true, ::goBack, ::enableAccess, ::skip)
            Page.HOME -> HomeView(this, {
                if (live) SkydiveForeground.active?.end() else startVoice()
            }, ::options, ::showPrivacy, ::setTeaching) { startVoice(writing = true) }
        }
        // Keep the key page out of screenshots, recents and any screen sharing.
        if (next == Page.KEY) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        pages.addView(screen, MATCH_PARENT, MATCH_PARENT)
        if (intro != null) {
            // Cover the greeting in place. It stays until the new page has passed.
            intro.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            screen.setBackgroundColor(Color.BLACK)
            screen.translationX = intro.width.toFloat()
            screen.animate().translationX(0f).setDuration(300).setInterpolator(DecelerateInterpolator())
                .withEndAction { pages.removeView(intro) }.start()
        }
        container.scrollTo(0, 0)
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
        if (next == Page.KEY || next == Page.ACCESS)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        refresh()
    }

    private fun goBack() {
        when (page) {
            Page.KEY -> if (changingKey) {
                changingKey = false
                show(Page.HOME)
            } else show(Page.WELCOME)
            Page.ACCESS -> {
                if (accessStep != AccessStep.INTRO && controlsEnabled) return finishSetup()
                when (accessStep) {
                    AccessStep.RETRY -> showAccessGuide()
                    AccessStep.GUIDE -> {
                        accessStep = AccessStep.INTRO
                        show(Page.ACCESS, rebuild = true)
                    }
                    AccessStep.INTRO -> if (pendingStart) skip() else show(Page.KEY)
                }
            }
            else -> Unit
        }
    }

    private fun refresh() {
        if (page == Page.HOME && rejected.isNotEmpty() && !live) {
            keyProblem = rejected
            rejected = ""
            widgetStart = false
            pendingStart = false
            controlsWait.deadline = 0L
            offerWidget = false
        }
        if ((page == Page.ACCESS || page == Page.HOME) && !gemini.saved && !live) {
            pendingStart = false
            controlsWait.deadline = 0L
            return show(Page.KEY)
        }
        if (page == Page.ACCESS && (accessStep != AccessStep.INTRO || pendingStart) && controlsEnabled) return finishSetup()
        when (val view = current) {
            is SetupView -> if (page == Page.KEY) {
                view.showKey(getString(R.string.key_title), keyError ?: getString(R.string.sharing_notice),
                    getString(if (gemini.saved) R.string.key_hint_saved else R.string.key_hint),
                    getString(if (checking) R.string.key_checking else R.string.key_save),
                    getString(R.string.key_create), busy = checking)
            } else {
                val title = getString(R.string.access_title)
                val controls = getString(R.string.controls_name)
                if (controlsEnabled) view.show(title, getString(R.string.access_on, controls), getString(R.string.next))
                else if (accessStep != AccessStep.INTRO)
                    view.showAccessHelp(accessStep == AccessStep.RETRY, ::openAppInfo, ::showAccessGuide, accessGuide)
                else view.show(title, getString(R.string.enable_controls, controls),
                    getString(R.string.access_enable), canSkip = true)
            }
            is HomeView -> {
                if (keyProblem.isNotEmpty() && !live) return view.showKeyProblem(keyProblem, ::changeKey)
                if (controlsWait.deadline != 0L && visible.value === this) {
                    main.removeCallbacks(reconnectTimeout)
                    when (controlsWait.advance(SystemClock.uptimeMillis(), connected, controlsEnabled)) {
                        ControlsWait.Result.ENABLE -> return show(Page.ACCESS)
                        ControlsWait.Result.WAIT -> main.postAtTime(reconnectTimeout, controlsWait.deadline)
                        ControlsWait.Result.READY -> requestVoicePermissions()
                        ControlsWait.Result.TIMEOUT -> {
                            pendingStart = false
                            message = getString(R.string.controls_timeout)
                        }
                        ControlsWait.Result.IDLE -> Unit
                    }
                }
                if (!widgetStart && !live && !pendingStart && message.isEmpty() && visible.value === this) {
                    offerWidget = offerWidget || StartWidget.takeOffer(this, setup)
                }
                val status = if (controlsWait.deadline != 0L) getString(R.string.controls_wait) else message
                view.show(live, pendingStart, status, gemini.teach, if (offerWidget) ::addWidget else null)
            }
        }
    }

    private fun setTeaching(value: Boolean) {
        val session = SkydiveForeground.active
        if (session != null) session.setTeaching(value) else {
            if (gemini.teach != value) message = getString(if (value) R.string.mode_teach_note else R.string.mode_help_note)
            gemini.teach = value
        }
        refresh()
    }

    private fun browse(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.need_browser, Toast.LENGTH_LONG).show()
        }
    }

    private fun changeKey() {
        changingKey = true
        keyError = null
        show(Page.KEY)
    }

    /** Check the key with Google before storing it, so a typing mistake shows here and not during a session. */
    private fun saveKey() {
        if (checking) return
        val view = current as? SetupView ?: return
        val typed = view.keyText
        if (typed.isBlank() && gemini.saved) return keySaved()
        val key = GeminiKey.clean(typed)
        if (key == null) {
            keyError = getString(R.string.key_malformed)
            return refresh()
        }
        checking = true
        keyError = null
        refresh()
        val app = applicationContext
        val settings = gemini
        keyScope.launch {
            var stored = false
            val result = runCatching {
                settings.check(key, settings.model).also { check ->
                    // A busy or retired model says nothing against the key itself.
                    if (check in listOf(GeminiKey.Check.OK, GeminiKey.Check.NO_MODEL, GeminiKey.Check.LIMITED)) {
                        settings.save(key)
                        stored = true
                    }
                }
            }.getOrDefault(GeminiKey.Check.FAILED)
            withContext(Dispatchers.Main) {
                checking = false
                keyError = when (result) {
                    GeminiKey.Check.OK, GeminiKey.Check.LIMITED -> null
                    GeminiKey.Check.NO_MODEL -> null
                    GeminiKey.Check.BAD_KEY -> app.getString(R.string.key_rejected)
                    GeminiKey.Check.OFFLINE -> app.getString(R.string.key_offline)
                    GeminiKey.Check.FAILED -> app.getString(R.string.key_failed)
                }
                message = if (result == GeminiKey.Check.NO_MODEL) app.getString(R.string.end_model) else ""
                visible.value?.let { if (stored) it.keySaved() else it.refresh() }
            }
        }
    }

    private fun keySaved() {
        (current as? SetupView)?.clearKey()
        keyProblem = ""
        changingKey = false
        if (page == Page.KEY) show(if (setup.getBoolean("finished", false)) Page.HOME else Page.ACCESS)
    }

    private fun showPrivacy() {
        dialog = AlertDialog.Builder(this).setTitle(R.string.privacy_title).setMessage(R.string.privacy_text)
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun showLicenses() {
        val files = listOf(R.string.license_joyride to "joyride", R.string.license_libraries to "libraries",
            R.string.license_engine to "engine", R.string.license_art to "nos-setup", R.string.license_apache to "apache-2.0")
        dialog = AlertDialog.Builder(this).setTitle(R.string.licenses)
            .setItems(files.map { getString(it.first) }.toTypedArray()) { _, index ->
                val (title, file) = files[index]
                val text = assets.open("licenses/$file.txt").bufferedReader().use { it.readText() }
                dialog = AlertDialog.Builder(this).setTitle(title).setMessage(text)
                    .setPositiveButton(android.R.string.ok, null).show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseModel() {
        val names = (GeminiKey.MODELS + gemini.model).distinct()
        val labels = names.map { name -> when (name) {
            GeminiKey.DEFAULT_MODEL -> getString(R.string.model_default, name)
            "gemini-live-1" -> getString(R.string.model_newest, name)
            else -> name
        } } + getString(R.string.model_other)
        dialog = AlertDialog.Builder(this).setTitle(R.string.choose_model)
            .setSingleChoiceItems(labels.toTypedArray(), names.indexOf(gemini.model)) { box, index ->
                box.dismiss()
                if (index < names.size) gemini.model = names[index] else typeModel()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseReplies() {
        val labels = listOf(R.string.replies_needed, R.string.replies_always, R.string.replies_text).map(::getString)
        dialog = AlertDialog.Builder(this).setTitle(R.string.replies)
            .setSingleChoiceItems(labels.toTypedArray(), gemini.replies.ordinal) { box, index ->
                gemini.replies = GeminiKey.Replies.entries[index]
                box.dismiss()
                Toast.makeText(this, R.string.replies_next, Toast.LENGTH_LONG).show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseAutoEnd() {
        fun total(value: GeminiKey.Total) = getString(R.string.total_minutes, value.minutes)
        val rows = arrayOf(getString(R.string.auto_end_quiet, getString(gemini.quiet.words)), getString(R.string.auto_end_total, total(gemini.total)))
        dialog = AlertDialog.Builder(this).setTitle(R.string.auto_end).setItems(rows) { _, row ->
            val labels = if (row == 0) GeminiKey.Quiet.entries.map { getString(it.words) } else GeminiKey.Total.entries.map(::total)
            dialog = AlertDialog.Builder(this).setTitle(if (row == 0) R.string.auto_end_quiet_title else R.string.auto_end_total_title)
                .setSingleChoiceItems(labels.toTypedArray(), if (row == 0) gemini.quiet.ordinal else gemini.total.ordinal) { box, index ->
                    if (row == 0) gemini.quiet = GeminiKey.Quiet.entries[index] else gemini.total = GeminiKey.Total.entries[index]
                    box.dismiss()
                    Toast.makeText(this, R.string.replies_next, Toast.LENGTH_LONG).show()
                }.setNegativeButton(android.R.string.cancel, null).show()
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showLog() {
        val log = ActionLog(this)
        val time = java.text.SimpleDateFormat("M/d HH:mm:ss", resources.configuration.locales[0])
        val lines = log.read().mapNotNull {
            // Something that only an older version did has no name any more and is left out.
            val name = LogWords.name(it.name) ?: return@mapNotNull null
            getString(R.string.log_line, time.format(java.util.Date(it.time)), getString(name), LogWords.result(it.name, it.code, ::getString)) +
                if (it.ms < 1000 || it.name.startsWith("session_")) "" else getString(R.string.log_took, it.ms / 1000f)
        }
        val text = if (lines.isEmpty()) getString(R.string.log_empty) else lines.joinToString("\n")
        val phone = getString(R.string.log_phone, packageManager.getPackageInfo(packageName, 0).versionName, android.os.Build.MODEL, android.os.Build.VERSION.RELEASE)
        dialog = AlertDialog.Builder(this).setTitle(R.string.log_title).setMessage(getString(R.string.log_note) + "\n" + phone + "\n\n" + text)
            .setPositiveButton(android.R.string.ok, null)
            .apply { if (lines.isNotEmpty()) {
                // Nothing but what the page shows. ActionLog holds only fixed words, so no text of another app can be in it.
                // Android itself shows that something was copied.
                setNegativeButton(R.string.log_copy) { _, _ -> getSystemService(android.content.ClipboardManager::class.java)!!
                    .setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.log_title), phone + "\n\n" + text)) }
                setNeutralButton(R.string.log_clear) { _, _ ->
                    log.clear()
                    Toast.makeText(this@MainActivity, R.string.log_cleared, Toast.LENGTH_SHORT).show()
                }
            } }.show()
    }

    private fun showSensitive() {
        // A message and a list don't fit in one dialog, so the explanation is the head of the list.
        val note = TextView(this).apply {
            setText(R.string.privacy_note)
            textSize = 14f
            val d = resources.displayMetrics.density
            setPadding((24 * d).toInt(), (20 * d).toInt(), (24 * d).toInt(), (8 * d).toInt())
        }
        val rows = arrayOf(getString(R.string.privacy_rule, getString(gemini.privacy.words)), getString(R.string.privacy_apps))
        dialog = AlertDialog.Builder(this).setCustomTitle(note).setItems(rows) { _, row -> if (row == 0) choosePrivacy() else chooseShields() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun choosePrivacy() {
        dialog = AlertDialog.Builder(this).setTitle(R.string.sensitive_title)
            .setSingleChoiceItems(GeminiKey.Privacy.entries.map { getString(it.words) }.toTypedArray(), gemini.privacy.ordinal) { box, index ->
                gemini.privacy = GeminiKey.Privacy.entries[index]
                box.dismiss()
                Toast.makeText(this, R.string.privacy_saved, Toast.LENGTH_LONG).show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseShields() {
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }.distinctBy { it.first }
            .sortedWith(compareBy({ !gemini.shields(it.first, it.second) }, { it.second.lowercase() }))
        val ticked = BooleanArray(apps.size) { gemini.shields(apps[it].first, apps[it].second) }
        dialog = AlertDialog.Builder(this).setTitle(R.string.privacy_apps_title)
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), ticked) { _, index, value -> ticked[index] = value }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                apps.forEachIndexed { i, (app, label) -> if (gemini.shields(app, label) != ticked[i]) gemini.shield(app, label, ticked[i]) }
                Toast.makeText(this, R.string.privacy_saved, Toast.LENGTH_LONG).show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showWays() {
        val note = TextView(this).apply {
            setText(R.string.ways_note)
            textSize = 14f
            val d = resources.displayMetrics.density
            setPadding((24 * d).toInt(), (20 * d).toInt(), (24 * d).toInt(), (8 * d).toInt())
        }
        val ways = gemini.ways
        dialog = AlertDialog.Builder(this).setCustomTitle(note).setItems((ways + getString(R.string.ways_new)).toTypedArray()) { _, row ->
            if (row < ways.size) editWay(ways[row], ways[row])
            else if (ways.size < Ways.MOST) editWay(null, "")
            else Toast.makeText(this, R.string.ways_full, Toast.LENGTH_LONG).show()
        }.setNegativeButton(R.string.write_close, null).show()
    }

    /** `old` is the line to change, or null for a new one. */
    private fun editWay(old: String?, text: String) {
        val field = EditText(this).apply {
            setHint(R.string.ways_example)
            setText(text)
            setSelection(this.text.length)
            filters = arrayOf(android.text.InputFilter.LengthFilter(Ways.LONGEST))
            maxLines = 4
        }
        // In line with the title and the buttons.
        val side = (20 * resources.displayMetrics.density).toInt()
        val room = android.widget.FrameLayout(this).apply {
            setPadding(side, 0, side, 0)
            addView(field)
        }
        fun change(action: String, words: String) {
            val (result, next) = Ways.change(gemini.ways, action, words, old.orEmpty())
            if (result == Ways.Result.OK) gemini.ways = next
            Toast.makeText(this, when (result) {
                Ways.Result.OK -> R.string.ways_saved
                Ways.Result.PRIVATE -> R.string.ways_private
                Ways.Result.EMPTY -> R.string.ways_empty
                Ways.Result.FULL -> R.string.ways_full
                Ways.Result.SAME, Ways.Result.NOT_FOUND -> R.string.ways_same
            }, Toast.LENGTH_LONG).show()
            // What was written is not lost, only the number has to go.
            if (result == Ways.Result.PRIVATE) editWay(old, words) else showWays()
        }
        dialog = AlertDialog.Builder(this).setTitle(if (old == null) R.string.ways_add_title else R.string.ways_edit_title).setView(room)
            .setPositiveButton(R.string.ways_save) { _, _ -> change(if (old == null) "add" else "change", field.text.toString()) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> showWays() }
            .apply { if (old != null) setNeutralButton(R.string.ways_delete) { _, _ -> change("remove", "") } }.create().apply {
                window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
                show()
            }
    }

    private fun showUsage() {
        val log = UsageLog(this)
        val today = log.today()
        val week = log.week()
        val number = java.text.NumberFormat.getIntegerInstance(resources.configuration.locales[0])
        fun time(ms: Long) = UsageWords.time(this, ms)
        val text = buildString {
            append(getString(R.string.usage_today)).append('\n')
            append(getString(R.string.usage_time, time(today.ms))).append('\n')
            append(getString(R.string.usage_sessions, today.sessions)).append('\n')
            append(getString(R.string.usage_pictures, number.format(today.pictures))).append('\n')
            append(getString(R.string.usage_sent, time(today.sentMs))).append('\n')
            append(getString(R.string.usage_heard, time(today.heardMs)))
            if (today.tokens > 0) append('\n').append(getString(R.string.usage_tokens, number.format(today.tokens)))
            append("\n\n").append(getString(R.string.usage_week)).append('\n')
            if (week.isEmpty()) append(getString(R.string.usage_none))
            else append(week.joinToString("\n") { getString(R.string.usage_day, it.date.monthValue, it.date.dayOfMonth, time(it.sums.ms), it.sums.sessions) })
            append("\n\n").append(getString(R.string.usage_month, time(log.month().ms)))
            append("\n\n").append(getString(R.string.usage_note))
        }
        dialog = AlertDialog.Builder(this).setTitle(R.string.usage_title).setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(R.string.usage_left) { _, _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GeminiKey.LIMITS_URL))) }
                catch (_: ActivityNotFoundException) { Toast.makeText(this, GeminiKey.LIMITS_URL, Toast.LENGTH_LONG).show() }
            }
            .apply { if (log.read().isNotEmpty()) setNeutralButton(R.string.log_clear) { _, _ ->
                log.clear()
                Toast.makeText(this@MainActivity, R.string.log_cleared, Toast.LENGTH_SHORT).show()
            } }.show()
    }

    private fun typeModel() {
        val field = EditText(this).apply {
            setText(gemini.model)
            isSingleLine = true
        }
        dialog = AlertDialog.Builder(this).setTitle(R.string.model_other).setMessage(R.string.model_other_help).setView(field)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = GeminiKey.cleanModel(field.text.toString())
                if (name != null) gemini.model = name
                else Toast.makeText(this, R.string.model_invalid, Toast.LENGTH_LONG).show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showAccessGuide() {
        accessStep = AccessStep.GUIDE
        refresh()
    }

    private fun openAppInfo() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            accessStep = AccessStep.RETRY
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.manual_app_info, Toast.LENGTH_LONG).show()
        }
    }

    private fun enableAccess() {
        if (controlsEnabled) return finishSetup()
        // Say the whole order before the first attempt. Android offers its menu item only after one blocked try.
        if (accessStep != AccessStep.INTRO) return openAccessibility()
        val steps = if (accessGuide == AccessGuide.ANDROID) R.string.access_steps else R.string.access_steps_galaxy
        val text = TextUtils.expandTemplate(getText(steps), getString(R.string.controls_name))
        dialog = AlertDialog.Builder(this).setTitle(R.string.access_steps_title).setMessage(text)
            .setPositiveButton(R.string.open_accessibility) { _, _ -> openAccessibility() }
            .setNeutralButton(R.string.open_app_info) { _, _ -> openAppInfo() }.show()
    }

    private fun openAccessibility() {
        try {
            // Stock Settings scrolls to and highlights this preference. Other Settings apps can ignore it.
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", controls.flattenToString()))
            accessStep = AccessStep.GUIDE
            val hint = if (accessGuide == AccessGuide.ANDROID) R.string.controls_hint else R.string.galaxy_hint
            Toast.makeText(this, getString(hint, getString(R.string.controls_name)),
                Toast.LENGTH_LONG).show()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.manual_accessibility, Toast.LENGTH_LONG).show()
        }
    }

    private fun skip() {
        pendingStart = false
        finishSetup()
    }

    private fun finishSetup() {
        accessStep = AccessStep.INTRO
        setup.edit().putBoolean("finished", true).apply()
        val resumeStart = pendingStart
        pendingStart = false
        show(Page.HOME)
        if (resumeStart) startVoice(pendingWriting)
    }

    private fun addWidget() {
        offerWidget = false
        refresh()
        if (!StartWidget.requestPin(this, setup)) {
            dialog = AlertDialog.Builder(this).setTitle(R.string.add_widget).setMessage(R.string.manual_widget)
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun addTile() {
        val manager = getSystemService(StatusBarManager::class.java)
        if (manager == null) {
            Toast.makeText(this, R.string.manual_tile, Toast.LENGTH_LONG).show()
            return
        }
        manager.requestAddTileService(
            ComponentName(this, StartTile::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.notification_swallow),
            mainExecutor
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    Toast.makeText(this, R.string.tile_already_added, Toast.LENGTH_SHORT).show()
                else -> Toast.makeText(this, R.string.manual_tile, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun options(anchor: View) {
        if (pendingStart || popup != null) return
        val options = PopupMenu(this, anchor, Gravity.END, 0, R.style.InstantPopupMenu)
        val session = SkydiveForeground.active
        if (session != null) {
            val current = session.muted ?: return
            options.menu.add(if (current) R.string.unmute_microphone else R.string.mute_microphone).setOnMenuItemClickListener {
                session.setMicrophoneMuted(!current)
                true
            }
            options.menu.add(if (session.paused) R.string.menu_resume else R.string.menu_pause).setOnMenuItemClickListener {
                session.setPaused(!session.paused)
                true
            }
            options.menu.add(R.string.usage_title).setOnMenuItemClickListener {
                showUsage()
                true
            }
            options.setOnDismissListener { popup = null }
            popup = options
            return options.show()
        }
        options.menu.add(R.string.add_widget).setOnMenuItemClickListener {
            addWidget()
            true
        }
        options.menu.add(R.string.add_tile).setOnMenuItemClickListener {
            addTile()
            true
        }
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            options.menu.add(R.string.replay_setup).setOnMenuItemClickListener {
                show(Page.WELCOME)
                true
            }
        }
        options.menu.add(R.string.change_key).setOnMenuItemClickListener {
            changeKey()
            true
        }
        options.menu.add(R.string.choose_model).setOnMenuItemClickListener {
            chooseModel()
            true
        }
        options.menu.add(R.string.switch_models).setCheckable(true).setChecked(gemini.switchModels)
            .setOnMenuItemClickListener {
                gemini.switchModels = !gemini.switchModels
                true
            }
        options.menu.add(R.string.ways_title).setOnMenuItemClickListener {
            showWays()
            true
        }
        options.menu.add(R.string.auto_end).setOnMenuItemClickListener {
            chooseAutoEnd()
            true
        }
        options.menu.add(R.string.replies).setOnMenuItemClickListener {
            chooseReplies()
            true
        }
        options.menu.add(R.string.by_name).setCheckable(true).setChecked(gemini.byName)
            .setOnMenuItemClickListener {
                gemini.byName = !gemini.byName
                val note = if (gemini.byName) R.string.by_name_on else R.string.by_name_off
                Toast.makeText(this, note, Toast.LENGTH_LONG).show()
                true
            }
        options.menu.add(R.string.pause_while_speaking).setCheckable(true).setChecked(gemini.pauseWhileSpeaking)
            .setOnMenuItemClickListener {
                gemini.pauseWhileSpeaking = !gemini.pauseWhileSpeaking
                true
            }
        options.menu.add(R.string.sensitive_title).setOnMenuItemClickListener {
            showSensitive()
            true
        }
        options.menu.add(R.string.usage_title).setOnMenuItemClickListener {
            showUsage()
            true
        }
        options.menu.add(R.string.log_title).setOnMenuItemClickListener {
            showLog()
            true
        }
        options.menu.add(R.string.licenses).setOnMenuItemClickListener {
            showLicenses()
            true
        }
        options.menu.add(R.string.forget_key).setOnMenuItemClickListener {
            keyProblem = ""
            changingKey = false
            gemini.forget()
            message = ""
            show(Page.KEY)
            true
        }
        options.setOnDismissListener { popup = null }
        popup = options
        options.show()
    }

    private fun startVoice(writing: Boolean = false) {
        if (page != Page.HOME || keyProblem.isNotEmpty() || live || pendingStart) return
        offerWidget = false
        message = ""
        if (!gemini.saved) return show(Page.KEY)
        pendingStart = true
        pendingWriting = writing
        controlsWait.begin(SystemClock.uptimeMillis())
        refresh()
    }

    private fun requestVoicePermissions() {
        if (!pendingWriting && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE)
        else share()
    }

    private fun share() {
        val manager = getSystemService(MediaProjectionManager::class.java)!!
        val prompt = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        startActivityForResult(prompt, SCREEN)
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, names, grants)
        if (code != MICROPHONE || !pendingStart) return
        if (grants.firstOrNull() == PackageManager.PERMISSION_GRANTED) share()
        else {
            pendingStart = false
            message = getString(R.string.need_microphone)
            refresh()
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code != SCREEN || !pendingStart) return
        pendingStart = false
        if (result == RESULT_OK && data != null && gemini.saved && !live) {
            if (!connected) message = getString(R.string.controls_timeout)
            else startForegroundService(Intent(this, SkydiveForeground::class.java)
                .putExtra("projection", data).putExtra("task", "").putExtra("writing", pendingWriting))
        }
        refresh()
    }

    // Only the private widget alias may request Start. Recents and ordinary launches just open the UI.
    private fun isWidgetStart(source: Intent) = source.component?.className == "$packageName.WidgetStart" &&
        source.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        widgetStart = isWidgetStart(intent)
    }

    override fun onResume() {
        super.onResume()
        visible.value = this
        refresh()
        if (widgetStart) {
            widgetStart = false
            if (page == Page.HOME && !live && !pendingStart) {
                dialog?.dismiss()
                startVoice()
            }
        }
    }

    override fun onPause() {
        main.removeCallbacks(reconnectTimeout)
        popup?.dismiss()
        offerWidget = false
        visible.compareAndSet(this, null)
        super.onPause()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        super.onDestroy()
    }

    companion object {
        internal fun isServiceEnabled(resolver: ContentResolver, service: ComponentName): Boolean {
            val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return enabled?.split(':')?.any { ComponentName.unflattenFromString(it) == service } == true
        }

        private const val MICROPHONE = 1
        private const val SCREEN = 2
        private val visible = MutableStateFlow<MainActivity?>(null)
        private val keyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("Key check"))

        private var checking = false
        private var keyError: String? = null
        private var message = ""
        /** Why Google refused the key during a session, until Home can show it. */
        private var rejected = ""

        internal fun keyRejected(reason: String) {
            rejected = reason
            update("")
        }

        fun update(text: String? = null) {
            if (text != null) message = text
            visible.value?.refresh()
        }
    }
}
