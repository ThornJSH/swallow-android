package inc.`fun`.joyride.skydive

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Recognize a button that sends, pays, deletes, agrees or cancels something. The phone asks the user before it is pressed.
 * This reads labels only. A picture button without a description cannot be recognized. */
internal object RiskGuard {
    private const val MAX_LABEL = 40
    private val korean = listOf("보내기", "전송", "발송", "송금", "이체", "입금", "출금", "충전하기", "결제", "구매", "구입", "주문",
        "삭제", "지우기", "비우기", "초기화", "탈퇴", "해지", "동의", "수락", "승인", "허용", "예약하기", "예약신청", "예약확정",
        "신청하기", "신청완료", "제출", "게시하기", "등록하기", "전화걸기", "통화하기", "음성통화", "영상통화", "차단", "로그아웃", "제거")
    private val koreanExact = setOf("게시", "신청", "예약", "등록", "올리기", "통화", "전화")
    // Pages about these subjects are safe to open.
    private val harmless = Regex("(내역|조회|목록|안내|방법|문의|설정|관리|현황|기록|규정)$")
    private val english = Regex("\\b(send|pay|buy|purchase|order|checkout|check out|delete|remove|erase|transfer|post|publish|" +
        "call|submit|agree|accept|allow|book now|reserve|uninstall|unsubscribe|sign out|log out|block)\\b", RegexOption.IGNORE_CASE)
    private val englishHarmless = Regex("\\b(orders|history|settings|status|help)\\b", RegexOption.IGNORE_CASE)

    // "Cancel" alone closes a question and changes nothing. With anything else beside it, it ends that thing, in any app
    // and whatever the thing is. So the things are not listed here, only what is no such button.
    private val cancel = Regex("취소(?!선|안|하지|하려|되었|됐|된|됨|했|한|완료|중)")
    private val cancelsNothing = Regex("^((전체|모두)?(선택|실행|검색|입력))?취소(버튼|단추)?$")
    private val englishCancel = Regex("(?<!do not |don't |don’t |never )\\bcancel\\b\\W+(?!(button|search|selection)\\b)\\w", RegexOption.IGNORE_CASE)
    private val englishPage = Regex("\\b(history|settings|status|help|policy)\\b", RegexOption.IGNORE_CASE)
    private fun cancels(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        return cancel.containsMatchIn(letters) && !cancelsNothing.matches(letters) && !harmless.containsMatchIn(letters) ||
            englishCancel.containsMatchIn(text) && !englishPage.containsMatchIn(text)
    }

    fun risky(label: String): Boolean {
        val text = label.trim()
        if (text.isEmpty() || text.length > MAX_LABEL) return false
        if (cancels(text)) return true
        val packed = text.filterNot { it.isWhitespace() }
        if (packed in koreanExact) return true
        if (korean.any { it in packed } && !harmless.containsMatchIn(packed)) return true
        return english.containsMatchIn(text) && !englishHarmless.containsMatchIn(text)
    }

    private val yes = setOf("확인", "예", "네", "계속", "계속하기", "진행", "진행하기", "완료", "ok", "okay", "yes", "confirm", "continue", "proceed", "done")
    /** A button that only says yes. What it does stands in the text around it. */
    fun agrees(label: String) = label.lowercase().filter { it.isLetterOrDigit() } in yes
    private val warning = Regex("(삭제|결제|송금|이체|구매|주문|전송|탈퇴|해지|초기화|제거|동의|허용|차단|로그아웃)(하|되|할|될|됩|합|을|를|이|가|$)")
    // Not "it was cancelled" and not "to cancel, press ...".
    private val cancelWarning = Regex("취소(하(?!지|려)|할|될|되(?!었)|됩|합|을|를)")
    private val englishCancelWarning = Regex("\\bcancel\\b", RegexOption.IGNORE_CASE)
    /** Is this text about something that sends, pays, deletes, agrees or cancels? */
    fun warning(text: String): Boolean {
        val packed = text.filterNot { it.isWhitespace() }
        return packed.length <= 200 && (warning.containsMatchIn(packed) || cancelWarning.containsMatchIn(packed) || risky(text) ||
            (english.containsMatchIn(text) || englishCancelWarning.containsMatchIn(text)) && text.trim().endsWith("?"))
    }
    /** Does this window ask about such a thing? */
    fun warns(windows: List<AccessibilityWindowInfo>, id: Int): Boolean {
        var budget = 400
        fun search(node: AccessibilityNodeInfo): Boolean {
            if (budget-- <= 0) return false
            if (node.isVisibleToUser && listOf(node.text, node.contentDescription).any { it != null && warning(it.toString()) }) return true
            return (0 until node.childCount).any { i -> node.getChild(i)?.let(::search) == true }
        }
        return windows.firstOrNull { it.id == id }?.root?.let(::search) == true
    }

    /** Everything at one position, from the window down to what lies on top. */
    class At(val window: Int, val path: List<AccessibilityNodeInfo>)
    fun pathAt(windows: List<AccessibilityWindowInfo>, x: Int, y: Int): At? {
        val bounds = Rect()
        val window = windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            .sortedByDescending { it.layer }.firstOrNull { it.getBoundsInScreen(bounds); bounds.contains(x, y) } ?: return null
        val root = window.root ?: return null
        val path = mutableListOf(root)
        var budget = 400
        // Later children draw on top of earlier ones.
        fun descend(node: AccessibilityNodeInfo): Boolean {
            for (i in node.childCount - 1 downTo 0) {
                if (budget-- <= 0) return false
                val child = node.getChild(i) ?: continue
                child.getBoundsInScreen(bounds)
                if (!child.isVisibleToUser || !bounds.contains(x, y)) continue
                path.add(child)
                descend(child)
                return true
            }
            return false
        }
        descend(root)
        return At(window.id, path)
    }

    /** The label of the control on top at this screen position, or an empty string. */
    fun labelAt(windows: List<AccessibilityWindowInfo>, x: Int, y: Int) =
        pathAt(windows, x, y)?.let { at -> label(at.path.lastOrNull { it.isClickable } ?: at.path.last()) }.orEmpty()

    fun label(node: AccessibilityNodeInfo): String {
        val words = mutableListOf<String>()
        var budget = 40
        fun collect(node: AccessibilityNodeInfo) {
            if (budget-- <= 0) return
            val own = node.text?.toString()?.trim().orEmpty().ifEmpty { node.contentDescription?.toString()?.trim().orEmpty() }
            if (own.isNotEmpty()) words.add(own)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::collect)
        }
        collect(node)
        return words.distinct().joinToString(" ").take(MAX_LABEL * 4)
    }
}
