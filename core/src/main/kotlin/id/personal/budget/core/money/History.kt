package id.personal.budget.core.money

import java.time.YearMonth

data class HistoryFilter(
    val text: String = "",
    val source: Source? = null,
    val accountId: Long? = null,
    val month: YearMonth? = null,
)

/** Matching events, newest first. */
fun Book.history(filter: HistoryFilter): List<Event> {
    val words = filter.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return events.values.filter { event ->
        val buckets = bucketsOf(event)
        (filter.source == null || filter.source in buckets) &&
            (filter.accountId == null || InAccount(filter.accountId) in buckets) &&
            (filter.month == null || YearMonth.from(event.at) == filter.month) &&
            (words.isEmpty() || searchText(event).let { text -> words.all { text.contains(it, ignoreCase = true) } })
    }.sortedWith(compareByDescending<Event> { it.at }.thenByDescending { it.id })
}

/** Everything an event touches. An installment purchase moves no money yet, but still has a budget. */
fun Book.bucketsOf(event: Event): Set<Bucket> {
    val plan = (event.details as? InstallmentPurchase)?.plan
    return postingsOf(event).map { it.bucket }.toSet() + listOfNotNull(plan?.source)
}

private fun Book.searchText(event: Event): String {
    val amount = amountOf(event)
    return listOf(
        event.entry.merchant, event.entry.note, typeName(event.details), amount.toString(), formatRupiah(amount),
        bucketsOf(event).joinToString(" ", transform = ::nameOf),
    ).joinToString(" ")
}

fun Book.nameOf(bucket: Bucket): String = when (bucket) {
    is InAccount -> accounts[bucket.accountId]?.name ?: "?"
    is InBudget -> budgets[bucket.budgetId]?.name ?: "?"
    Unassigned -> "Unassigned"
    CardReserve -> "Card reserve"
}

/** The headline amount of an event. Negative only for downward corrections. */
fun Book.amountOf(event: Event): Long = when (val d = event.details) {
    is OpeningBalance -> d.amount
    is OpeningCardDebt -> d.amount
    is Income -> d.amount
    is Split -> d.amounts.values.sum()
    is Purchase -> d.amount
    is SendAway -> d.amount
    is Transfer -> d.amount
    is CardPurchase -> d.amount
    is InstallmentPurchase -> d.plan.payable
    is InstallmentCharge -> d.amount
    is CardPayment -> d.amount
    is Cover -> d.from.values.sum()
    is Refund -> d.amount
    is InstallmentRefund -> chargesOf(d.purchaseId).sumOf { (it.details as InstallmentCharge).amount }
    is AccountAdjustment -> d.change
    is ReserveAdjustment -> d.change
}

fun typeName(details: Details): String = when (details) {
    is OpeningBalance -> "Opening balance"
    is OpeningCardDebt -> "Opening card balance"
    is Income -> when (details.type) {
        IncomeType.PAYCHECK -> "Paycheck"
        IncomeType.BONUS -> "Bonus"
        IncomeType.ALLOWANCE -> "Allowance"
        IncomeType.OTHER -> "Income"
    }
    is Split -> "Split"
    is Purchase -> "Spending"
    is SendAway -> "Sent"
    is Transfer -> "Transfer"
    is CardPurchase -> "Card purchase"
    is InstallmentPurchase -> "Installment purchase"
    is InstallmentCharge -> "Installment ${details.number}"
    is CardPayment -> "Card bill payment"
    is Cover -> "Cover overspend"
    is Refund -> "Refund"
    is InstallmentRefund -> "Installment refund"
    is AccountAdjustment -> "Balance correction"
    is ReserveAdjustment -> "Card reserve correction"
}

/** One row per balance change, oldest first, so it can be summed by account or budget in a spreadsheet. */
fun Book.toCsv(): String = buildString {
    append("event_id,date,time,type,merchant,note,where_or_what_for,change\r\n")
    history(HistoryFilter()).asReversed().forEach { event ->
        val shared = listOf(
            event.id.toString(), event.at.toLocalDate().toString(), "%02d:%02d".format(event.at.hour, event.at.minute),
            typeName(event.details), event.entry.merchant, event.entry.note,
        ).map(::csvCell)
        postingsOf(event).forEach { posting ->
            append((shared + csvCell(nameOf(posting.bucket)) + posting.change.toString()).joinToString(","))
            append("\r\n")
        }
    }
}

private fun csvCell(text: String): String {
    // Spreadsheets run cells starting with these as formulas, and merchant names come from outside.
    val safe = if (text.isNotEmpty() && text[0] in "=+-@\t\r") "'$text" else text
    return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
}
