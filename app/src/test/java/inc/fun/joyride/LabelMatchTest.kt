package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.LabelMatch
import inc.`fun`.joyride.skydive.LabelMatch.Found
import inc.`fun`.joyride.skydive.LabelMatch.Place
import inc.`fun`.joyride.skydive.RiskGuard
import org.junit.Assert.*
import org.junit.Test

/** Which place on the screen has the words that were asked for. */
class LabelMatchTest {
    private fun button(label: String, control: Int = label.hashCode(), visible: Boolean = true) = Place(label, true, control, visible)
    private fun plain(label: String) = Place(label, false, label.hashCode())
    private fun pick(words: String, vararg places: Place, which: Int? = null) = LabelMatch.pick(words, places.toList(), which)

    @Test fun exactWordsWinOverLongerOnes() {
        assertEquals(Found.One(1), pick("검색", button("검색 기록"), button("검색")))
        assertEquals(Found.One(1), pick("설정", plain("설정"), button("설정")))
        assertEquals("a heading rather than a button that says more", Found.One(0), pick("알림", plain("알림"), button("알림 소리")))
        assertEquals(Found.One(0), pick("wi-fi", button("Wi‑Fi")))
        assertEquals(Found.One(0), pick("네트워크 및 인터넷", button("네트워크  및 인터넷")))
    }

    @Test fun aLongerLabelCountsOnlyOnAButton() {
        assertEquals(Found.One(1), pick("김철수", plain("김철수 님이 보낸 글"), button("김철수, 안녕하세요, 오후 3:10")))
        assertEquals(Found.Nothing, pick("검색", plain("검색하는 방법을 알려 드립니다")))
        assertEquals("one letter fits almost anything", Found.Nothing, pick("가", button("가나다")))
    }

    @Test fun theKindOfThingMayBeSaidToo() {
        assertEquals(Found.One(0), pick("검색 버튼", button("검색")))
        assertEquals(Found.One(0), pick("홈 탭", button("홈")))
        assertEquals("the longer name exists", Found.One(1), pick("전체 메뉴", button("전체"), button("전체 메뉴")))
    }

    @Test fun equalsAreNeverGuessed() {
        val two = arrayOf(button("추가", 1), button("추가", 2))
        assertEquals(Found.Several(listOf(0, 1)), pick("추가", *two))
        assertEquals(Found.One(1), pick("추가", *two, which = 2))
        assertEquals(Found.Several(listOf(0, 1)), pick("추가", *two, which = 3))
        assertEquals("the picture and the words of one button", Found.One(0), pick("홈", button("홈", 7), button("홈", 7)))
    }

    @Test fun whatIsNotOnTheScreenIsNotPressed() {
        assertEquals(Found.Offscreen, pick("개인정보 보호", button("개인정보 보호", visible = false)))
        assertEquals(Found.One(1), pick("홈", button("홈", 1, visible = false), button("홈", 2)))
        assertEquals(Found.Nothing, pick("없는 글자", button("검색")))
        assertEquals(Found.Nothing, pick("  ", button("검색")))
        assertEquals(Found.One(0), pick("+", button("+"), button("더하기")))
    }

    @Test fun aPlainYesIsAskedAboutWhenTheTextAroundItIsRisky() {
        for (word in listOf("확인", "예", "계속", "OK", "Yes")) assertTrue(word, RiskGuard.agrees(word))
        for (word in listOf("취소", "확인 방법", "닫기")) assertFalse(word, RiskGuard.agrees(word))
        for (text in listOf("사진 3장을 삭제할까요?", "정말 탈퇴하시겠습니까?", "12,000원을 결제합니다", "Delete this chat?",
            "예약을 취소하시겠습니까?", "취소할까요?", "이 작업은 취소할 수 없습니다", "Are you sure you want to cancel?")) assertTrue(text, RiskGuard.warning(text))
        for (text in listOf("저장하지 않고 나갈까요?", "글꼴 크기", "블루투스를 켤까요?", "결제 내역", "취소", "Cancel", "예약이 취소되었습니다",
            "취소하려면 뒤로 가기를 누르세요")) assertFalse(text, RiskGuard.warning(text))
    }
}
