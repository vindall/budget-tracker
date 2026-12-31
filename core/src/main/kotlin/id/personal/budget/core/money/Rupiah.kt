package id.personal.budget.core.money

/** Whole rupiah in Indonesian format: Rp45.000, or -Rp30.000. */
fun formatRupiah(amount: Long): String {
    val digits = amount.toString().removePrefix("-")
    val grouped = digits.reversed().chunked(3).joinToString(".").reversed()
    return (if (amount < 0) "-" else "") + "Rp" + grouped
}
