package inc.`fun`.joyride.skydive

import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import kotlin.math.roundToInt

/** Runs the commands of direct.mjs through Android itself, without pressing anything on the screen.
 * None of them needs a permission that Android asks the user about. The arguments were checked once in
 * direct.mjs and are checked again here, because they decide what leaves this app. */
internal class SkydiveDirect(private val context: Context, private val main: Handler) {
    /** `code` is one of the words that directAnswer in direct.mjs knows. */
    fun run(name: String, p: JSONObject, done: (JSONObject) -> Unit) {
        fun answer(code: String, more: JSONObject.() -> Unit = {}) = done(JSONObject().put("code", code).apply(more))
        try {
            when (name) {
                "set_flashlight" -> answer(light(p.getBoolean("on")))
                "change_volume" -> volume(p, ::answer)
                "set_alarm" -> alarm(p, ::answer)
                "set_timer" -> {
                    val seconds = p.getInt("seconds")
                    require(seconds in 1..86_400)
                    open(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true).label(p))
                    // Android gives no way to look at a timer of the clock app.
                    answer("ok") { put("confirmed", false) }
                }
                "open_camera" -> {
                    open(Intent(if (p.optString("mode") == "video") MediaStore.INTENT_ACTION_VIDEO_CAMERA
                        else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
                    answer("ok")
                }
                "open_connection_settings" -> {
                    open(Intent(when (p.getString("page")) {
                        "wifi" -> Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        else -> return answer("invalid")
                    }))
                    answer("ok")
                }
                "open_dialer" -> {
                    val number = DirectRules.phoneNumber(p.getString("number")) ?: return answer("invalid")
                    open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
                    answer("ok")
                }
                "open_directions" -> directions(p, ::answer)
                "control_media" -> media(p.getString("action"), ::answer)
                else -> answer("unsupported")
            }
        } catch (_: ActivityNotFoundException) { answer("unsupported")
        } catch (_: SecurityException) { answer("refused")
        } catch (_: Exception) { answer("failed") }
    }

    private fun open(intent: Intent) = context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    private fun Intent.label(p: JSONObject) = apply {
        p.optString("label").take(60).takeIf { it.isNotBlank() }?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
    }

    private fun light(on: Boolean): String {
        val cameras = context.getSystemService(CameraManager::class.java)!!
        val id = cameras.cameraIdList.map { it to cameras.getCameraCharacteristics(it) }
            .filter { it.second.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            .maxByOrNull { it.second.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            ?.first ?: return "unsupported"
        return try {
            cameras.setTorchMode(id, on)
            "ok"
        } catch (e: CameraAccessException) {
            if (e.reason == CameraAccessException.CAMERA_IN_USE || e.reason == CameraAccessException.MAX_CAMERAS_IN_USE) "busy" else "failed"
        }
    }

    private fun volume(p: JSONObject, answer: (String, JSONObject.() -> Unit) -> Unit) {
        val audio = context.getSystemService(AudioManager::class.java)!!
        val stream = when (p.optString("target", "media")) {
            "media" -> AudioManager.STREAM_MUSIC
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            // Over Bluetooth the voice plays like music, and so does its volume.
            "voice" -> if (audio.mode == AudioManager.MODE_IN_COMMUNICATION) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC
            else -> return answer("invalid") {}
        }
        if (audio.isVolumeFixed) return answer("unsupported") {}
        val action = p.getString("action")
        val low = audio.getStreamMinVolume(stream)
        val high = audio.getStreamMaxVolume(stream)
        val next = DirectRules.volume(action, p.optInt("percent", -1), audio.getStreamVolume(stream), low, high)
            ?: return answer("invalid") {}
        when (action) {
            "mute" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            "unmute" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            else -> audio.setStreamVolume(stream, next, AudioManager.FLAG_SHOW_UI)
        }
        val now = audio.getStreamVolume(stream)
        // Headphone protection or a Do Not Disturb rule can keep the old level without an error.
        if (action in listOf("up", "down", "set") && now != next) return answer("refused") {}
        answer("ok") { put("percent", (now * 100f / high).roundToInt()) }
    }

    private fun alarm(p: JSONObject, answer: (String, JSONObject.() -> Unit) -> Unit) {
        val hour = p.getInt("hour")
        val minute = p.getInt("minute")
        require(hour in 0..23 && minute in 0..59)
        val list = p.optJSONArray("days")
        val days = (0 until (list?.length() ?: 0)).mapNotNull { DirectRules.DAYS[list!!.getString(it)] }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true).label(p)
        if (days.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        open(intent)
        // Android shows only the very next alarm of the phone, so a later one stays unconfirmed.
        val wanted = DirectRules.nextTime(hour, minute, days, System.currentTimeMillis())
        main.postDelayed({
            val next = context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime
            answer("ok") { put("confirmed", next != null && next / 60_000 == wanted / 60_000) }
        }, ALARM_MS)
    }

    private fun directions(p: JSONObject, answer: (String, JSONObject.() -> Unit) -> Unit) {
        val place = p.getString("destination").trim().take(200)
        require(place.isNotEmpty())
        for (map in DirectRules.maps(p.optString("app"), place, p.optString("travel"), context.packageName)) {
            try {
                open(Intent(Intent.ACTION_VIEW, Uri.parse(map.address)).apply { map.app?.let(::setPackage) })
                return answer("ok") { put("shows", if (map.route) "route" else "place") }
            } catch (_: ActivityNotFoundException) { }
        }
        answer("unsupported") {}
    }

    private fun media(action: String, answer: (String, JSONObject.() -> Unit) -> Unit) {
        val audio = context.getSystemService(AudioManager::class.java)!!
        val play = when (action) { "play" -> true; "pause" -> false; else -> return answer("invalid") {} }
        val key = if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
        // The assistant's own voice can count as music too.
        fun playing() = audio.isMusicActive && (!VoiceOutput.asMusic || audio.activePlaybackConfigurations.count {
            it.audioAttributes.usage in listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN) } > 1)
        if (play == playing()) return answer("ok") {}
        for (press in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(press, key))
        // A player that has to wake up first can take a few seconds.
        var tries = 0
        fun look() {
            if (playing() == play) answer("ok") {}
            else if (++tries >= MEDIA_TRIES) answer(if (play) "nothing" else "failed") {}
            else main.postDelayed(::look, 250)
        }
        main.postDelayed(::look, 250)
    }

    private companion object {
        const val ALARM_MS = 1200L
        const val MEDIA_TRIES = 12
    }
}

/** The parts that need no phone, so that they can be tested. */
internal object DirectRules {
    val DAYS = mapOf("mon" to Calendar.MONDAY, "tue" to Calendar.TUESDAY, "wed" to Calendar.WEDNESDAY, "thu" to Calendar.THURSDAY,
        "fri" to Calendar.FRIDAY, "sat" to Calendar.SATURDAY, "sun" to Calendar.SUNDAY)

    /** Digits and one leading +. Codes with * or # can run by themselves on some phones, so they are refused. */
    fun phoneNumber(text: String): String? {
        val number = text.filterNot { it.isWhitespace() || it in "-.()" }
        return number.takeIf { Regex("\\+?[0-9]{3,20}").matches(it) }
    }

    /** The next step of a volume, or null when the request makes no sense. */
    fun volume(action: String, percent: Int, now: Int, low: Int, high: Int): Int? {
        // Phones have between 7 and 150 steps. One press should be heard on each of them.
        val step = maxOf(1, (high * .15f).roundToInt())
        return when (action) {
            "up" -> now + step
            "down" -> now - step
            "set" -> if (percent in 0..100) (high * percent / 100f).roundToInt() else return null
            "mute", "unmute" -> now
            else -> return null
        }.coerceIn(low, high)
    }

    fun nextTime(hour: Int, minute: Int, days: List<Int>, now: Long): Long {
        val time = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        while (time.timeInMillis <= now || days.isNotEmpty() && time.get(Calendar.DAY_OF_WEEK) !in days) time.add(Calendar.DAY_OF_MONTH, 1)
        return time.timeInMillis
    }

    class Map(val app: String?, val address: String, val route: Boolean)
    /** Korean maps draw a route only between coordinates, so they open at the place. The first installed one is used. */
    fun maps(app: String, place: String, travel: String, caller: String): List<Map> {
        val q = URLEncoder.encode(place, "UTF-8").replace("+", "%20")
        val way = mapOf("transit" to "transit", "walk" to "walking", "car" to "driving")[travel]
        val naver = Map("com.nhn.android.nmap", "nmap://search?query=$q&appname=$caller", false)
        val kakao = Map("net.daum.android.map", "kakaomap://search?q=$q", false)
        val google = Map("com.google.android.apps.maps", "https://www.google.com/maps/dir/?api=1&destination=$q" +
            (way?.let { "&travelmode=$it" } ?: ""), true)
        val any = Map(null, "geo:0,0?q=$q", false)
        return when (app) {
            "naver" -> listOf(naver)
            "kakao" -> listOf(kakao)
            "google" -> listOf(google)
            else -> listOf(naver, kakao, google, any)
        }
    }
}
