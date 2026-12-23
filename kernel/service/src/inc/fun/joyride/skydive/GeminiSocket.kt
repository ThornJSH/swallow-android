package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.GeminiErrors
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** One Live API connection at a time. The address and header are fixed here. No message can change them. */
internal class GeminiSocket(private val key: String, private val opened: () -> Unit,
    private val message: (String) -> Unit, private val closed: (String) -> Unit) : AutoCloseable {
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).followRedirects(false).build()
    // Late callbacks from a replaced connection carry an old number.
    private val serial = AtomicInteger()
    @Volatile private var current: WebSocket? = null

    fun connect() {
        val id = serial.incrementAndGet()
        current?.close(1000, null)
        val request = Request.Builder().url(URL).header("x-goog-api-key", key).build()
        current = client.newWebSocket(request, object : WebSocketListener() {
            private fun live() = id == serial.get()
            private fun end(category: String) {
                // Report each connection once, even if a failure follows a close.
                if (serial.compareAndSet(id, id + 1)) closed(category)
            }
            override fun onOpen(webSocket: WebSocket, response: Response) { if (live()) opened() }
            override fun onMessage(webSocket: WebSocket, text: String) { if (live()) message(text) }
            // The service sends its JSON in binary frames.
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (live()) message(bytes.utf8()) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                end(GeminiErrors.category(code, reason))
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                end(if (response == null) "" else GeminiErrors.category(response.code, response.message))
            }
        })
    }

    fun send(text: String): Boolean = current?.send(text) == true

    /** Drop live media instead of queueing it behind a slow link. Protocol messages always queue. */
    fun sendMedia(text: String): Boolean {
        val socket = current ?: return false
        return socket.queueSize() < MAX_QUEUE && socket.send(text)
    }

    override fun close() {
        serial.incrementAndGet()
        current?.close(1000, null)
        current = null
        client.dispatcher.executorService.shutdown()
    }

    private companion object {
        const val URL = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val MAX_QUEUE = 512 * 1024L
    }
}
