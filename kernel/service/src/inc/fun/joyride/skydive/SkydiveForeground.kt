package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.*
import android.util.Log
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import inc.`fun`.joyride.GeminiKey
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.R
import inc.`fun`.joyride.StartWidget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class SkydiveForeground : android.app.Service() {
    companion object {
        private val current = MutableStateFlow<SkydiveForeground?>(null)
        val session = current.asStateFlow()
        private const val NOTICE_MS = 7000L
        private const val DIRECT_TRIES = 12
        private const val USAGE_MS = 15_000L
        private const val MENU_POLL_MS = 100L
        private const val SLOW_POLL_MS = 500L
        private const val UNCOVER_MS = 50L
        private const val UNCOVER_TRIES = 20
        private val REFRESH_MS = longArrayOf(450, 1000)
        val active get() = current.value
    }
    private val main = Handler(Looper.getMainLooper())
    private val timing by lazy { JSONObject(assets.open("skydive/timing.json").bufferedReader()
        .use { it.readText() }) }
    private val transport get() = timing.getJSONObject("transport")
    val handshake get() = transport.getInt("skydiveHandshakeMs")
    private val deadline = Runnable { end(getString(R.string.end_timeout), cause = "connection") }
    private val start = SystemClock.elapsedRealtime()
    private lateinit var ax: SkydiveWindows
    private lateinit var screen: Rect
    private var controls: SkydiveOverlays? = null
    private var gesture: SkydiveGesture? = null
    private var confirm: SkydiveConfirm? = null
    private var peer: GeminiPeer? = null
    private var microphone: SessionMicrophone? = null
    internal val muted get() = microphone?.muted
    private var target: SkydiveWindows.Target? = null
    private var serial = 0L
    private var w = 0
    private var h = 0
    private var count = 0
    // Use the capture clock. Main-thread delivery can batch several callbacks.
    private var secondStart = 0L
    private var inSecond = 0
    private var peak = 0
    @Volatile var generation = -1L
        private set
    private val locked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = end(getString(R.string.end_locked), cause = "locked")
    }
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { end(); stopSelf(); return START_NOT_STICKY }
        if (active != null) return START_NOT_STICKY
        val projection = intent?.getParcelableExtra("projection", Intent::class.java)
        val task = intent?.getStringExtra("task")
        val access = SkydiveWindows.instance
        if (access == null || task == null || projection == null) { stopSelf(); return START_NOT_STICKY }
        ax = access
        ax.dismissEndAlert()
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel("session", getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "session").setSmallIcon(R.drawable.notification_swallow)
            .setContentTitle(getString(R.string.session_active)).setContentText(getString(R.string.session_stop_hint))
            .setContentIntent(stop).setOngoing(true).build()
        // Whoever writes can start without the microphone, and then Android would not let the service name it.
        val listens = task.isEmpty() && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        writing = task.isEmpty() && (intent.getBooleanExtra("writing", false) || !listens)
        val audio = if (listens) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or audio)
        // A task without a voice is done by itself. There is nobody to teach.
        teaching = task.isEmpty() && GeminiKey(this).teach
        microphone = if (listens) SessionMicrophone(
            record = { enabled, applied -> peer?.setRecording(enabled, applied) },
            status = { if (active === this) MainActivity.update(getString(it)) }
        ).also { if (writing) it.mute(true) } else null
        current.value = this
        registerReceiver(locked, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        try {
            screen = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
            controls = SkydiveOverlays(ax, timing.getJSONObject("overlay").getLong("announcementMs"),
                offer = ::menu, changed = ::hold, choose = ::chosen)
            controls!!.teaching = teaching
            controls!!.menu.elsewhere = { if (!covered) lesson?.touched() }
            controls!!.menu.called = ::pressed
            ax.hearKeys(true)
            gesture = SkydiveGesture(ax, screen, controls!!, timing.getJSONObject("input").getLong("skydiveHoldMs"))
            confirm = SkydiveConfirm(ax) { controls?.menu?.passed(it) }
            MainActivity.update(getString(R.string.connecting))
            StartWidget.refresh(this)
            check(ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            peer = GeminiPeer(this, task, projection, captureSize()).also { it.start() }
            main.postDelayed(deadline, handshake.toLong())
            val total = GeminiKey(this).total
            main.postDelayed({ end(getString(R.string.pill_timeout, total.minutes), timedOut = true, cause = "total") }, total.minutes * 60_000L)
            log("session_start", "ok")
        } catch (_: Exception) { end(getString(R.string.end_start), cause = "failed") }
        return START_NOT_STICKY
    }

    internal val guard by lazy { PrivacyGuard(ax) }
    private var shield: PrivacyGuard.Found? = null
    /** A bank app, a password or a number of an account, card or person is on the screen. */
    @Volatile internal var shut = false
        private set
    /** The guard looked at the screen. Until this is over nothing is seen, heard, pressed or typed. */
    internal fun shielded(found: PrivacyGuard.Found?) {
        if (active !== this || found == shield) return
        // Looked at just before the user let it through.
        if (found != null && found.kind != PrivateWords.Kind.PASSWORD && found.app == guard.allowed) return
        val before = shield
        shield = found
        shut = found != null
        if ((before == null) == (found == null)) {
            // Another private page. The words on the screen may be different.
            if (found != null && (found.app != before?.app || (found.kind == PrivateWords.Kind.PASSWORD) != (before.kind == PrivateWords.Kind.PASSWORD))) {
                confirm?.close()
                tellShield(found)
            }
            return
        }
        log("private_screen", found?.kind?.name?.lowercase() ?: "over")
        // First, so that the model hears why a step ended.
        peer?.shut(shut)
        if (found != null) {
            steps?.stop()
            pad?.close()
        }
        confirm?.close()
        listen()
        observe(force = true)
        controls?.rest(paused || shut)
        if (found != null) tellShield(found) else controls?.announce(getString(R.string.private_over))
    }
    private fun tellShield(found: PrivacyGuard.Found) {
        controls?.announce(when (found.kind) {
            PrivateWords.Kind.PASSWORD -> getString(R.string.private_password)
            PrivateWords.Kind.APP -> getString(R.string.private_app, guard.name(found.app))
            else -> getString(R.string.private_page)
        })
        if (!guard.asks || found.kind == PrivateWords.Kind.PASSWORD) return
        val what = if (found.kind == PrivateWords.Kind.APP) getString(R.string.private_ask_app, guard.name(found.app)) else getString(R.string.private_ask_page)
        confirm?.ask(what, getString(R.string.private_ask_detail), R.string.private_ask_yes) { yes -> if (yes) letSee() }
    }
    /** For this app and until the user leaves it. A password stays private. */
    private fun letSee() {
        val found = shield ?: return
        if (active !== this || !guard.asks || found.kind == PrivateWords.Kind.PASSWORD) return
        log("private_shown", "ok")
        guard.allowed = found.app
        shielded(null)
        peer?.wake()
    }

    private val lower = VolumeStop({ !paused && !shut && !asleep && (peer?.acting == true || controls?.thinks == true) }, ::halt)
    /** The button that makes the sound lower. True when it stopped the swallow and the sound stays as it is. */
    internal fun lowerPressed(event: android.view.KeyEvent) =
        lower.key(event.action == android.view.KeyEvent.ACTION_DOWN, event.repeatCount == 0).also {
            if (it && event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) log("stop_key", "ok")
        }

    private var joined = false
    /** Nobody has called for a while. The sound still goes to the service, but only the name counts. */
    private var asleep = false
    private var explained = false
    fun attend(value: Boolean) {
        if (active !== this) return
        asleep = !value
        controls?.attend(value)
        // Once is enough. Later the bird itself shows it.
        if (!value && !explained) {
            explained = true
            controls?.announce(getString(R.string.call_hint))
        }
    }
    /** The bird was pressed. While it waits for its name that calls it, and the next press opens the menu. */
    private fun pressed(): Boolean {
        if (covered) {
            pad?.close()
            return true
        }
        if (writing && confirm?.open != true && openPad()) return true
        if (active !== this || !joined || !asleep || paused || shut || muted != false) return false
        attend(true)
        peer?.wake()
        controls?.announce(getString(R.string.call_heard))
        return true
    }
    /** The user paused. No picture and no sound leaves the phone, and nothing is pressed or typed. */
    @Volatile internal var paused = false
        private set
    @Volatile private var menuOpen = false
    /** The window that pictures speak for, or -1 while none may be sent. The menu is nothing to look at. */
    internal val pictures get() = if (paused || menuOpen) GeminiScreen.PAUSED else generation

    /** The menu opened or closed. What the model asks for waits meanwhile, or it could press the menu itself. */
    private fun hold() {
        val was = menuOpen
        menuOpen = active === this && (covered || controls?.menu?.open == true)
        if (active !== this) return
        peer?.hold(menuOpen, paused)
        // A page that stands still gives no new frame by itself, and only a new one may be sent now.
        if (was && !menuOpen) for (ms in REFRESH_MS) main.postDelayed({ if (active === this) controls?.refresh() }, ms)
    }
    private fun menu() = getString(if (teaching) R.string.menu_note_teach else R.string.menu_note, UsageWords.time(this, peer?.usage?.spentMs() ?: 0)) to
        MenuChoice.now(joined, paused, peer?.acting == true || controls?.thinking == true || lesson?.active == true, muted, controls?.drawn == true,
            shut, guard.asks && shield?.kind != PrivateWords.Kind.PASSWORD, teaching, writing)
    private fun chosen(choice: MenuChoice) {
        if (active !== this) return
        when (choice) {
            MenuChoice.WRITE -> openPad()
            MenuChoice.TALK -> setWriting(false)
            MenuChoice.STOP -> {
                log("stop_button", "ok")
                halt()
            }
            MenuChoice.PAUSE -> setPaused(true)
            MenuChoice.RESUME -> setPaused(false)
            MenuChoice.MUTE, MenuChoice.UNMUTE -> {
                setMicrophoneMuted(choice == MenuChoice.MUTE)
                controls?.announce(getString(if (choice == MenuChoice.MUTE) R.string.muted_now else R.string.unmuted_now))
            }
            MenuChoice.ERASE -> controls?.erase()
            MenuChoice.SHOW -> letSee()
            MenuChoice.TEACH -> setTeaching(true)
            MenuChoice.HELP -> setTeaching(false)
            MenuChoice.END -> end()
        }
    }

    /** What was asked for ends here. The session goes on and waits for the next words. */
    private fun halt() {
        // First, so that the model hears of the button and not of a refusal.
        peer?.quit()
        lesson?.clear()
        steps?.stop()
        confirm?.close()
        interruptInput()
        controls?.announce(getString(R.string.stopped_now))
    }

    /** The user writes, and the microphone and the voice stay off until they want to speak again. */
    @Volatile internal var writing = false
        private set
    /** The box to write in has the focus, so no app has it. The page under it still counts as the page, and as while the
     * menu is open nothing is seen, heard, pressed or typed. */
    @Volatile internal var covered = false
        private set
    private var pad: WritePad? = null
    private var draft = ""
    /** What the assistant said last to somebody who reads. */
    private var said = ""
    private var menuNext = false
    private fun listen() = microphone?.pause(paused || shut || covered)

    /** True when the box is open now. */
    private fun openPad(): Boolean {
        if (active !== this || !joined || paused || shut || covered) return false
        // Whoever writes something new does not press yes.
        confirm?.close()
        observe()
        covered = true
        hold()
        listen()
        peer?.hush(true)
        val board = pad ?: SkydiveWrite(ax, Desk()) { controls?.menu?.passed(it) }.also { pad = it }
        try {
            board.open(WritePad.Page(said, draft, talks = writing && microphone != null,
                stops = peer?.acting == true || controls?.thinks == true, first = !writing))
        } catch (e: RuntimeException) {
            // A page of its own could stand in for the box here. See WritePad.
            Log.w("Joyride", "Could not open the box to write in: " + e.javaClass.simpleName)
            log("write_keyboard", "failed")
            uncover(0)
            controls?.announce(getString(R.string.write_failed))
            return false
        }
        return true
    }
    private inner class Desk : WritePad.Desk {
        override fun send(text: String): String? {
            if (active !== this@SkydiveForeground || !covered || shut || paused) return getString(R.string.write_failed)
            // Before anything leaves the phone, and whatever is chosen for private pages.
            if (PrivateWords.typed(text) != null) {
                log("wrote", "private")
                return getString(R.string.write_private)
            }
            log("wrote", "ok")
            setWriting(true)
            controls?.answered()
            said = ""
            // The model has to be told before the box lets go of what it asked for.
            peer?.letter(text)
            pad?.close()
            draft = ""
            return null
        }
        override fun talk() {
            pad?.close()
            setWriting(false)
        }
        override fun stop() = chosen(MenuChoice.STOP)
        override fun menu() {
            menuNext = true
            pad?.close()
        }
        override fun typing() { peer?.typing() }
        override fun keyboard(found: Boolean) = log("write_keyboard", if (found) "ok" else "not_found")
        override fun closed(draft: String) {
            this@SkydiveForeground.draft = draft
            uncover()
        }
    }
    /** The box is gone. The app under it gets the focus back a moment later, and only then everything goes on. */
    private fun uncover(tries: Int = UNCOVER_TRIES) {
        if (active !== this || !covered) return
        if (tries > 0 && runCatching { ax.target() }.getOrNull() == null) {
            main.postDelayed({ uncover(tries - 1) }, UNCOVER_MS)
            return
        }
        if (menuNext) controls?.menu?.show()
        menuNext = false
        covered = false
        peer?.hush(writing)
        listen()
        observe()
        hold()
    }
    internal fun setWriting(value: Boolean) {
        if (active !== this || writing == value) return
        writing = value
        log(if (value) "write_on" else "write_off", "ok")
        microphone?.mute(value)
        peer?.write(value)
        if (value) return
        controls?.answered()
        controls?.announce(getString(R.string.unmuted_now))
    }
    /** What the assistant says to somebody who reads. `asks`: it is their turn. */
    fun answer(text: String, asks: Boolean) {
        if (active !== this || !writing) return
        said = text
        pad?.answered(text)
        controls?.answer(text, if (asks) getString(R.string.write_reply) else null)
    }

    /** Keeps, changes or forgets one of the user's ways. Only their own press on this phone does it. */
    private fun changeWay(params: JSONObject, done: (JSONObject) -> Unit) {
        val settings = GeminiKey(this)
        val action = params.optString("action")
        val old = params.optString("old")
        fun answer(code: String) = done(JSONObject().put("code", code).put("ways", org.json.JSONArray(settings.ways)))
        val (result, next) = Ways.change(settings.ways, action, params.optString("text"), old)
        if (result != Ways.Result.OK) return answer(result.name.lowercase())
        val panel = confirm ?: return answer("failed")
        val line = if (action == "remove") "“$old”" else "“${if (action == "add") next.last() else next[settings.ways.indexOf(old)]}”"
        val (title, yes) = when (action) {
            "add" -> R.string.way_add to R.string.way_add_yes
            "change" -> R.string.way_change to R.string.way_change_yes
            else -> R.string.way_remove to R.string.way_remove_yes
        }
        cue("asking")
        panel.ask(getString(title), line + (if (action == "remove") "" else "\n" + getString(R.string.way_detail)), yes, R.string.way_no) { kept ->
            cue("thinking")
            if (active !== this) return@ask
            if (kept) settings.ways = next
            answer(if (kept) "ok" else "declined")
        }
    }

    /** Learning mode. While it is on, nothing in here may press, type, open or switch anything. See `dispatch` and `direct`. */
    @Volatile internal var teaching = false
        private set
    private var lesson: SkydiveLesson? = null
    internal fun setTeaching(value: Boolean) {
        if (active !== this || teaching == value) return
        teaching = value
        GeminiKey(this).teach = value
        log(if (value) "teach_on" else "teach_off", "ok")
        // First, so that the model hears of the mode and not of a refusal.
        peer?.learn(value)
        steps?.stop()
        confirm?.close()
        lesson?.clear()
        gesture?.cancel()
        controls?.teaching = value
        controls?.announce(getString(if (value) R.string.teach_on else R.string.teach_off))
        MainActivity.update()
    }
    private inner class Classroom : SkydiveLesson.Stage {
        override val screen get() = this@SkydiveForeground.screen
        override fun target(): SkydiveWindows.Target? { observe(); return target }
        override fun mark(mark: SkydiveLesson.Mark?) {
            val box = Rect()
            // The keyboard, or else the bar with the buttons of the phone.
            val keyboard = runCatching { ax.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.getBoundsInScreen(box) }.getOrNull()
            val bar = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom
            controls?.mark(mark, if (keyboard != null && !box.isEmpty) box.top else screen.height() - bar)
        }
        override fun say(words: String) = getString(R.string.teach_here, words)
        override fun nudge() { controls?.nudge() }
        override fun report(deed: LessonWatch.Deed, loose: Boolean) {
            if (deed == LessonWatch.Deed.PRESSED || deed == LessonWatch.Deed.SCROLLED) cue("done")
            // The next place takes the assistant a few seconds. Silence would look like the end of the lesson.
            when (deed) {
                LessonWatch.Deed.BESIDE -> Unit
                LessonWatch.Deed.OTHER -> controls?.announce(getString(R.string.teach_other))
                else -> if (!loose) controls?.waiting(getString(R.string.teach_next))
            }
            peer?.lesson(deed.name.lowercase())
        }
    }
    private fun hands() = steps ?: SkydiveSteps(ax, main, Hands()).also { steps = it }
    private fun teach(name: String, params: JSONObject, done: (JSONObject) -> Unit) {
        val board = lesson ?: SkydiveLesson(ax, main, hands(), Classroom()).also { lesson = it }
        when (name) {
            "teach_point" -> board.show(params) { if (active === this) done(it) }
            "teach_await" -> board.await(done)
            else -> { board.nudge(); done(JSONObject().put("code", "ok")) }
        }
    }
    /** True for an event that matters only to somebody who learns. */
    fun heard(event: android.view.accessibility.AccessibilityEvent) = active === this && lesson?.heard(event) == true

    /** The total time of the session goes on during a pause. Only the end for silence waits. */
    internal fun setPaused(value: Boolean) {
        if (active !== this || !joined || paused == value) return
        paused = value
        log(if (value) "session_pause" else "session_resume", "ok")
        // First, so that the model hears of a pause and not of a refusal.
        peer?.hold(menuOpen, value)
        if (value) {
            lesson?.clear()
            steps?.stop()
            confirm?.close()
            pad?.close()
        }
        listen()
        interruptInput()
        controls?.rest(value || shut)
        controls?.announce(getString(if (value) R.string.paused_now else R.string.resumed_now))
        saveUsage()
    }

    private val usageLog by lazy { UsageLog(this) }
    private fun saveUsage(last: Boolean = false) { peer?.usage?.take(last)?.let(usageLog::add) }
    private val watchUsage = object : Runnable {
        override fun run() {
            if (active !== this@SkydiveForeground) return
            saveUsage()
            main.postDelayed(this, USAGE_MS)
        }
    }

    internal fun ownParts() = controls?.own?.recent().orEmpty()

    /** A text field has the focus, so a thin line in it may only be its blinking cursor. */
    @Volatile internal var editing = false
        private set

    private val record by lazy { ActionLog(this) }
    internal fun log(name: String, code: String, ms: Long = 0) = record.add(name, code, ms)

    private var commands: SkydiveDirect? = null
    /** A command that Android runs by itself. The rules for a screen that must not be touched hold here too. */
    fun direct(name: String, params: JSONObject, tries: Int = if (params.optBoolean("after")) 2 * DIRECT_TRIES else DIRECT_TRIES, done: (JSONObject) -> Unit) {
        fun refuse(code: String) = done(JSONObject().put("code", code))
        if (name == "stop_steps") {
            steps?.stop()
            // A question about a step that will not come needs no answer.
            if (asking) confirm?.close()
            return refuse("ok")
        }
        if (name == "start_learning") {
            setTeaching(true)
            return refuse("ok")
        }
        // Whatever the model or its engine asks for, a learner's phone is touched by nobody else.
        if (teaching && !name.startsWith("teach_") && name != "ways_change") return refuse("teaching")
        if (paused) return refuse("stopped")
        if (active !== this || confirm?.open == true) return refuse("refused")
        if (menuOpen) { main.postDelayed({ direct(name, params, tries, done) }, MENU_POLL_MS); return }
        if (name == "ways_change") return if (shut) refuse("private") else changeWay(params) { if (active === this) done(it) }
        observe()
        if (target == null) {
            // While one page replaces another there is no window to read for a moment. A protected page stays.
            if (tries > 0) main.postDelayed({ direct(name, params, tries - 1, done) }, 200) else refuse("protected")
            return
        }
        controls?.dismissGreeting()
        if (name.startsWith("teach_")) return teach(name, params, done)
        if (name.startsWith("step_")) return hands().run(name, params) { if (active === this) done(it) }
        (commands ?: SkydiveDirect(ax, main).also { commands = it }).run(name, params) { if (active === this) done(it) }
    }

    private var steps: SkydiveSteps? = null
    private var asking = false
    /** What a step may do. Each part keeps the checks that the same action of the pointer or the keyboard has. */
    private inner class Hands : SkydiveSteps.Phone {
        override fun target(): SkydiveWindows.Target? { observe(); return target }
        override val screen get() = this@SkydiveForeground.screen
        override val busy get() = confirm?.open == true
        override val held get() = menuOpen
        override fun secret(target: SkydiveWindows.Target, text: String, replaces: Boolean) = SkydiveEditor.secret(ax, target, text, replaces)
        override fun press(x: Int, y: Int, done: (Boolean) -> Unit) = gesture?.apply("click", JSONObject().put("x", x).put("y", y),
            screen.width(), screen.height(), done) ?: done(false)
        override fun ask(label: String, done: (String) -> Unit) {
            asking = true
            this@SkydiveForeground.ask(label, { asking = false; done(it) }) { asking = false; done("ok") }
        }
        override fun open(name: String) = openApp(name)
        override fun edit(target: SkydiveWindows.Target, key: String?, text: String?, selected: Boolean) = SkydiveEditor.apply(ax, target,
            JSONObject().put("key", key).put("require_selection", selected), text)
        override val sendsMessage get() = sendsMessage()
        override val sendLabel get() = getString(R.string.confirm_send)
    }

    /** The model did too much, or failed too often, for one request. */
    fun limited(kind: String) {
        if (active !== this) return
        notice = getString(if (kind == "actions") R.string.limit_actions else R.string.limit_failures)
        showNotice()
    }

    /** A usage limit ran out and another model took over. */
    fun switched(model: String, talking: Boolean) {
        if (active !== this) return
        // The question belonged to the model that is gone.
        confirm?.close()
        gesture?.cancel()
        cue("idle")
        val words = getString(if (talking) R.string.model_switched_again else R.string.model_switched, model)
        notice = words
        if (talking) showNotice() else {
            main.removeCallbacks(deadline)
            main.postDelayed(deadline, handshake.toLong())
        }
        log("model_switch", "ok")
        Log.i("Joyride", "Usage limit reached. Now using $model")
    }
    // A new window clears the messages on the screen, but this one has to be read.
    private var notice: String? = null
    private val noticeRead = Runnable { notice = null }
    private fun showNotice() {
        controls?.announce(notice ?: return)
        main.removeCallbacks(noticeRead)
        main.postDelayed(noticeRead, NOTICE_MS)
    }

    private val watchQuiet = object : Runnable {
        override fun run() {
            if (active !== this@SkydiveForeground) return
            if (peer?.unused(waiting = confirm?.open == true) == true)
                return end(getString(R.string.end_quiet, getString(peer!!.quietWords)), timedOut = true, cause = "quiet")
            main.postDelayed(this, 1000)
        }
    }

    private var slowness = SlowAnswer.Sign.NONE
    /** Only words on the screen, because a voice of its own would talk into the answer. */
    private val watchSlow = object : Runnable {
        override fun run() {
            if (active !== this@SkydiveForeground) return
            val sign = peer?.slowness(asks = menuOpen || confirm?.open == true || controls?.explains == true) ?: SlowAnswer.Sign.NONE
            if (sign != slowness) {
                slowness = sign
                controls?.slow(if (sign == SlowAnswer.Sign.WAIT) getString(R.string.slow_wait) else null)
                if (sign == SlowAnswer.Sign.AGAIN) {
                    controls?.announce(getString(R.string.slow_again))
                    // Whoever is asked to say it again need not call again.
                    if (!asleep) peer?.wake()
                }
                if (sign != SlowAnswer.Sign.NONE) log("slow_answer", if (sign == SlowAnswer.Sign.WAIT) "wait" else "again")
            }
            main.postDelayed(this, SLOW_POLL_MS)
        }
    }

    fun connected(voice: Boolean) {
        if (active !== this) return
        main.removeCallbacks(deadline)
        joined = true
        controls?.connected(voice)
        microphone?.connect() ?: MainActivity.update(getString(if (voice) R.string.writing_ready else R.string.working))
        observe()
        showNotice()
        main.postDelayed(watchQuiet, 1000)
        main.postDelayed(watchSlow, SLOW_POLL_MS)
        main.postDelayed(watchUsage, USAGE_MS)
        if (writing) openPad()
        Log.i("Joyride", "Connected in ${SystemClock.elapsedRealtime()-start} ms")
    }

    internal fun setMicrophoneMuted(value: Boolean) {
        if (active !== this) return
        if (!value && writing) return setWriting(false)
        microphone?.mute(value)
        // Whoever turns it on wants to speak.
        if (!value) peer?.wake()
    }

    private fun captureSize() = GeminiScreen.captureSize(screen.width(), screen.height())

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::screen.isInitialized) observe()
    }

    /** The swallow answers with a small motion where a voice is not needed. */
    fun cue(kind: String) {
        if (active === this) controls?.cue(kind)
    }

    fun observe(force: Boolean = false) {
        // The box has the focus now. The app under it did not go away.
        if (active !== this || covered) return
        val bounds = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val resized = bounds != screen
        val seen = runCatching { ax.target() }.getOrNull()
        // A bank app is known by its name at once. The rest is read from the page before a picture of it leaves.
        if (seen != null && !shut && guard.closed(seen.app)) return shielded(PrivacyGuard.Found(PrivateWords.Kind.APP, seen.app))
        val next = if (shut) null else seen
        if (!resized && target == next && !force) return
        if (resized) {
            // The gesture mapper shares this Rect. Invalidate old coordinates even
            // when the same app and focused view survive rotation.
            screen.set(bounds)
            w = 0
            h = 0
            peer?.resize(captureSize())
        }
        // The swallow stays, asleep, so that its menu is still there.
        controls?.targetChanged(next != null || shut && seen != null)
        if (peer != null && main.hasCallbacks(noticeRead)) notice?.let { controls?.announce(it) }
        target = next
        lesson?.observe(next)
        editing = next?.editor != null || next?.input != null
        interruptInput()
    }

    /** The user touches the screen, which Android only tells while a screen reader is on. */
    fun touched() {
        steps?.stop()
        interruptInput()
    }

    fun interruptInput() {
        generation = if (target == null || paused || shut) -1L else ++serial
        gesture?.cancel()
        peer?.interrupt()
    }

    fun frame(epoch: Long, stamp: Long, width: Int, height: Int): Boolean {
        if (active !== this || epoch != pictures || epoch < 0) return false
        // The capture thread can still have a picture from the previous orientation queued.
        if ((width > height) != (screen.width() > screen.height())) return false
        if (w != 0 && (w != width || h != height)) {
            end(getString(R.string.end_screen), cause = "screen")
            return false
        }
        w = width
        h = height
        if (stamp - secondStart >= 1000) {
            secondStart = stamp
            inSecond = 0
        }
        peak = maxOf(peak, ++inSecond)
        if (++count == 1) Log.i("Joyride", "First picture ${w}x$h in ${SystemClock.elapsedRealtime()-start} ms")
        return true
    }

    fun dispatch(method: String, p: JSONObject, done: (Boolean) -> Unit) {
        if (active !== this) return done(false)
        // Nothing the model asks for may touch the phone while the user is deciding.
        if (confirm?.open == true) return done(false)
        if (method == "drag" && p.optString("phase") == "cancel") {
            gesture?.cancel(p.optLong("gesture_id", -1))
            return done(true)
        }
        if (paused) return done(false)
        // Words and lines over the screen are all that a learner gets from here.
        if (teaching && method != "skydive_label" && method != "skydive_ink" && method != "skydive_cursor") return done(false)
        if (menuOpen) { main.postDelayed({ dispatch(method, p, done) }, MENU_POLL_MS); return }
        observe()
        val window = target ?: return done(false)
        if (method == "type_text" && SkydiveEditor.secret(ax, window, p.getString("text"))) {
            peer?.secret()
            return done(false)
        }
        if (p.optLong("input_window", -1) != generation || w == 0) return done(false)
        // Shortcuts and typing can start an action without moving the pointer.
        if (method == "press_key" || method == "type_text") controls?.dismissGreeting()
        try {
            when (method) {
                "skydive_label" -> done(controls?.announce(p.getString("text")) == true)
                "skydive_ink" -> done(controls?.draw(p, w, h) == true)
                "type_text" -> done(SkydiveEditor.apply(ax, window, p, p.getString("text")))
                "open_app" -> done(openApp(p.getString("name")) != null)
                "press_key" -> done(when (p.getString("key").lowercase()) {
                    "global_home" -> ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    "back","esc","escape","browser_back","browserback","alt+left" ->
                        ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "spotlight" -> {
                        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                        val pkg = home?.activityInfo?.packageName ?: return done(false)
                        ax.startActivity(Intent(Intent.ACTION_ALL_APPS).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        true
                    }
                    "enter", "return" -> if (sendsMessage()) return ask(getString(R.string.confirm_send), { done(false) }) {
                        done(target?.let { SkydiveEditor.apply(ax, it, p, null) } == true)
                    } else SkydiveEditor.apply(ax, window, p, null)
                    else -> SkydiveEditor.apply(ax, window, p, null)
                })
                "click" -> {
                    val label = labelAt(p)
                    val risky = RiskGuard.risky(label) || RiskGuard.agrees(label) && RiskGuard.warns(ax.windows, window.id)
                    // Holding counts too. A button without a menu of its own is pressed when the finger leaves it.
                    if (risky) ask(label, { done(false) }) {
                        // Press only the same control. The screen can change while the user reads.
                        if (w != 0 && labelAt(p) == label) gesture!!.apply(method, p, w, h, done) else done(false)
                    } else gesture!!.apply(method, p, w, h, done)
                }
                else -> gesture!!.apply(method, p, w, h, done)
            }
        } catch (_: Exception) { done(false) }
    }

    private fun labelAt(p: JSONObject) = RiskGuard.labelAt(ax.windows,
        p.getInt("x") * screen.width() / w, p.getInt("y") * screen.height() / h)

    private fun sendsMessage(): Boolean {
        val options = ax.inputMethod?.currentInputEditorInfo?.imeOptions ?: return false
        return options and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEND &&
            options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0
    }

    /** `refused` gets "declined" or "changed". */
    private fun ask(label: String, refused: (String) -> Unit, proceed: () -> Unit) {
        val panel = confirm ?: return refused("changed")
        val before = target
        cue("asking")
        panel.ask(label) { yes ->
            cue("thinking")
            if (!yes) peer?.declined()
            try {
                val same = active === this && before != null && ax.target()?.let { it.id == before.id && it.app == before.app } == true
                if (!yes) refused("declined") else if (same) proceed() else refused("changed")
            } catch (_: Exception) { refused("changed") }
        }
    }

    /** The package of the app that is starting, or null. */
    private fun openApp(name: String): String? {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0).filter { it.activityInfo.packageName != packageName }
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
        val chosen = AppMatch.pick(name, apps) ?: return null
        ax.startActivity((packageManager.getLaunchIntentForPackage(chosen) ?: return null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return chosen
    }

    /** `cause` is one plain word for the log on this phone. */
    fun end(reason: String? = null, timedOut: Boolean = false, keyRejected: Boolean = false, cause: String = "user") {
        if (active !== this) return
        log("session_end", cause, SystemClock.elapsedRealtime() - start)
        current.value = null
        ax.clearBinding()
        ax.hearKeys(false)
        generation = -1
        main.removeCallbacksAndMessages(null)
        gesture?.cancel()
        unregisterReceiver(locked)
        lesson?.close()
        steps?.close()
        confirm?.close()
        pad?.close()
        saveUsage(last = true)
        peer?.close()
        val pillShown = try {
            timedOut && reason != null && controls?.showEndPill(reason) == true
        } catch (e: RuntimeException) {
            Log.w("Joyride", "Could not show timeout message", e)
            false
        }
        if (!pillShown) controls?.close()
        StartWidget.refresh(this)
        if (reason == null && count > 0) StartWidget.sessionCompleted(this)
        if (keyRejected) {
            MainActivity.keyRejected(reason.orEmpty())
            // We sent the user home for startup. Don't interrupt another app
            // if they moved on while waiting for the server.
            runCatching {
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val launcher = packageManager.resolveActivity(home, 0)?.activityInfo?.packageName
                if (launcher != null && ax.target()?.app == launcher) {
                    ax.startActivity(Intent(ax, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }.onFailure { Log.w("Joyride", "Could not return to the app") }
        } else MainActivity.update(reason.orEmpty())
        val message = reason ?: "Session ended"
        if (reason != null && !pillShown && !keyRejected) Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()
        Log.i("Joyride", "$message · $count usable frames · peak $peak in one second")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() { end(); super.onDestroy() }
}
