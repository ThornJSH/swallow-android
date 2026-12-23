package inc.`fun`.joyride

import android.media.AudioDeviceInfo.*
import inc.`fun`.joyride.skydive.MicKind
import inc.`fun`.joyride.skydive.SoundChoice
import inc.`fun`.joyride.skydive.SoundPick
import org.junit.Assert.*
import org.junit.Test

/** Which device gets the voice. */
class SoundTest {
    private val phone = listOf(TYPE_BUILTIN_EARPIECE, TYPE_BUILTIN_SPEAKER)
    private fun pick(vararg more: Int, calls: List<Int> = listOf(), wanted: Int? = null) =
        SoundChoice.of(phone + more.toList(), phone + calls, wanted)!!.let { Triple(it.type, it.call, it.echoes) }

    @Test fun thePhoneAloneWorksLikeASpeakerphone() {
        assertEquals(Triple(TYPE_BUILTIN_SPEAKER, true, false), pick())
        assertEquals("what music uses now is no reason for the earpiece", Triple(TYPE_BUILTIN_SPEAKER, true, false), pick(wanted = TYPE_BUILTIN_EARPIECE))
        assertNull(SoundChoice.of(listOf(), listOf()))
    }

    @Test fun bluetoothIsUsedLikeMusicSoOtherAppsStayThere() {
        // Earphones can take music and calls. A plain speaker takes only music.
        assertEquals(Triple(TYPE_BLUETOOTH_A2DP, false, true), pick(TYPE_BLUETOOTH_SCO, TYPE_BLUETOOTH_A2DP, calls = listOf(TYPE_BLUETOOTH_SCO)))
        assertEquals(Triple(TYPE_BLUETOOTH_A2DP, false, true), pick(TYPE_BLUETOOTH_A2DP))
        assertEquals(Triple(TYPE_BLE_HEADSET, false, false), pick(TYPE_BLE_HEADSET, calls = listOf(TYPE_BLE_HEADSET)))
        assertEquals(Triple(TYPE_HEARING_AID, false, false), pick(TYPE_HEARING_AID, calls = listOf(TYPE_HEARING_AID)))
        assertEquals("a device for calls only", Triple(TYPE_BLUETOOTH_SCO, true, false), pick(TYPE_BLUETOOTH_SCO, calls = listOf(TYPE_BLUETOOTH_SCO)))
    }

    @Test fun aWiredHeadsetIsUsedAsACallWhereItCan() {
        assertEquals(Triple(TYPE_WIRED_HEADSET, true, false), pick(TYPE_WIRED_HEADSET, calls = listOf(TYPE_WIRED_HEADSET)))
        assertEquals(Triple(TYPE_USB_HEADSET, true, false), pick(TYPE_USB_HEADSET, calls = listOf(TYPE_USB_HEADSET)))
        assertEquals(Triple(TYPE_USB_DEVICE, false, false), pick(TYPE_USB_DEVICE))
    }

    @Test fun theLastConnectedDeviceWins() {
        val both = intArrayOf(TYPE_BLUETOOTH_A2DP, TYPE_WIRED_HEADSET)
        assertEquals(TYPE_WIRED_HEADSET, pick(*both, wanted = TYPE_WIRED_HEADSET).first)
        assertEquals(TYPE_BLUETOOTH_A2DP, pick(*both, wanted = TYPE_BLUETOOTH_A2DP).first)
        assertEquals("it is gone", TYPE_BLUETOOTH_A2DP, pick(TYPE_BLUETOOTH_A2DP, wanted = TYPE_WIRED_HEADSET).first)
    }

    @Test fun theFirstWayIsTheOneThatWorkedOnARealPhone() {
        assertEquals(MicKind.CALL, SoundChoice.of(phone, phone)!!.mic)
        assertEquals(SoundPick(TYPE_BLUETOOTH_A2DP, false, true, MicKind.CALL), SoundChoice.of(phone + TYPE_BLUETOOTH_A2DP, phone))
    }

    @Test fun onlyThePhonesOwnSpeakersCountAsALeak() {
        assertTrue(SoundChoice.leaked(TYPE_BUILTIN_SPEAKER, TYPE_BLUETOOTH_A2DP))
        assertTrue(SoundChoice.leaked(TYPE_BUILTIN_EARPIECE, TYPE_WIRED_HEADSET))
        for (real in listOf(null, TYPE_BLUETOOTH_A2DP, TYPE_BLE_HEADSET, TYPE_REMOTE_SUBMIX)) assertFalse(SoundChoice.leaked(real, TYPE_BLUETOOTH_A2DP))
        assertFalse("it was chosen", SoundChoice.leaked(TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER))
    }

    @Test fun whenTheVoiceComesOutElsewhereOtherWaysFollowAndEnd() {
        val first = SoundChoice.of(phone + TYPE_BLUETOOTH_A2DP, phone)!!
        val words = SoundChoice.next(first, phone + TYPE_BLUETOOTH_SCO)!!
        assertEquals(first.copy(mic = MicKind.WORDS), words)
        val second = SoundChoice.next(words, phone + TYPE_BLUETOOTH_SCO)!!
        assertEquals(first.copy(mic = MicKind.PLAIN), second)
        val third = SoundChoice.next(second, phone + TYPE_BLUETOOTH_SCO)!!
        assertEquals(SoundPick(TYPE_BLUETOOTH_SCO, true, false, MicKind.CALL), third)
        assertNull(SoundChoice.next(third, phone + TYPE_BLUETOOTH_SCO))
        assertNull("a speaker for music only", SoundChoice.next(second, phone))
        assertNull(SoundChoice.next(SoundChoice.of(phone, phone)!!, phone))
    }

    @Test fun theLogNamesOnlyKindsOfDevices() {
        for (type in 0..32) assertNotNull(SoundChoice.word(type), LogWords.result("sound_voice", SoundChoice.word(type)))
        assertEquals("1, 2", LogWords.result("sound_connected", "bt_call_and_bt_music") { if (it == R.string.log_result_bt_call) "1" else "2" })
        for (kind in MicKind.entries) assertNotNull(LogWords.result("sound_mic", kind.word))
    }
}
