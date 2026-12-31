package id.personal.budget.core

/**
 * Recognises one-time codes so they can be dropped before anything is stored.
 *
 * A message counts as an OTP when it mentions a code or password AND contains something that looks
 * like one (4 to 8 digits that are not an amount, date, time or masked account number). When in
 * doubt it leans towards discarding: losing a sample is better than keeping a login code.
 */
object OtpFilter {
    private val explicitKeyword = Regex(
        """\b(m?otp|one[- ]time|sekali pakai|passcode|password|kata sandi|m?pin|token|2fa)\b|""" +
            """\b(kode|code)\s+(verifikasi|rahasia|keamanan|otorisasi|akses|aktivasi|konfirmasi|masuk|login|otentikasi)\b|""" +
            """\b(verification|security|authori[sz]ation|access|activation|confirmation|login|sign[- ]in|authentication)\s+code\b""",
        RegexOption.IGNORE_CASE,
    )

    /** "Your code is 123456", but not "kode promo 12345". */
    private val genericCode = Regex(
        """\b(kode|code)\b(?!\s*(promo|voucher|referral|referensi|transaksi|bayar|pembayaran|booking|qr|pos)\b)[^\d\n]{0,25}\d""",
        RegexOption.IGNORE_CASE,
    )

    private val notACode = listOf(
        Regex("""\b(rp|idr)\.?\s*\d[\d.,]*""", RegexOption.IGNORE_CASE),
        Regex("""\b\d{1,3}([.,]\d{3})+([.,]\d{2})?\b"""),
        Regex("""\b\d{4}-\d{2}-\d{2}\b"""),
        Regex("""\b\d{1,2}[/-]\d{1,2}[/-](\d{4}|\d{2})\b"""),
        Regex("""\b\d{1,2}[ -](jan|feb|mar|apr|may|mei|jun|jul|aug|agu|sep|oct|okt|nov|dec|des)[a-z]*[ -]\d{2,4}\b""", RegexOption.IGNORE_CASE),
        Regex("""\b\d{1,2}[:.]\d{2}([:.]\d{2})?\b"""),
        Regex("""[*•xX]{2,}[ -]?\d+"""),
    )

    private val digitRun = Regex("""\d(?:[ -]?\d)*""")

    fun isOtp(text: String): Boolean {
        if (!explicitKeyword.containsMatchIn(text) && !genericCode.containsMatchIn(text)) return false
        val rest = notACode.fold(text) { acc, pattern -> pattern.replace(acc, " | ") }
        return digitRun.findAll(rest).any { run ->
            run.value.count(Char::isDigit) in 4..8 ||
                run.value.split(' ', '-').any { it.length in 4..8 }
        }
    }
}
