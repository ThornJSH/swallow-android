package inc.`fun`.joyride.skydive

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The packaged engine with a pretend server and phone. No key, network, microphone or screen. */
class EngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun aFunctionCallCrossesTheEmbeddedBridge(): Unit = runBlocking {
        val sent = Channel<String>(16)
        val actions = Channel<String>(16)
        val captures = Channel<Long>(16)
        val ready = CompletableDeferred<Unit>()
        val outcome = CompletableDeferred<SkydiveCalls.Outcome>()
        val calls = SkydiveCalls(context, { sent.trySend(it) }, { ready.complete(Unit) }, { outcome.complete(it) },
            { method, _, done -> actions.trySend(method); done(true) }, captureFrame = { captures.trySend(it) })
        fun picture(stamp: Long) = calls.post("frame", JSONObject().put("input_window", 1).put("frame_id", stamp)
            .put("input_video_capture_ntp_ms", stamp).put("width", 640).put("height", 1408))
        try {
            withTimeout(15_000) {
                calls.post("start", JSONObject().put("model", "gemini-3.8-live").put("task", ""))
                calls.post("open")
                assertEquals("models/gemini-3.8-live", JSONObject(sent.receive()).getJSONObject("setup").getString("model"))
                calls.post("event", JSONObject("""{"setupComplete":{}}"""))
                ready.await()
                picture(System.currentTimeMillis())
                delay(700)
                calls.post("event", JSONObject("""{"toolCall":{"functionCalls":[{"id":"1","name":"click","args":{"x":500,"y":500}}]}}"""))
                assertEquals("skydive_cursor", actions.receive())
                assertEquals("click", actions.receive())
                val wait = captures.receive()
                delay(wait + 50)
                picture(System.currentTimeMillis())
                val answer = JSONObject(sent.receive()).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
                assertEquals("ok", answer.getJSONObject("response").getString("result"))
                calls.post("closed", JSONObject().put("category", "limit"))
                assertEquals(SkydiveCalls.Outcome.GEMINI_LIMIT, outcome.await())
            }
        } finally { calls.close() }
    }
}
