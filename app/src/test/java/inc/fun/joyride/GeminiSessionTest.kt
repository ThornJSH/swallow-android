package inc.`fun`.joyride.skydive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class GeminiSessionTest {
    private fun sound(vararg bytes: Int) = Base64.getEncoder().encodeToString(ByteArray(bytes.size) { bytes[it].toByte() })

    @Test fun audioIsSplitFromTheEventsTheEngineReads() {
        val message = GeminiMessage("""{"serverContent":{"modelTurn":{"parts":[
            {"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${sound(1, 2)}"}},{"text":"hidden"},
            {"inlineData":{"mimeType":"audio/pcm","data":"${sound(3)}"}}]},
            "outputTranscription":{"text":"안녕"}},"usageMetadata":{"totalTokenCount":9}}""")
        assertEquals(listOf(listOf<Byte>(1, 2), listOf<Byte>(3)), message.sounds.map { it.pcm.toList() })
        assertEquals(listOf(24000, 24000), message.sounds.map { it.rate })
        assertEquals("안녕", message.event!!.getJSONObject("serverContent").getJSONObject("outputTranscription").getString("text"))
        assertFalse(message.event!!.toString().contains("inlineData"))
        assertFalse(message.interrupted)
    }

    @Test fun messagesWithoutProtocolContentStayOutOfTheEngine() {
        assertNull(GeminiMessage("""{"usageMetadata":{"totalTokenCount":9}}""").event)
        assertNull(GeminiMessage("""{"serverContent":{"modelTurn":{"parts":[]}}}""").event)
        assertTrue(GeminiMessage("""{"setupComplete":{}}""").event!!.has("setupComplete"))
        assertTrue(GeminiMessage("""{"serverContent":{"interrupted":true}}""").interrupted)
        val call = GeminiMessage("""{"toolCall":{"functionCalls":[{"id":"1","name":"click","args":{"x":1,"y":2}}]}}""")
        assertEquals(1, call.event!!.getJSONObject("toolCall").getJSONArray("functionCalls").length())
        assertThrows(org.json.JSONException::class.java) { GeminiMessage("not json") }
    }

    @Test fun damagedAudioIsSkipped() {
        val message = GeminiMessage("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"%%"}}]}}}""")
        assertTrue(message.sounds.isEmpty())
        assertEquals(24000, GeminiMessage.rate("audio/pcm;rate=9"))
        assertEquals(16000, GeminiMessage.rate("audio/pcm; rate=16000"))
    }

    @Test fun outgoingMediaMatchesTheDocumentedShape() {
        val audio = JSONObject(GeminiMessage.audio(byteArrayOf(7, 8))).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        assertArrayEquals(byteArrayOf(7, 8), Base64.getDecoder().decode(audio.getString("data")))
        assertEquals("image/jpeg", JSONObject(GeminiMessage.picture(byteArrayOf(1))).getJSONObject("realtimeInput")
            .getJSONObject("video").getString("mimeType"))
        assertTrue(JSONObject(GeminiMessage.AUDIO_END).getJSONObject("realtimeInput").getBoolean("audioStreamEnd"))
    }

    @Test fun rotationPreservesCaptureBudgetAndEvenDimensions() {
        assertEquals(640 to 1436, GeminiScreen.captureSize(1080, 2424))
        assertEquals(1436 to 640, GeminiScreen.captureSize(2424, 1080))
        assertEquals(640 to 640, GeminiScreen.captureSize(1080, 1080))
        for (height in 1920..3200 step 7) assertEquals(0, GeminiScreen.captureSize(1440, height).second % 2)
    }

    @Test fun picturesNeverExceedOnePerSecond() {
        val schedule = PictureSchedule()
        val sent = (0L..10_000L step 100).filter { now ->
            schedule.changed()
            schedule.due(now, 1).also { if (it) schedule.sent(now) }
        }
        assertEquals(300L, sent.first())
        assertTrue(sent.zipWithNext().all { (a, b) -> b - a >= 1000 })
        assertEquals(10, sent.size)
    }

    @Test fun aStillScreenIsSentOnceThenOnlyRefreshed() {
        val schedule = PictureSchedule()
        val sent = (0L..45_000L step 100).filter { now -> schedule.due(now, 1).also { if (it) schedule.sent(now) } }
        assertEquals(listOf(300L, 20_300L, 40_300L), sent)
    }

    @Test fun whatStoodOnTheScreenDuringAPauseIsInNoPicture() {
        val schedule = PictureSchedule()
        schedule.pause(false, 0)
        assertTrue(schedule.usable(0))
        schedule.pause(true, 1000)
        schedule.pause(true, 5000)
        // The box went away at 5100. The last frame still shows it.
        schedule.pause(false, 5100)
        schedule.pause(false, 5200)
        assertFalse(schedule.usable(5050))
        assertFalse(schedule.usable(5300))
        assertTrue(schedule.usable(5400))
    }

    @Test fun anActionWaitsForThePictureItAskedFor() {
        val schedule = PictureSchedule()
        schedule.due(0, 1)
        assertTrue(schedule.due(300, 1)); schedule.sent(300)
        schedule.request(2000)
        schedule.changed()
        assertFalse(schedule.due(1500, 1))
        assertTrue(schedule.due(2000, 1))
    }

    @Test fun aProtectedWindowIsNeverSharedAndANewOneSettlesFirst() {
        val schedule = PictureSchedule()
        schedule.changed()
        schedule.request(0)
        for (now in 0L..5000L step 100) assertFalse(schedule.due(now, -1))
        assertFalse(schedule.due(5100, 4))
        assertFalse(schedule.due(5300, 4))
        assertTrue(schedule.due(5400, 4)); schedule.sent(5400)
        assertFalse(schedule.due(6500, 4))
        schedule.refused()
        assertTrue(schedule.due(6600, 4))
    }

    @Test fun aSpokenNameOpensOneAppOrNone() {
        val apps = listOf("카카오톡" to "talk", "카카오맵" to "map", "설정" to "settings", "Play 스토어" to "store",
            "YouTube" to "tube", "YouTube Music" to "music", "네이버" to "naver", "네이버 지도" to "navermap")
        fun pick(name: String) = AppMatch.pick(name, apps)
        assertEquals("talk", pick("카카오톡"))
        assertEquals("talk", pick("카카오 톡"))
        assertEquals("tube", pick("youtube"))
        assertEquals("music", pick("유튜브 youtube music"))
        assertEquals("naver", pick("네이버"))
        assertEquals("store", pick("플레이 스토어".replace("플레이", "play")))
        assertEquals("settings", pick("설정 앱"))
        for (none in listOf("카카오", "은행", "", "!!", "앱")) assertNull(none, pick(none))
    }

    @Test fun riskyButtonsAreRecognizedAndOrdinaryOnesAreNot() {
        for (label in listOf("보내기", "전송", "결제하기", "12,000원 결제하기", "이체 하기", "삭제", "주문하기", "회원 탈퇴", "모두 동의합니다",
            "전화 걸기", "신청", "게시", "Send", "Delete photo", "Place order", "Pay now", "PAY", "앱 제거"))
            assertTrue(label, RiskGuard.risky(label))
        for (label in listOf("", "확인", "다음", "취소", "주문 내역", "결제수단 관리", "게시판", "신청 안내", "검색", "설정", "Order history",
            "Sender", "Postcode", "Display", "카카오톡", "삭제한 사진과 동영상은 30일 동안 휴지통에 보관된 뒤 완전히 지워집니다. 자세히 보기"))
            assertFalse(label, RiskGuard.risky(label))
    }

    /** 0.8.0 pressed all of these without a question. The words before "cancel" are on no list. */
    @Test fun cancellingSomethingIsRiskyAndClosingAQuestionIsNot() {
        for (label in listOf("예약 취소", "예약취소", "주문 취소", "구독 취소", "결제 취소하기", "진료예약취소", "수강 취소", "봉사 신청 취소", "멤버십 취소", "일정 취소", "취소하기", "취소 신청", "취소 요청하기",
                "예, 취소합니다", "예약 취소 버튼", "주문 취소 (1)", "Cancel order", "Cancel booking", "Cancel my orders", "Yes, cancel it", "CANCEL SUBSCRIPTION"))
            assertTrue(label, RiskGuard.risky(label))
        for (label in listOf("취소", " 취소 ", "취소 버튼", "취소 (5)", "선택 취소", "전체 선택 취소", "실행 취소", "취소선", "취소 내역", "예약 취소 안내", "환불·취소 규정", "취소 안 함", "취소하지 않기", "예약이 취소되었습니다",
                "Cancel", "CANCEL", "Cancel button", "Cancel selection", "Don't cancel", "Don’t cancel", "Do not cancel", "Cancellation policy", "Cancelled"))
            assertFalse(label, RiskGuard.risky(label))
    }
}
