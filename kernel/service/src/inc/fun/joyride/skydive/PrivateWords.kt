package inc.`fun`.joyride.skydive

/** Recognizes what this app stays away from: numbers of accounts, cards and people, and the apps of banks.
 * It looks at words and names only, on the phone, before anything is sent. */
internal object PrivateWords {
    enum class Kind { PASSWORD, APP, CARD, RESIDENT, ACCOUNT, FIELD }

    private const val JOIN = "[ \\-\u2010-\u2015]?"
    private val card = Regex("(?<![\\d*])[2-69]\\d{3}(?:$JOIN\\d){9,15}(?![\\d*])")
    private val resident = Regex("(?<!\\d)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\s?[-\u2010-\u2015]\\s?[1-8]\\d{6}(?!\\d)")
    private val dashed = Regex("(?<![\\d-])\\d{2,6}(?:-\\d{1,8}){2,3}(?![\\d-])")
    private val plain = Regex("(?<![\\d-])\\d{10,14}(?![\\d-])")
    private val phone = Regex("^(?:0\\d{8,10}|82\\d{9,10}|1[5-9]\\d{6})$")
    private val date = Regex("^(?:19|20)\\d{2}-\\d{1,2}-\\d{1,2}")
    private val aboutAccount = Regex("계좌|입금|예금|송금|이체|은행|뱅크|account|iban|bank", RegexOption.IGNORE_CASE)
    private val field = Regex("계좌\\s?번호|카드\\s?번호|비밀\\s?번호|인증\\s?번호|승인\\s?번호|주민\\s?(등록)?\\s?번호|외국인\\s?등록\\s?번호|보안\\s?카드|유효\\s?기간|공동\\s?인증서|" +
        "\\b(otp|cvc|cvv|pin|password|passcode|card number|account number|security code|verification code)\\b", RegexOption.IGNORE_CASE)

    private fun digits(text: String) = text.filter { it in '0'..'9' }
    private fun luhn(number: String): Boolean {
        val sum = number.reversed().mapIndexed { i, c -> (c - '0').let { if (i % 2 == 0) it else (it * 2).let { d -> if (d > 9) d - 9 else d } } }.sum()
        return sum % 10 == 0 && number.toSet().size > 1
    }

    /** `nearAccount` is true when the words around it are about an account, because the number alone could be anything. */
    fun number(text: String, nearAccount: Boolean = false): Kind? {
        if (text.count { it in '0'..'9' } < 10) return null
        if (resident.containsMatchIn(text)) return Kind.RESIDENT
        if (card.findAll(text).any { luhn(digits(it.value)) }) return Kind.CARD
        if (!nearAccount && !aboutAccount.containsMatchIn(text)) return null
        return if (accounts(dashed, text) || accounts(plain, text)) Kind.ACCOUNT else null
    }
    private fun accounts(shape: Regex, text: String) = shape.findAll(text).any {
        val n = digits(it.value)
        n.length in 10..16 && !phone.matches(n) && !date.containsMatchIn(it.value)
    }
    /** Text that is typed for the user has no page around it. A number with the dashes of an account is enough. */
    fun typed(text: String): Kind? = number(text) ?: if (accounts(dashed, text)) Kind.ACCOUNT else null

    private val secret = Regex("비밀\\s?번호|암호|\\b(password|passcode|pin)\\b", RegexOption.IGNORE_CASE)
    fun password(name: String) = secret.containsMatchIn(name)

    /** The name or hint of a field that the user should fill in alone. */
    fun field(name: String) = field.containsMatchIn(name)

    class Item(val text: String, val editable: Boolean = false, val hint: String = "")
    /** The first private thing on a page, or null. */
    fun page(items: List<Item>): Kind? {
        val account = items.any { aboutAccount.containsMatchIn(it.text) || aboutAccount.containsMatchIn(it.hint) }
        for (item in items) {
            number(item.text, account)?.let { return it }
            if (item.editable && (field(item.hint) || field(item.text))) return Kind.FIELD
        }
        // The name of a field often stands in the line before it.
        items.zipWithNext { name, box -> if (box.editable && !name.editable && name.text.length <= 20 && field(name.text)) return Kind.FIELD }
        return null
    }

    private val bankNames = Regex("은행|뱅크|뱅킹|증권|저축|캐피탈|신협|새마을금고|농협|수협|우체국예금|카드$|신한카드|현대카드|삼성카드|롯데카드|비씨카드|하나카드|우리카드|국민카드|" +
        "페이$|페이북|(?<!포)토스(?!트)|지갑|신분증|월렛|인증서|보안카드|otp|\\b(bank|banking|wallet|pay|securities|authenticator)\\b|비밀번호|1password|bitwarden|lastpass", RegexOption.IGNORE_CASE)
    private val bankPackages = listOf("com.kbstar.", "com.shinhan.", "com.wooribank.", "com.hanabank.", "com.kebhana.", "nh.smart", "com.nonghyup.", "com.ibk.", "com.kakaobank.",
        "com.kbankwith.", "viva.republica.toss", "com.kakaopay.", "com.samsung.android.spay", "com.google.android.apps.walletnfcrel", "com.epost.psf.sdsi", "com.shcard.", "com.kbcard.",
        "com.hyundaicard.", "com.lcacapp", "kr.co.samsungcard.", "com.bccard.", "com.samsungpop.", "com.miraeasset.", "com.kiwoom.", "com.truefriend.")
    // A business card or a transport app is no bank.
    private val notBank = Regex("명함|게임|카드뉴스|플래시카드|solitaire|card game", RegexOption.IGNORE_CASE)
    fun bank(app: String, label: String) = bankPackages.any { app.startsWith(it) } ||
        bankNames.containsMatchIn(label) && !notBank.containsMatchIn(label)
}
