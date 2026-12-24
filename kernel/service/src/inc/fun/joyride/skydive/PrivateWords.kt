package inc.`fun`.joyride.skydive

/** Recognizes what this app stays away from: numbers of accounts, cards and people, and the apps of banks.
 * It looks at words and names only, on the phone, before anything is sent. */
internal object PrivateWords {
    enum class Kind { PASSWORD, APP, CARD, RESIDENT, ACCOUNT, FIELD }

    private const val JOIN = "[ \\-\u2010-\u2015]?"
    private val card = Regex("(?<![\\d*])[2-69]\\d{3}(?:$JOIN\\d){9,15}(?![\\d*])")
    private val resident = Regex("(?<!\\d)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\s?[-\u2010-\u2015]\\s?[1-8]\\d{6}(?!\\d)")
    // Without the dash any number of 13 digits could look like this, so the words around it have to say so.
    private val residentPlain = Regex("(?<![\\d-])\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01]) ?[1-8]\\d{6}(?![\\d-])")
    private val aboutPerson = Regex("주민\\s?(등록)?\\s?번호|외국인\\s?등록\\s?번호")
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

    /** `nearAccount` and `nearPerson` are true when the words around it are about such a number, because the number alone
     * could be anything. */
    fun number(text: String, nearAccount: Boolean = false, nearPerson: Boolean = false): Kind? {
        if (text.count { it in '0'..'9' } < 10) return null
        if (resident.containsMatchIn(text)) return Kind.RESIDENT
        if ((nearPerson || aboutPerson.containsMatchIn(text)) && residentPlain.containsMatchIn(text)) return Kind.RESIDENT
        if (card.findAll(text).any { luhn(digits(it.value)) }) return Kind.CARD
        if (!nearAccount && !aboutAccount.containsMatchIn(text)) return null
        return if (accounts(dashed, text) || accounts(plain, text)) Kind.ACCOUNT else null
    }
    private fun accounts(shape: Regex, text: String) = shape.findAll(text).any {
        val n = digits(it.value)
        n.length in 10..16 && !phone.matches(n) && !date.containsMatchIn(it.value)
    }
    /** A label that the assistant hears of. It has no page around it, so the dashes of an account are enough. */
    fun shown(text: String): Kind? = number(text) ?: if (accounts(dashed, text)) Kind.ACCOUNT else null

    // Typing is judged the other way round than reading. On a page a long number is nothing special until the words around
    // it say so. A number that is typed for the user is kept out unless it is plain what else it is: a phone number, a
    // date, or a number with its own name, such as that of a parcel. The user can still type it.
    private const val GAP = "(?:-| {1,3})"
    private val run = Regex("\\d+(?:$GAP\\d+)*")
    private val gap = Regex(GAP)
    private val dash = Regex(" {0,2}[\\-\u2010-\u2015] {0,2}")
    private const val DASH = "[ -]?"
    private val phoneTyped = Regex("(?<![\\d-])(?:(?:\\+?82$DASH\\(?0?|\\(?0)(?:2|3[1-3]|4[1-4]|5[1-5]|6[1-4]|1[016-9]|70|80|50\\d)\\)?$DASH\\d{3,4}$DASH\\d{4}|" +
        "\\+(?!82)\\d{1,3}(?:$DASH\\d{2,4}){2,4})(?!-?\\d)")
    private val dateTyped = Regex("(?<![\\d-])(?:19|20)\\d{2}(?: ?[-./] ?(?:0?[1-9]|1[0-2]) ?[-./] ?(?:0?[1-9]|[12]\\d|3[01])|(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01]))(?!-?\\d)")
    private const val NAMED = "(?:운송장|송장|등기\\s?번호|주문\\s?번호|예약\\s?번호|접수\\s?번호|사업자\\s?(?:등록)?\\s?번호|바코드|\\bisbn\\b|tracking (?:number|no)|order (?:number|no)|barcode)"
    private val named = Regex(NAMED, RegexOption.IGNORE_CASE)
    private val namedNumber = Regex("$NAMED[^\\d\\n]{0,8}\\d+(?:$GAP\\d+)*", RegexOption.IGNORE_CASE)

    private fun plain(text: String) = buildString {
        for (c in text) append(when (c) { in '\uFF10'..'\uFF19' -> '0' + (c - '\uFF10'); '\u00A0', '\u2009', '\u202F' -> ' '; else -> c })
    }
    private fun long(number: String): Boolean {
        val parts = number.split(gap)
        // Several short numbers in a row are a list. Single digits in a row are one number that was read out.
        return parts.sumOf { it.length } in 10..16 && (parts.size <= 4 || parts.all { it.length == 1 })
    }

    /** What may not be typed for the user, or null. `before` and `after` stand in the field already, on both sides of the
     * cursor, so that a number in pieces is seen too. `field` is the name of the field. */
    fun typed(text: String, before: String = "", after: String = "", field: String = ""): Kind? {
        val new = plain(text)
        if (new.none { it in '0'..'9' }) return null
        // A number that the user typed alone does not make the rest of the sentence private.
        val left = plain(before).takeLast(AROUND).takeIf { judge(it, "") == null }.orEmpty()
        val right = plain(after).take(AROUND).takeIf { judge(it, "") == null }.orEmpty()
        return judge(left + new + right, field)
    }
    private const val AROUND = 60
    private fun judge(text: String, field: String): Kind? {
        number(text, aboutAccount.containsMatchIn(field), aboutPerson.containsMatchIn(field))?.let { return it }
        if (named.containsMatchIn(field)) return null
        val rest = listOf(namedNumber, dateTyped, phoneTyped).fold(text.replace(dash, "-")) { left, known -> known.replace(left, " , ") }
        val found = run.findAll(rest).map { it.value }.firstOrNull { long(it) || it.split(" ").any(::long) } ?: return null
        return if (residentPlain.matches(found)) Kind.RESIDENT else Kind.ACCOUNT
    }

    private val secret = Regex("비밀\\s?번호|암호|\\b(password|passcode|pin)\\b", RegexOption.IGNORE_CASE)
    fun password(name: String) = secret.containsMatchIn(name)

    /** The name or hint of a field that the user should fill in alone. */
    fun field(name: String) = field.containsMatchIn(name)

    class Item(val text: String, val editable: Boolean = false, val hint: String = "")
    /** The first private thing on a page, or null. */
    fun page(items: List<Item>): Kind? {
        val account = items.any { aboutAccount.containsMatchIn(it.text) || aboutAccount.containsMatchIn(it.hint) }
        val person = items.any { aboutPerson.containsMatchIn(it.text) || aboutPerson.containsMatchIn(it.hint) }
        for (item in items) {
            number(item.text, account, person)?.let { return it }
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
