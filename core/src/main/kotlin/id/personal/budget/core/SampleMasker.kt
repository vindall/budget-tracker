package id.personal.budget.core

/**
 * Makes a first attempt at hiding personal details in a notification sample. It is deliberately only a
 * suggestion: software cannot reliably spot every name, so the user reviews the result before export.
 *
 * Shape is preserved (digits become 0, letters become X/x) so parsers can still be tested on samples.
 */
object SampleMasker {
    private const val AMOUNT = """\b(?:rp|idr)\.?\s*\d(?:[\d.,]*\d)?"""

    private val email = Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+""")

    /** "Saldo ... Rp1.234", unless the words between say the balance changed by that amount. */
    private val balance = Regex(
        """\b(?:saldo|balance)\b((?:(?!\b(?:rp|idr)\b|\b(?:rp|idr)\d)[^\n\d]){0,40})((?:\b(?:rp|idr)\.?\s*)?\d(?:[\d.,]*\d)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val balanceChange = Regex(
        """bertambah|berkurang|masuk|keluar|terpotong|ditambah|top[ -]?up|isi|added|deducted|increased|decreased""",
        RegexOption.IGNORE_CASE,
    )

    /** Alternatives are tried in order: anything matching `keep` is skipped over untouched. */
    private val numbers = Regex(
        """(?<keep>$AMOUNT|\b\d{4}-\d{2}-\d{2}\b|\b\d{1,2}[/-]\d{1,2}[/-](?:\d{4}|\d{2})\b|\b\d{1,2}[:.]\d{2}(?:[:.]\d{2})?\b|\b\d{1,3}(?:[.,]\d{3})+(?:[.,]\d{2})?\b)""" +
            """|[*•xX]{2,}[ -]?\d+|\d{6,}|\d(?:[ -]?\d){7,}""",
        RegexOption.IGNORE_CASE,
    )

    /** Capitalised words after "to", "from", "hello" and similar. */
    private val nameAfterKeyword = Regex(
        """\b((?i:dari|ke|kepada|oleh|from|to|by|a/?n|a\.n\.?|atas nama|halo|hai|hi|hello|dear|bpk|ibu|sdr))(\.?,?:?\s+)""" +
            """(\p{Lu}[\p{L}.'-]*(?:\s+\p{Lu}[\p{L}.'-]*)*)""",
    )
    private val notAName = Regex("""(?i)(rp|idr)\.?""")

    fun mask(text: String, alwaysMask: Collection<String> = emptyList()): String {
        var out = email.replace(text) { shape(it.value) }
        out = balance.replace(out) { m ->
            val amount = m.groups[2]!!.value
            if (balanceChange.containsMatchIn(m.groups[1]!!.value)) m.value
            else m.value.dropLast(amount.length) + zeroDigits(amount)
        }
        out = numbers.replace(out) { m -> if (m.groups["keep"] != null) m.value else zeroDigits(m.value) }
        out = nameAfterKeyword.replace(out) { m ->
            val name = m.groupValues[3].split(' ').joinToString(" ") { if (notAName.matches(it)) it else shape(it) }
            m.groupValues[1] + m.groupValues[2] + name
        }
        alwaysMask.map(String::trim).filter { it.length >= 2 }.sortedByDescending { it.length }.forEach { word ->
            val whole = Regex("""(?<![\p{L}\d])${Regex.escape(word)}(?![\p{L}\d])""", RegexOption.IGNORE_CASE)
            out = whole.replace(out) { shape(it.value) }
        }
        return out
    }

    private fun zeroDigits(s: String) = s.map { if (it.isDigit()) '0' else it }.joinToString("")

    private fun shape(s: String) = s.map {
        when {
            it.isDigit() -> '0'
            it.isUpperCase() -> 'X'
            it.isLetter() -> 'x'
            else -> it
        }
    }.joinToString("")
}
