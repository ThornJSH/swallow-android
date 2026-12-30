package inc.`fun`.joyride.skydive

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** A single queue owns the JS heap. The peer can only supply data, never source. */
internal class SkydiveCalls(
    context: Context, private val send: (String) -> Unit,
    private val activate: () -> Unit, private val end: (Outcome) -> Unit,
    private val dispatch: (String, JSONObject, (Boolean) -> Unit) -> Unit,
    private val reopen: () -> Unit = {}, private val captureFrame: (Long) -> Unit = {},
    private val speechGate: (String) -> Unit = {}, private val showCue: (String) -> Unit = {},
    private val modelSwitched: (String, Boolean) -> Unit = { _, _ -> },
    private val runDirect: (String, JSONObject, (JSONObject) -> Unit) -> Unit = { _, _, done -> done(JSONObject().put("code", "failed")) },
    private val limitReached: (String) -> Unit = {}, private val showBusy: (Boolean) -> Unit = {},
    private val showAwake: (Boolean) -> Unit = {}, private val showAnswer: (String, Boolean) -> Unit = { _, _ -> }, private val chirp: () -> Unit = {}, private val speaking: () -> Boolean = { false }, private val voiced: () -> Boolean = { false },
    private val logAction: (String, String, Long) -> Unit = { _, _, _ -> },
) : AutoCloseable {
    enum class Outcome { FINISHED, FAILED, GEMINI_KEY, GEMINI_LIMIT, GEMINI_MODEL, GEMINI_BILLING, GEMINI_SPENT, GEMINI_LOOP }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Skydive-protocol") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(worker + SupervisorJob())
    private val main = Handler(Looper.getMainLooper())
    private val alarms = mutableMapOf<Long, Runnable>()
    private var js: QuickJs? = null
    private lateinit var pump: ByteArray
    private var current = ""
    @Volatile private var closed = false

    init {
        scope.launch {
            try {
                val engine = QuickJs.create(worker)
                js = engine
                engine.function("randomUUID") { UUID.randomUUID().toString() }
                engine.function("takeMessage") { current }
                engine.function("activate") { if (!closed) main.post(activate); Unit }
                engine.function("endCall") { args ->
                    val outcome = Outcome.entries.firstOrNull { it.name == args[0] } ?: Outcome.FAILED
                    if (!closed) main.post { end(outcome) }
                    Unit
                }
                engine.function("reopen") { if (!closed) reopen(); Unit }
                engine.function("captureFrame") { args -> if (!closed) captureFrame((args[0] as Number).toLong()); Unit }
                engine.function("speechGate") { if (!closed) speechGate(it[0] as String); Unit }
                engine.function("showCue") { args -> main.post { if (!closed) showCue(args[0] as String) }; Unit }
                engine.function("showBusy") { args -> if (!closed) showBusy(args[0] as Boolean); Unit }
                engine.function("showAwake") { args -> main.post { if (!closed) showAwake(args[0] as Boolean) }; Unit }
                engine.function("showAnswer") { args -> main.post { if (!closed) showAnswer(args[0] as String, args[1] as Boolean) }; Unit }
                engine.function("chirp") { if (!closed) chirp(); Unit }
                engine.function("isSpeaking") { !closed && speaking() }
                engine.function("voiced") { !closed && voiced() }
                engine.function("modelSwitched") { args ->
                    main.post { if (!closed) modelSwitched(args[0] as String, args[1] as Boolean) }
                    Unit
                }
                engine.function("runDirect") { args ->
                    val id = (args[0] as Number).toLong()
                    val name = args[1] as String
                    val params = JSONObject(args[2] as String)
                    main.post { if (!closed) runDirect(name, params) { post("reply", it, id) } }
                    Unit
                }
                engine.function("limitReached") { args -> main.post { if (!closed) limitReached(args[0] as String) }; Unit }
                engine.function("logAction") { args ->
                    logAction(args[0] as String, args[1] as String, (args[2] as Number).toLong())
                    Unit
                }
                engine.function("sendMessage") { if (!closed) send(it[0] as String) }
                engine.function("alarm") { args ->
                    val id = (args[0] as Number).toLong()
                    val task = Runnable { post("alarm", id = id) }
                    alarms[id] = task
                    main.postDelayed(task, (args[1] as Number).toLong())
                    Unit
                }
                engine.function("cancelAlarm") { args ->
                    alarms.remove((args[0] as Number).toLong())?.let { main.removeCallbacks(it) }
                    Unit
                }
                engine.function("dispatch") { args ->
                    val id = (args[0] as Number).toLong()
                    val method = args[1] as String
                    val params = JSONObject(args[2] as String)
                    main.post { if (!closed) dispatch(method, params) { post("reply", it, id) } }
                    Unit
                }
                fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
                // Node imports are supplied by the embedded host in host.mjs.
                val code = listOf("commands", "android", "direct", "teach", "wake", "ways", "prompt", "steps", "gemini", "host").joinToString("\n") { name ->
                    asset("skydive/$name.mjs").lineSequence().filterNot { it.startsWith("import ") }
                        .joinToString("\n") { it.removePrefix("export ") }
                }
                engine.evaluate<Unit>("const timing = " + asset("skydive/timing.json") + ";\n" + code + "\nvoid 0;")
                pump = engine.compile("pump()", "message.js")
            } catch (e: Exception) {
                android.util.Log.e("Joyride", "Protocol initialization failed " + e.javaClass.simpleName)
                main.post { end(Outcome.FAILED) }
            }
        }
    }

    fun post(type: String, value: Any? = null, id: Long = 0) {
        if (closed) return
        scope.launch {
            if (closed) return@launch
            if (type == "alarm") alarms.remove(id)
            current = JSONObject().put("type", type).put("value", value).put("id", id).toString()
            try { js?.evaluate<Unit>(pump) }
            catch (_: Exception) { main.post { end(Outcome.FAILED) } }
            finally { current = "" }
        }
    }

    override fun close() {
        closed = true
        scope.launch {
            alarms.values.forEach { main.removeCallbacks(it) }
            js?.close()
            worker.close()
        }
    }
}
