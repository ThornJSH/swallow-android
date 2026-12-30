package inc.`fun`.joyride

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.security.Key
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

/** The user's own API key, encrypted with a key that never leaves this phone, and the session settings. */
class GeminiKey(context: Context) {
    companion object {
        const val DEFAULT_MODEL = "gemini-3.8-live"
        val MODELS = listOf(DEFAULT_MODEL, "gemini-4-live", "gemini-live-1")
        const val CREATE_URL = "https://aistudio.google.com/apikey"
        /** Google shows what is left of the limits only here. No service tells an app. */
        const val LIMITS_URL = "https://aistudio.google.com/rate-limit"
        private const val API = "https://generativelanguage.googleapis.com/v1beta/models/"
        private val modelName = Regex("[a-z0-9][a-z0-9.\\-]{2,80}")

        /** Accept a pasted key with surrounding space, but nothing that could break a header. */
        fun clean(text: String): String? = text.trim().takeIf { it.length in 20..512 && it.all { c -> c in '!'..'~' } }
        fun cleanModel(text: String): String? = text.trim().removePrefix("models/").takeIf(modelName::matches)
    }

    enum class Check { OK, BAD_KEY, NO_MODEL, LIMITED, OFFLINE, FAILED }

    private val store = context.applicationContext.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val alias = "swallow.gemini"
    val saved get() = store.contains("key")

    var model: String
        get() = store.getString("model", null)?.let(::cleanModel) ?: DEFAULT_MODEL
        set(value) = store.edit().putString("model", value).apply()

    /** Move on to another model of the list when a usage limit runs out. The choice above stays as it is. */
    var switchModels: Boolean
        get() = store.getBoolean("switch_models", true)
        set(value) = store.edit().putBoolean("switch_models", value).apply()
    val spares get() = if (switchModels) MODELS - model else emptyList()

    /** How long nobody may say or do anything before the session ends. Read once, at the start of a session. */
    enum class Quiet(val ms: Long, val words: Int) {
        SHORT(90_000, R.string.quiet_short), THREE(180_000, R.string.quiet_three), FIVE(300_000, R.string.quiet_five),
        OFF(Long.MAX_VALUE, R.string.quiet_off)
    }
    var quiet: Quiet
        get() = Quiet.entries.firstOrNull { it.name == store.getString("quiet", null) } ?: Quiet.SHORT
        set(value) = store.edit().putString("quiet", value.name).apply()

    /** The longest session. There is no endless one, because the screen and sound keep going to Google. */
    enum class Total(val minutes: Int) { TEN(10), THIRTY(30) }
    var total: Total
        get() = Total.entries.firstOrNull { it.name == store.getString("total", null) } ?: Total.TEN
        set(value) = store.edit().putString("total", value.name).apply()

    /** Learning mode: the swallow shows where to press, and the user presses. */
    var teach: Boolean
        get() = store.getBoolean("teach", false)
        set(value) = store.edit().putBoolean("teach", value).apply()

    /** What happens when a bank app or a number of an account, card or person shows. Passwords are always left alone. */
    enum class Privacy(val words: Int) { NEVER(R.string.privacy_never), ASK(R.string.privacy_ask) }
    var privacy: Privacy
        get() = Privacy.entries.firstOrNull { it.name == store.getString("privacy", null) } ?: Privacy.NEVER
        set(value) = store.edit().putString("privacy", value.name).apply()

    /** Apps are recognized by name. What the user ticked or unticked counts more. */
    fun shields(app: String, label: String) = when (app) {
        in store.getStringSet("shield_on", null).orEmpty() -> true
        in store.getStringSet("shield_off", null).orEmpty() -> false
        else -> inc.`fun`.joyride.skydive.PrivateWords.bank(app, label)
    }
    fun shield(app: String, label: String, value: Boolean) {
        val on = store.getStringSet("shield_on", null).orEmpty() - app
        val off = store.getStringSet("shield_off", null).orEmpty() - app
        val usual = inc.`fun`.joyride.skydive.PrivateWords.bank(app, label)
        store.edit().putStringSet("shield_on", if (value && !usual) on + app else on)
            .putStringSet("shield_off", if (!value && usual) off + app else off).apply()
    }

    /** The user's own lines about how they like things done. They go to the model at every start, and nowhere else. */
    var ways: List<String>
        get() = inc.`fun`.joyride.skydive.Ways.read(store.getString("ways", null))
        set(value) = store.edit().putString("ways", inc.`fun`.joyride.skydive.Ways.write(value)).apply()

    /** Listen only after somebody called "제비야" or pressed the swallow. Read once, at the start of a session. */
    var byName: Boolean
        get() = store.getBoolean("by_name", true)
        set(value) = store.edit().putBoolean("by_name", value).apply()

    /** Pause the microphone while the voice plays, for phones where it hears itself. */
    var pauseWhileSpeaking: Boolean
        get() = store.getBoolean("pause_while_speaking", false)
        set(value) = store.edit().putBoolean("pause_while_speaking", value).apply()

    /** When the voice is used. Read once, at the start of a session. */
    enum class Replies { NEEDED, ALWAYS, TEXT }
    var replies: Replies
        get() = Replies.entries.firstOrNull { it.name == store.getString("replies", null) } ?: Replies.NEEDED
        set(value) = store.edit().putString("replies", value.name).apply()

    private fun secret(): Key {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keys.getKey(alias, null) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, PURPOSE_ENCRYPT or PURPOSE_DECRYPT)
                .setBlockModes(BLOCK_MODE_GCM).setEncryptionPaddings(ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun save(key: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        val bytes = cipher.iv + cipher.doFinal(key.toByteArray())
        check(store.edit().putString("key", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
    }

    fun read(): String {
        val bytes = Base64.decode(store.getString("key", null) ?: throw IOException("No key"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    fun forget() {
        store.edit().remove("key").apply()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }

    /** Ask Google whether this key can see this model. Blocking. It sends nothing from the phone. */
    fun check(key: String, model: String): Check {
        val request = URL(API + model).openConnection() as HttpsURLConnection
        try {
            request.instanceFollowRedirects = false
            request.useCaches = false
            request.connectTimeout = 10_000
            request.readTimeout = 15_000
            request.setRequestProperty("x-goog-api-key", key)
            val status = request.responseCode
            if (status == 200) return Check.OK
            val detail = request.errorStream?.use { String(it.readNBytes(8192)) }.orEmpty()
            val reason = runCatching { JSONObject(detail).getJSONObject("error").getString("message") }.getOrDefault("")
            return when (GeminiErrors.category(status, reason)) {
                "key" -> Check.BAD_KEY
                "model" -> Check.NO_MODEL
                "limit", "billing" -> Check.LIMITED
                else -> Check.FAILED
            }
        } catch (_: IOException) {
            return Check.OFFLINE
        } finally { request.disconnect() }
    }
}
