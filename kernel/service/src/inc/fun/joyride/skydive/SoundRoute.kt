package inc.`fun`.joyride.skydive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioDeviceInfo.*
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log

/** How the microphone is opened. Some phones take the call kind for a call and move all sound to the loudspeaker. */
internal enum class MicKind(val source: Int, val word: String) {
    CALL(MediaRecorder.AudioSource.VOICE_COMMUNICATION, "mic_call"),
    WORDS(MediaRecorder.AudioSource.VOICE_RECOGNITION, "mic_words"),
    PLAIN(MediaRecorder.AudioSource.MIC, "mic_plain")
}

/** Where the voice goes. `echoes` marks a loudspeaker whose sound Android can't remove from the microphone. */
internal data class SoundPick(val type: Int, val call: Boolean, val echoes: Boolean, val mic: MicKind)

/** The choice alone, so that it can be tested without a phone. */
internal object SoundChoice {
    val bluetooth = listOf(TYPE_BLUETOOTH_A2DP, TYPE_BLE_HEADSET, TYPE_HEARING_AID, TYPE_BLE_SPEAKER)
    val wired = listOf(TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES, TYPE_USB_HEADSET, TYPE_USB_DEVICE, TYPE_LINE_ANALOG, TYPE_AUX_LINE)

    /** `outputs` are connected, `calls` can carry a call, `wanted` is the one the user connected last or already listens to.
     * Bluetooth is used the way a music app uses it. A call would drag the music of other apps along, to the phone's
     * loudspeaker or into the poor sound of a call, and many Bluetooth speakers can't take a call at all. */
    fun of(outputs: Collection<Int>, calls: Collection<Int>, wanted: Int? = null): SoundPick? {
        val here = (bluetooth + wired).filter { it in outputs }
        val type = wanted?.takeIf { it in here } ?: here.firstOrNull()
            ?: TYPE_BLUETOOTH_SCO.takeIf { it in calls } ?: TYPE_BUILTIN_SPEAKER.takeIf { it in calls } ?: return null
        val call = type !in bluetooth && type in calls
        // This first way is the one that a real phone with Bluetooth confirmed. The others wait until sound leaks.
        return SoundPick(type, call, !call && type in listOf(TYPE_BLUETOOTH_A2DP, TYPE_BLE_SPEAKER, TYPE_LINE_ANALOG, TYPE_AUX_LINE), MicKind.CALL)
    }

    /** What to try when the phone played the voice somewhere else than asked. Null when nothing is left. */
    fun next(now: SoundPick, calls: Collection<Int>): SoundPick? = when {
        now.call -> null
        now.mic == MicKind.CALL -> now.copy(mic = MicKind.WORDS)
        now.mic == MicKind.WORDS -> now.copy(mic = MicKind.PLAIN)
        // Better the sound of a call at the right place than none there.
        now.type in bluetooth -> listOf(now.type, TYPE_BLUETOOTH_SCO, TYPE_BLE_HEADSET).firstOrNull { it in calls }
            ?.let { SoundPick(it, true, false, MicKind.CALL) }
        else -> null
    }

    /** The phone's own speakers, where sound must not end up while a headset or another speaker was chosen. */
    fun leaked(real: Int?, chosen: Int) = chosen != real && real in listOf(TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE, TYPE_BUILTIN_EARPIECE)

    /** One plain word for the log on this phone. Never the name or address of a device. */
    fun word(type: Int?) = when (type) {
        null -> "none"
        TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE -> "speaker"
        TYPE_BUILTIN_EARPIECE -> "earpiece"
        TYPE_BLUETOOTH_A2DP -> "bt_music"
        TYPE_BLUETOOTH_SCO -> "bt_call"
        TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_BLE_BROADCAST -> "bt_low_energy"
        TYPE_HEARING_AID -> "hearing_aid"
        TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES, TYPE_LINE_ANALOG, TYPE_AUX_LINE -> "wired"
        TYPE_USB_HEADSET, TYPE_USB_DEVICE, TYPE_USB_ACCESSORY -> "usb"
        else -> "other_device"
    }
}

/** Sends the voice to the headset or speaker the user is wearing or has connected, and follows it when that changes.
 * Without one the phone works like a speakerphone, so Android can remove the assistant's own voice from the microphone. */
internal class SoundRoute(context: Context, private val at: () -> AudioDeviceInfo?, private val log: (String, String) -> Unit,
    private val changed: (SoundPick, AudioDeviceInfo?) -> Unit) : AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)!!
    private val main = Handler(Looper.getMainLooper())
    private val broken = mutableSetOf<Int>()
    private var wanted: Int?
    private var pick: SoundPick? = null
    private var retried = false
    private var listed = false
    private var closed = false

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) {
            // The first call only lists what is connected already.
            if (!listed) { listed = true; return }
            val new = added.filter { it.isSink }.map { it.type }.lastOrNull { it in SoundChoice.bluetooth || it in SoundChoice.wired }
            follow(new)
        }
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = follow(null)
    }
    private val check = Runnable(::verify)
    private val music = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private val written = mutableMapOf<String, String>()
    private var astray = 0
    private val watch = Runnable(::look)

    init {
        // Asked before the call begins, because a call changes the answer on some phones.
        wanted = musicAt()
        write("sound_music", SoundChoice.word(wanted))
        apply()
        manager.registerAudioDeviceCallback(devices, main)
        main.postDelayed(watch, WATCH_MS)
    }

    @Synchronized private fun follow(new: Int?) {
        if (closed) return
        broken.clear()
        wanted = new ?: pick?.type
        apply()
    }

    @Synchronized private fun apply() {
        val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type !in broken }
        val calls = manager.availableCommunicationDevices.filter { it.type !in broken }
        val next = SoundChoice.of(outputs.map { it.type }, calls.map { it.type }, wanted) ?: return
        // A new look at the same devices must not undo what was learned about them.
        if (next.type == pick?.type && next.call == pick?.call) return
        use(next, outputs, calls)
    }

    private fun use(next: SoundPick, outputs: List<AudioDeviceInfo>, calls: List<AudioDeviceInfo>) {
        pick = next
        astray = 0
        retried = false
        main.removeCallbacks(check)
        if (next.call) {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            select(calls.first { it.type == next.type })
        } else {
            manager.clearCommunicationDevice()
            manager.mode = AudioManager.MODE_NORMAL
        }
        Log.i("Joyride", "Voice goes to device type ${next.type}" + if (next.call) " as a call" else " like music")
        write("sound_pick", SoundChoice.word(next.type))
        write("sound_way", if (next.call) "way_call" else "way_music")
        write("sound_mic", next.mic.word)
        changed(next, if (next.call) null else outputs.first { it.type == next.type })
    }

    private fun musicAt() = runCatching { manager.getAudioDevicesForAttributes(music).firstOrNull()?.type }.getOrNull()
    /** Only what changed is worth a line. */
    private fun write(name: String, word: String) { if (written.put(name, word) != word) log(name, word) }

    /** Compares what was chosen with what the phone really does, writes it down and tries another way when they differ. */
    @Synchronized private fun look() {
        val now = pick
        if (closed) return
        main.postDelayed(watch, WATCH_MS)
        val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        write("sound_connected", outputs.map { it.type }.filter { it in SoundChoice.bluetooth || it in SoundChoice.wired || it == TYPE_BLUETOOTH_SCO }
            .map(SoundChoice::word).distinct().sorted().joinToString("_and_").take(40).ifEmpty { "none" })
        write("sound_mode", when (manager.mode) {
            AudioManager.MODE_NORMAL -> "mode_normal"
            AudioManager.MODE_IN_COMMUNICATION -> "mode_call"
            AudioManager.MODE_IN_CALL, AudioManager.MODE_RINGTONE -> "mode_phone"
            else -> "mode_other"
        })
        val songs = musicAt()
        write("sound_music", SoundChoice.word(songs))
        val real = at()?.type
        if (real != null) write("sound_voice", SoundChoice.word(real))
        if (now == null) return
        // The music of other apps may leave the headset too, even while the voice is silent.
        val voiceLost = SoundChoice.leaked(real, now.type)
        if (!voiceLost && (now.call || !SoundChoice.leaked(songs, now.type))) { astray = 0; return }
        // The sound needs a moment to move.
        if (++astray < ASTRAY || manager.mode == AudioManager.MODE_IN_CALL) return
        astray = 0
        val calls = manager.availableCommunicationDevices.filter { it.type !in broken }
        val next = SoundChoice.next(now, calls.map { it.type })?.takeIf { it.call || outputs.any { o -> o.type == it.type } } ?: return
        // A call would only move the music further away.
        if (next.call && !voiceLost) return
        Log.w("Joyride", "Voice at ${SoundChoice.word(real)}, music at ${SoundChoice.word(songs)}, wanted ${SoundChoice.word(now.type)}")
        log("sound_retry", if (next.call) "way_call" else next.mic.word)
        use(next, outputs, calls)
    }

    private fun select(device: AudioDeviceInfo) {
        val accepted = runCatching { manager.setCommunicationDevice(device) }.getOrDefault(false)
        // Bluetooth needs a moment even when it accepts.
        main.postDelayed(check, if (accepted) CHECK_MS else RETRY_MS)
    }

    /** A device that was refused, or never became active, is asked once more and then passed over. */
    @Synchronized private fun verify() {
        val now = pick ?: return
        // A real phone call took over. Android gives the sound back afterwards.
        if (closed || !now.call || manager.mode != AudioManager.MODE_IN_COMMUNICATION) return
        if (manager.communicationDevice?.type == now.type) return
        manager.clearCommunicationDevice()
        val device = manager.availableCommunicationDevices.firstOrNull { it.type == now.type }
        if (!retried && device != null) {
            retried = true
            return select(device)
        }
        if (now.type == TYPE_BUILTIN_SPEAKER) return
        Log.w("Joyride", "Device type ${now.type} did not take the voice")
        broken.add(now.type)
        wanted = null
        apply()
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(check)
        main.removeCallbacks(watch)
        manager.unregisterAudioDeviceCallback(devices)
        manager.clearCommunicationDevice()
        // Android then goes back to what other apps asked for.
        manager.mode = AudioManager.MODE_NORMAL
    }

    private companion object {
        const val CHECK_MS = 4000L
        const val RETRY_MS = 300L
        const val WATCH_MS = 1000L
        const val ASTRAY = 3
    }
}
