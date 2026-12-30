package inc.`fun`.joyride.skydive

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import inc.`fun`.joyride.GeminiKey
import inc.`fun`.joyride.R
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Owns one Gemini session: the connection, microphone, speaker and screen pictures. */
internal class GeminiPeer(private val owner: SkydiveForeground, private val task: String,
    private val permission: Intent, private var size: Pair<Int, Int>) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Gemini-session") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(worker + SupervisorJob())
    private val settings = GeminiKey(owner)
    private val voice = task.isEmpty()
    private val replies = settings.replies
    // Text only never plays sound, even if some arrives.
    private val gate = SpeechGate<GeminiMessage.Sound>(replies == GeminiKey.Replies.TEXT) { speaker?.play(it) }
    private val pauseWhileSpeaking = settings.pauseWhileSpeaking
    private var audio: SoundRoute? = null
    @Volatile private var echoes = false
    private var microphone: VoiceInput? = null
    private val slow = SlowAnswer()
    /** Whether the user has to be told that it takes a while. `asks`: the phone itself waits for the user. */
    fun slowness(asks: Boolean) = slow.at(SystemClock.uptimeMillis(), asks || paused || owner.shut || speaker?.speaking == true, acting)
    @Volatile private var speaker: VoiceOutput? = null
    @Volatile private var screen: GeminiScreen? = null
    @Volatile private var socket: GeminiSocket? = null
    @Volatile private var closed = false
    /** Media flows only between setupComplete and the end of that connection. */
    @Volatile private var ready = false

    private val calls = SkydiveCalls(owner, ::send, ::activate, ::outcome, owner::dispatch,
        reopen = { ready = false; scope.launch { if (!closed) socket?.connect() } },
        captureFrame = { delay -> screen?.request(delay) },
        speechGate = { gate.apply(it) }, showCue = owner::cue, modelSwitched = owner::switched,
        runDirect = { name, params, done -> owner.direct(name, params, done = done) }, limitReached = owner::limited,
        showBusy = { if (it) slow.busy(SystemClock.uptimeMillis()) else slow.over() }, logAction = owner::log,
        showAwake = owner::attend, showAnswer = owner::answer, chirp = { speaker?.play(GeminiMessage.Sound(Chirp.pcm, Chirp.RATE, signal = true)) },
        speaking = { speaker?.speaking == true }, voiced = { SystemClock.uptimeMillis() - voicedAt < VOICED_MS })
    /** Whether it only listens after its name. Without a voice there is nobody who could call. */
    private val byName = voice && settings.byName
    @Volatile private var voicedAt = -VOICED_MS
    /** As chosen when the session began. The end message names the same time. */
    val quietChoice = settings.quiet
    private val quiet = QuietEnd(quietChoice.ms, SystemClock.uptimeMillis())
    private val level = VoiceLevel()
    val usage = UsageCount(SystemClock::elapsedRealtime)
    @Volatile private var paused = false
    /** The phone is busy with something the model asked for. */
    val acting get() = quiet.busy

    /** True when nobody has said or done anything for a while. A task without a voice ends by itself. */
    fun unused(waiting: Boolean) = voice && ready &&
        quiet.due(SystemClock.uptimeMillis(), waiting || paused || owner.shut || speaker?.speaking == true,
            least = if (owner.teaching) LEARNER_MS else 0)
    /** Words for the time after which nobody said or did anything. */
    val quietWords get() = if (owner.teaching && quietChoice.ms < LEARNER_MS) GeminiKey.Quiet.THREE.words else quietChoice.words
    private fun active() = quiet.active(SystemClock.uptimeMillis())

    private fun outcome(value: SkydiveCalls.Outcome) = when (value) {
        SkydiveCalls.Outcome.FINISHED -> finish(null, "asked")
        SkydiveCalls.Outcome.FAILED -> finish(text(R.string.end_lost), "lost")
        SkydiveCalls.Outcome.GEMINI_KEY -> finish(text(R.string.key_rejected), "key", keyRejected = true)
        SkydiveCalls.Outcome.GEMINI_LIMIT -> finish(text(R.string.end_limit), "usage")
        SkydiveCalls.Outcome.GEMINI_MODEL -> finish(text(R.string.end_model), "model")
        SkydiveCalls.Outcome.GEMINI_BILLING -> finish(text(R.string.end_billing), "billing")
        SkydiveCalls.Outcome.GEMINI_SPENT -> finish(text(R.string.end_spent), "usage")
        SkydiveCalls.Outcome.GEMINI_LOOP -> finish(text(R.string.end_loop), "loop")
    }
    private fun text(id: Int) = owner.getString(id)
    private fun finish(reason: String?, cause: String, keyRejected: Boolean = false) {
        main.post { if (!closed) owner.end(reason, keyRejected = keyRejected, cause = cause) }
    }
    private fun send(message: String) {
        if (message.startsWith("{\"toolResponse\"")) {
            quiet.acted(SystemClock.uptimeMillis())
        }
        if (!closed && socket?.send(message) != true) Log.w("Joyride", "A message was dropped between connections")
    }

    fun interrupt() = calls.post("interrupt")
    fun declined() = calls.post("declined")
    /** The model wanted to type something private. */
    fun secret() = calls.post("secret")
    /** Something private is on the screen, or no longer. The voice may still say so. */
    fun shut(value: Boolean) {
        active()
        calls.post("shut", value)
    }
    /** The user writes from now on, or speaks again. */
    fun write(value: Boolean) {
        active()
        hush(value)
        calls.post("writing", value)
    }
    /** Something the user wrote. It leaves once what it interrupts has stopped. */
    fun letter(text: String) {
        active()
        hush(true)
        calls.post("letter", text)
    }
    /** Nothing is heard while the user writes. Somebody writes where a voice would disturb. */
    fun hush(value: Boolean) {
        gate.silent = value
        if (value) speaker?.flush()
    }
    /** Somebody is typing, and a session that is used does not end by itself. */
    fun typing() = active()
    fun learn(value: Boolean) {
        active()
        if (value) silence()
        calls.post("learn", value)
    }
    /** What the user did where a place was marked. */
    fun lesson(deed: String) {
        active()
        calls.post("lesson", deed)
    }
    /** The user called by hand. */
    fun wake() {
        active()
        calls.post("wake")
    }
    /** The user stopped the task by hand. */
    fun quit() {
        silence()
        calls.post("quit")
    }
    /** Holds back the next action while the menu is open, and everything while the user paused. */
    fun hold(menu: Boolean, pause: Boolean) {
        if (closed) return
        if (pause != paused) {
            paused = pause
            usage.pause(pause)
            if (pause) silence()
            active()
        }
        calls.post("hold", JSONObject().put("on", menu || pause).put("pause", pause))
    }
    private fun silence() {
        gate.clear()
        speaker?.flush()
    }

    private fun sound(pcm: ByteArray) {
        if (level.heard(pcm)) SystemClock.uptimeMillis().let { voicedAt = it; quiet.voice(it) }
        if (ready && !closed && !paused && !owner.shut && !owner.covered && socket?.sendMedia(GeminiMessage.audio(pcm)) == true) usage.sent(pcm.size)
    }

    fun setRecording(enabled: Boolean, applied: () -> Unit) {
        scope.launch {
            if (closed || !voice || (enabled && (owner.muted != false || paused || owner.shut || owner.covered))) return@launch
            try {
                if (enabled) microphone!!.start()
                else {
                    microphone?.close()
                    if (ready) socket?.send(GeminiMessage.AUDIO_END)
                }
                main.post { if (!closed) applied() }
            } catch (_: Exception) { finish(text(R.string.end_microphone), "microphone") }
        }
    }

    fun start() {
        scope.launch {
            try {
                val connection = GeminiSocket(settings.read(), opened = { calls.post("open") }, message = ::receive,
                    closed = { category ->
                        ready = false
                        quiet.acted(SystemClock.uptimeMillis())
                        calls.post("closed", JSONObject().put("category", category))
                    })
                socket = connection
                calls.post("start", JSONObject().put("model", settings.model).put("task", task)
                    .put("teach", owner.teaching).put("byName", byName)
                    .put("writing", owner.writing).put("ways", JSONArray(settings.ways))
                    .put("spares", JSONArray(settings.spares))
                    .put("replies", replies.name.lowercase()))
                if (closed) connection.close() else connection.connect()
            } catch (e: Exception) {
                // A restored backup or a reset lock screen can make the stored key unreadable.
                Log.w("Joyride", "Could not start: " + e.javaClass.simpleName)
                finish(text(R.string.key_unreadable), "key", keyRejected = true)
            }
        }
    }

    private fun receive(text: String) {
        if (closed) return
        if (text.length > MAX_MESSAGE) return finish(owner.getString(R.string.end_lost), "lost")
        val message = try { GeminiMessage(text) } catch (_: Exception) { return finish(owner.getString(R.string.end_lost), "lost") }
        val now = SystemClock.uptimeMillis()
        if (message.stopped) quiet.acted(now)
        if (message.lively) quiet.active(now)
        if (message.action) quiet.acting(now)
        if (message.interrupted) {
            gate.clear()
            speaker?.flush()
        }
        usage.tokens(message.tokens, message.turnOver)
        for (sound in message.sounds) usage.heard(sound.pcm.size, sound.rate)
        if (message.sounds.isNotEmpty() && !paused) {
            if (gate.waiting) message.markSound()
            gate.accept(message.sounds)
        }
        if (message.event?.has("setupComplete") == true) ready = true
        message.event?.let { calls.post("event", it) }
    }

    fun resize(next: Pair<Int, Int>) {
        scope.launch {
            size = next
            screen?.resize(next)
        }
    }

    private fun activate() {
        if (closed) return
        scope.launch {
            try {
                if (closed) return@launch
                if (replies != GeminiKey.Replies.TEXT) speaker = VoiceOutput()
                if (owner.writing) hush(true)
                microphone = VoiceInput(send = ::sound,
                    hold = { (pauseWhileSpeaking || echoes) && speaker?.speaking == true },
                    failed = { finish(text(R.string.end_microphone), "microphone") })
                audio = SoundRoute(owner, { speaker?.at }, { name, word -> owner.log(name, word) }) { pick, device ->
                    echoes = pick.echoes
                    speaker?.route(pick, device)
                    // On this thread, because it also opens and closes the microphone.
                    scope.launch {
                        try { if (!closed) microphone?.use(pick.mic) }
                        catch (_: Exception) { finish(text(R.string.end_microphone), "microphone") }
                    }
                }
                val capture = GeminiScreen(owner, permission, size, { owner.pictures }, owner::ownParts, { owner.editing },
                    owner.guard, { found -> main.post { if (!closed) owner.shielded(found) } }, ::picture,
                    stopped = { finish(null, "sharing") }, resized = { main.post { if (!closed) owner.observe() } },
                    failed = { finish(text(R.string.end_screen), "screen") })
                screen = capture
                if (closed) return@launch release()
                capture.start()
                active()
                usage.begin()
                main.post { if (!closed) owner.connected(voice) }
            } catch (_: Exception) { finish(text(R.string.end_screen), "screen") }
        }
    }

    // Accept the picture for input before it leaves the phone, so an action can only name one we know.
    private fun picture(jpeg: ByteArray, epoch: Long, stamp: Long, width: Int, height: Int) {
        val message = GeminiMessage.picture(jpeg)
        main.post {
            if (closed) return@post
            if (!ready || !owner.frame(epoch, stamp, width, height)) { screen?.refused(); return@post }
            if (socket?.sendMedia(message) != true) { screen?.refused(); return@post }
            usage.picture()
            calls.post("frame", JSONObject().put("input_window", epoch).put("frame_id", stamp)
                .put("input_video_capture_ntp_ms", stamp).put("width", width).put("height", height))
        }
    }

    private fun release() {
        microphone?.close()
        screen?.close()
        speaker?.close()
        audio?.close()
        audio = null
    }

    override fun close() {
        if (closed) return
        closed = true
        ready = false
        speaker?.flush()
        microphone?.close()
        screen?.close()
        socket?.close()
        calls.close()
        scope.launch {
            release()
            socket?.close()
            worker.close()
        }
    }

    private companion object {
        const val MAX_MESSAGE = 8 * 1024 * 1024
        const val LEARNER_MS = 180_000L
        /** From the end of a voice until its words can be here. */
        const val VOICED_MS = 2500L
    }
}
