package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.skydive.PrivateWords.Item
import inc.`fun`.joyride.skydive.PrivateWords.Kind.*
import org.junit.Assert.*
import org.junit.Test

/** Every number here is made up or a published test number. */
class PrivateWordsTest {
    @Test fun findsCardsPeopleAndAccounts() {
        for (card in listOf("4111 1111 1111 1111", "4111-1111-1111-1111", "카드 4111111111111111 승인", "3782 822463 10005"))
            assertEquals(card, CARD, PrivateWords.number(card))
        assertEquals(RESIDENT, PrivateWords.number("주민번호 000101-3000000"))
        assertEquals(RESIDENT, PrivateWords.number("000101 - 3000000"))
        for (account in listOf("국민은행 000000-00-000000", "입금계좌: 110-000-000000", "계좌 3333-00-0000000", "은행 00000000000000 홍길동", "농협은행 301-0000-0000-00"))
            assertEquals(account, ACCOUNT, PrivateWords.number(account))
        assertEquals(ACCOUNT, PrivateWords.page(listOf(Item("받는 계좌"), Item("110-000-000000"))))
    }

    @Test fun leavesOrdinaryNumbersAlone() {
        for (text in listOf("010-1234-5678", "051-000-0000", "입금 문의 051-000-0000", "계좌 문의는 010-1234-5678", "은행 1588-0000", "2026-12-23 18:30 입금", "운송장 123456789012",
                "주문번호 20261223-0001234", "1,234,567원 입금", "인구 51,000,000명", "4111 1111 1111 1112", "5:30 출발 6:45 도착", "0000 0000 0000 0000", ""))
            assertNull(text, PrivateWords.number(text))
        assertNull(PrivateWords.page(listOf(Item("전화번호"), Item("010-1234-5678"), Item("검색", editable = true, hint = "검색어 입력"))))
    }

    @Test fun findsFieldsByTheirNames() {
        for (name in listOf("계좌번호", "카드 번호를 입력하세요", "비밀번호", "인증번호 6자리", "주민등록번호", "OTP", "Card number", "PIN"))
            assertEquals(name, FIELD, PrivateWords.page(listOf(Item("", editable = true, hint = name))))
        assertEquals(FIELD, PrivateWords.page(listOf(Item("계좌번호"), Item("", editable = true))))
        assertNull(PrivateWords.page(listOf(Item("비밀번호 변경"), Item("알림"))))
        assertNull(PrivateWords.page(listOf(Item("", editable = true, hint = "메시지"), Item("", editable = true, hint = "Shopping list"))))
    }

    @Test fun knowsTheAppsOfBanks() {
        for ((app, name) in listOf("com.kbstar.kbbank" to "KB스타뱅킹", "x.y" to "우리은행", "viva.republica.toss" to "토스", "x.z" to "신한카드", "a.b" to "카카오뱅크", "a.c" to "Samsung Wallet", "a.d" to "네이버페이", "a.h" to "모바일 신분증"))
            assertTrue(name, PrivateWords.bank(app, name))
        for ((app, name) in listOf("com.kakao.talk" to "카카오톡", "com.google.android.youtube" to "YouTube", "a.b" to "명함 카드", "com.android.settings" to "설정", "a.e" to "네이버 지도", "a.f" to "페이스북", "a.g" to "플래시카드", "a.i" to "포토스토리", "a.j" to "토스트 만들기"))
            assertFalse(name, PrivateWords.bank(app, name))
    }

    @Test fun neverTypesSuchNumbers() {
        for (text in listOf("110-000-000000", "계좌는 11000000000000", "4111 1111 1111 1111", "000101-3000000")) assertNotNull(text, PrivateWords.typed(text))
        for (text in listOf("010-1234-5678", "123456789012", "부산 날씨", "2026-12-23", "051-000-0000", "1,250,000")) assertNull(text, PrivateWords.typed(text))
    }
}
