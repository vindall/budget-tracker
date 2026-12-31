package id.personal.budget.ui

import id.personal.budget.core.money.*
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

class FormException(message: String) : Exception(message)

@Serializable
enum class Kind(val label: String) {
    SPEND("Spend"), CARD("Card"), INCOME("Income"), TRANSFER("Transfer"), BILL("Card bill"),
}

/** Now for today, noon for other days, and unchanged when an edit keeps the same date. */
fun timeFor(date: LocalDate, original: LocalDateTime? = null): LocalDateTime = when (date) {
    original?.toLocalDate() -> original
    LocalDate.now() -> LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)
    else -> date.atTime(LocalTime.NOON)
}

/** What is typed on the Add/Edit screen. Amounts are digits only; [budget] 0 means Unassigned. */
@Serializable
data class EntryForm(
    val kind: Kind = Kind.SPEND,
    val amount: String = "",
    val date: String = LocalDate.now().toString(),
    val merchant: String = "",
    val note: String = "",
    val account: Long? = null,
    val toAccount: Long? = null,
    val budget: Long? = null,
    val incomeType: IncomeType = IncomeType.PAYCHECK,
    val installment: Boolean = false,
    val months: String = "12",
    val fee: String = "",
    /** Blank means calculated from the total. */
    val monthly: String = "",
    /** Blank means worked out from the date and statement day. */
    val firstMonth: String = "",
    val skipped: Set<Int> = emptySet(),
) {
    val day: LocalDate get() = LocalDate.parse(date)
    val source: Source? get() = budget?.let { if (it == 0L) Unassigned else InBudget(it) }

    fun with(source: Source) = copy(budget = (source as? InBudget)?.budgetId ?: 0)

    val dueMonth: YearMonth
        get() = if (firstMonth.isEmpty()) CardDates().statementMonth(day) else YearMonth.parse(firstMonth)

    /** The plan as typed so far, or null while it is incomplete. */
    fun plan(): InstallmentPlan? {
        val count = months.toIntOrNull()?.takeIf { it in 1..120 } ?: return null
        val plan = InstallmentPlan(
            amount.toAmount(), fee.toAmount(), count, dueMonth, source ?: Unassigned, skipped = skipped,
        )
        return if (monthly.isEmpty()) plan else plan.copy(monthly = monthly.toAmount())
    }

    fun toDetails(book: Book): Details {
        val amount = amount.toAmount()
        fun need(id: Long?, message: String) = id ?: throw FormException(message)
        if (amount <= 0) throw FormException("Enter an amount.")
        return when (kind) {
            Kind.SPEND -> {
                val from = need(account, "Choose an account.")
                val source = source ?: throw FormException("Choose a budget.")
                val chosen = (source as? InBudget)?.let { book.budgets[it.budgetId] }
                if (chosen?.behaviour == Behaviour.SENT_AWAY) SendAway(from, chosen.id, amount)
                else Purchase(from, source, amount)
            }
            Kind.CARD -> {
                val source = source ?: throw FormException("Choose a budget.")
                if (!installment) CardPurchase(source, amount)
                else InstallmentPurchase(plan() ?: throw FormException("Enter 1 to 120 months."))
            }
            Kind.INCOME -> Income(need(account, "Choose an account."), amount, incomeType)
            Kind.TRANSFER -> Transfer(
                need(account, "Choose where it came from."), need(toAccount, "Choose where it went."), amount,
            )
            Kind.BILL -> CardPayment(need(account, "Choose an account."), amount)
        }
    }

    fun toEntry(book: Book, original: Entry? = null) = Entry(
        timeFor(day, original?.at), toDetails(book), merchant.trim(), note.trim(), original?.inboxItemId,
    )

    companion object {
        fun from(entry: Entry): EntryForm {
            val base = EntryForm(date = entry.at.toLocalDate().toString(), merchant = entry.merchant, note = entry.note)
            return when (val d = entry.details) {
                is Purchase -> base.copy(kind = Kind.SPEND, amount = d.amount.toString(), account = d.accountId).with(d.source)
                is SendAway ->
                    base.copy(kind = Kind.SPEND, amount = d.amount.toString(), account = d.accountId, budget = d.budgetId)
                is Income ->
                    base.copy(kind = Kind.INCOME, amount = d.amount.toString(), account = d.accountId, incomeType = d.type)
                is Transfer ->
                    base.copy(kind = Kind.TRANSFER, amount = d.amount.toString(), account = d.from, toAccount = d.to)
                is CardPayment -> base.copy(kind = Kind.BILL, amount = d.amount.toString(), account = d.accountId)
                is CardPurchase -> base.copy(kind = Kind.CARD, amount = d.amount.toString()).with(d.source)
                is InstallmentPurchase -> with(d.plan) {
                    base.copy(
                        kind = Kind.CARD, installment = true, amount = total.toString(), months = months.toString(),
                        fee = if (fee == 0L) "" else fee.toString(),
                        monthly = if (monthly == payable / months) "" else monthly.toString(),
                        firstMonth = firstMonth.toString(), skipped = skipped,
                    ).with(source)
                }
                else -> error("Not edited on this screen")
            }
        }
    }
}
