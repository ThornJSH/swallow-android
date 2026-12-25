package inc.`fun`.joyride.skydive

import org.json.JSONObject
import java.util.Base64

/** Split one server message into audio for the speaker and small JSON for the protocol engine. */
internal class GeminiMessage(text: String) {
    class Sound(val pcm: ByteArray, val rate: Int)
    val sounds = mutableListOf<Sound>()
    /** The rest of the message, or null when nothing in it needs the protocol engine. */
    var event: JSONObject?
        private set
    val interrupted: Boolean
    /** Somebody said something, or the model started or cancelled an action. */
    val lively: Boolean
    /** Gemini wrote down what somebody said, or acts on it. */
    val understood: Boolean
    /** The model asked for an action and waits for its result. */
    val action: Boolean
    /** What was going on is over, so no result may follow. */
    val stopped: Boolean
    /** What Google counted for this turn so far, thinking included, or 0. */
    val tokens: Long
    val turnOver: Boolean

    init {
        val body = JSONObject(text)
        val content = body.optJSONObject("serverContent")
        val parts = content?.optJSONObject("modelTurn")?.optJSONArray("parts")
        for (i in 0 until (parts?.length() ?: 0)) {
            val data = parts!!.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
            val type = data.optString("mimeType")
            if (!type.startsWith("audio/pcm")) continue
            val pcm = runCatching { Base64.getDecoder().decode(data.optString("data")) }.getOrNull() ?: continue
            if (pcm.isNotEmpty()) sounds.add(Sound(pcm, rate(type)))
        }
        val usage = body.optJSONObject("usageMetadata")
        tokens = maxOf(0L, (usage?.optLong("totalTokenCount") ?: 0) + (usage?.optLong("thoughtsTokenCount") ?: 0))
        turnOver = content?.optBoolean("turnComplete") == true
        interrupted = content?.optBoolean("interrupted") == true
        fun words(name: String) = content?.optJSONObject(name)?.optString("text").orEmpty()
            // A cough or noise is written as a mark such as <noise>.
            .replace(Regex("<[^>]*>"), "").any(Char::isLetterOrDigit)
        action = body.optJSONObject("toolCall") != null
        stopped = interrupted || body.has("toolCallCancellation")
        understood = action || words("inputTranscription")
        lively = action || stopped || (parts?.length() ?: 0) > 0 ||
            words("inputTranscription") || words("outputTranscription")
        content?.remove("modelTurn")
        content?.remove("groundingMetadata")
        if (content != null && content.length() == 0) body.remove("serverContent")
        body.remove("usageMetadata")
        body.remove("voiceActivity")
        event = body.takeIf { it.length() > 0 }
    }

    /** Tell the engine that this message carried sound, which itself never leaves Android. */
    fun markSound() {
        val body = event ?: JSONObject().also { event = it }
        val content = body.optJSONObject("serverContent") ?: JSONObject().also { body.put("serverContent", it) }
        content.put("sound", true)
    }

    companion object {
        fun rate(type: String) = Regex("rate=(\\d{4,6})").find(type)?.groupValues?.get(1)?.toInt()
            ?.takeIf { it in 8000..48000 } ?: 24000

        private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
        fun audio(pcm: ByteArray) =
            """{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000","data":"${encode(pcm)}"}}}"""
        fun picture(jpeg: ByteArray) =
            """{"realtimeInput":{"video":{"mimeType":"image/jpeg","data":"${encode(jpeg)}"}}}"""
        const val AUDIO_END = """{"realtimeInput":{"audioStreamEnd":true}}"""
    }
}
