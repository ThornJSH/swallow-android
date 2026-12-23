package inc.`fun`.joyride.skydive

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioDeviceInfo.*
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Where the voice and the music of another player come out. phone-check.sh connects pretend headsets meanwhile. */
class SoundRouteTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val audio = driver.targetContext.getSystemService(AudioManager::class.java)!!
    private fun name(type: Int?) = when (type) {
        null -> "-"; TYPE_BUILTIN_SPEAKER -> "speaker"; TYPE_BUILTIN_EARPIECE -> "earpiece"
        TYPE_BLUETOOTH_A2DP -> "bt-music"; TYPE_BLUETOOTH_SCO -> "bt-call"; else -> "$type"
    }
    private fun until(what: String, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8000
        while (!check()) {
            if (SystemClock.uptimeMillis() > end) fail("$what. mode ${audio.mode}, call ${name(audio.communicationDevice?.type)}")
            SystemClock.sleep(100)
        }
    }

    @Test fun withoutAHeadsetTheSpeakerIsUsedAndGivenBack() {
        assumeTrue(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in SoundChoice.bluetooth })
        val route = SoundRoute(driver.targetContext, { null }, { _, _ -> }) { _, _ -> }
        until("speaker") { audio.mode == AudioManager.MODE_IN_COMMUNICATION && audio.communicationDevice?.type == TYPE_BUILTIN_SPEAKER }
        route.close()
        until("normal again") { audio.mode == AudioManager.MODE_NORMAL }
    }

    /** Writes down every change for some seconds. `-e way old` does what 0.3.0 did. */
    @Test fun watch() {
        val args = InstrumentationRegistry.getArguments()
        val seconds = args.getString("seconds")?.toInt() ?: 0
        assumeTrue(seconds > 0)
        val old = args.getString("way") == "old"
        val begin = SystemClock.uptimeMillis()
        var before = ""
        val music = Player()
        val voice = VoiceOutput()
        fun look(stage: String) {
            val now = "$stage: mode=${if (audio.mode == AudioManager.MODE_IN_COMMUNICATION) "call" else "${audio.mode}"} " +
                "voice=${name(voice.at?.type)} music=${name(music.at?.type)} " +
                "connected=${audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { name(it.type) }.filter { it.startsWith("bt") }}"
            if (now != before) Log.i("SoundCheck", "%5.1f ".format((SystemClock.uptimeMillis() - begin) / 1000f) + now)
            before = now
        }
        fun stay(stage: String, seconds: Int) = repeat(seconds * 5) {
            if (stage == "during" && it % 5 == 0) voice.play(GeminiMessage.Sound(tone(24000, 1), 24000))
            look(stage)
            SystemClock.sleep(200)
        }
        stay("before", 4)
        // A session also listens. An open microphone must not move the sound either.
        val heard = java.util.concurrent.atomic.AtomicInteger()
        val microphone = VoiceInput(send = { heard.incrementAndGet() }, hold = { false }, failed = { Log.w("SoundCheck", "The microphone stopped") })
        val stop: () -> Unit
        if (old) {
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            val device = audio.communicationDevice?.type
            Log.i("SoundCheck", "Android chose ${name(device)} for the call")
            if (device == null || device == TYPE_BUILTIN_EARPIECE)
                audio.availableCommunicationDevices.firstOrNull { it.type == TYPE_BUILTIN_SPEAKER }?.let(audio::setCommunicationDevice)
            stop = { audio.clearCommunicationDevice(); audio.mode = AudioManager.MODE_NORMAL }
        } else {
            // `-e lost 1` pretends that the voice comes out at the loudspeaker until the last way is tried.
            val lost = args.getString("lost") != null
            val speaker = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).first { it.type == TYPE_BUILTIN_SPEAKER }
            val route = SoundRoute(driver.targetContext, { voice.at?.let { real -> if (lost) speaker else real } },
                { name, word -> Log.i("SoundCheck", "      log: $name $word") }) { pick, device ->
                voice.route(pick, device)
                microphone.use(pick.mic)
            }
            stop = route::close
        }
        microphone.start()
        stay("during", seconds)
        Log.i("SoundCheck", "The microphone gave ${heard.get() / 25} seconds of sound, from ${audio.activeRecordingConfigurations.map { it.audioDevice?.type }}")
        microphone.close()
        voice.close()
        stop()
        stay("after", 6)
        music.close()
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
        assertTrue("the microphone was open all the time", heard.get() > seconds * 20)
    }

    private fun tone(rate: Int, channels: Int) = ByteArray(rate * 2 * channels) { if (it % 2 == 1) ((it / 80) % 8).toByte() else 0 }

    /** Plays the way a music app does. */
    private inner class Player : AutoCloseable {
        private val track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setAudioFormat(AudioFormat.Builder().setSampleRate(44100)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()).build()
        @Volatile private var on = true
        val at: AudioDeviceInfo? get() = track.routedDevice
        private val feeder = Thread {
            val sound = tone(44100, 2)
            track.play()
            while (on) track.write(sound, 0, sound.size)
        }.also { it.start() }
        override fun close() { on = false; feeder.join(3000); track.release() }
    }
}
