package id.personal.budget.core.money

import java.time.LocalDateTime
import java.time.YearMonth

data class Account(val id: Long, val name: String, val position: Int, val archived: Boolean = false)

enum class Behaviour {
    /** Tracked per purchase. */
    PER_PURCHASE,

    /** Kept until needed. */
    SAVINGS,

    /** The whole amount is sent to someone or somewhere else, and counts as spent when sent. */
    SENT_AWAY,
}

data class Budget(
    val id: Long,
    val name: String,
    /** Only a default. A budget can be spent from any account. */
    val keptIn: Long?,
    val behaviour: Behaviour,
    val position: Int,
    val archived: Boolean = false,
)

/** Anything that has a balance. Money in accounts must always equal money across all purposes. */
sealed interface Bucket

data class InAccount(val accountId: Long) : Bucket

/** What money is for, as opposed to where it is. */
sealed interface Purpose : Bucket

/** A purpose that can be spent from. */
sealed interface Source : Purpose

data class InBudget(val budgetId: Long) : Source
data object Unassigned : Source

/** Money set aside to pay the credit card. */
data object CardReserve : Purpose

/** A change to one bucket's balance. */
data class Posting(val bucket: Bucket, val change: Long)

enum class IncomeType { PAYCHECK, BONUS, ALLOWANCE, OTHER }

/** What happened. [Book.postingsOf] defines the effect of each one on balances. */
sealed interface Details

data class OpeningBalance(val accountId: Long, val amount: Long) : Details
data class OpeningCardDebt(val amount: Long) : Details
data class Income(val accountId: Long, val amount: Long, val type: IncomeType) : Details

/** Moves Unassigned money into budgets, keyed by budget id. */
data class Split(
    val amounts: Map<Long, Long>,
    /** The kind of income being split, so the next one of that kind can start from the same amounts. */
    val incomeType: IncomeType? = null,
    /** Where the money is now. Needed to work out which transfers should follow. */
    val fromAccount: Long? = null,
) : Details

data class Purchase(val accountId: Long, val source: Source, val amount: Long) : Details

/** Breakfast or transportation money leaving for its destination. */
data class SendAway(val accountId: Long, val budgetId: Long, val amount: Long) : Details

data class Transfer(val from: Long, val to: Long, val amount: Long) : Details
data class CardPurchase(val source: Source, val amount: Long) : Details

/** Has no effect by itself; each due month adds an [InstallmentCharge]. */
data class InstallmentPurchase(val plan: InstallmentPlan) : Details

/** Created only by [Book.chargeDueInstallments]. [number] counts from 1. */
data class InstallmentCharge(val purchaseId: Long, val number: Int, val source: Source, val amount: Long) : Details

data class CardPayment(val accountId: Long, val amount: Long) : Details

/** Tops up an overspent budget from other budgets or Unassigned. */
data class Cover(val budgetId: Long, val from: Map<Source, Long>) : Details

/** Full or partial refund. [accountId] is where the money arrived, if not the original account. */
data class Refund(val originalId: Long, val amount: Long, val accountId: Long? = null) : Details

/** Cancels an installment purchase: reverses every month charged so far and stops the rest. */
data class InstallmentRefund(val purchaseId: Long) : Details

/** Corrects an account to match reality. [change] may be negative. */
data class AccountAdjustment(val accountId: Long, val change: Long) : Details

/** Corrects the card reserve, moving the difference from or to Unassigned. */
data class ReserveAdjustment(val change: Long) : Details

/**
 * One line of the checklist that follows a split. It is done while the transfer it created exists, so
 * deleting or undoing that transfer reopens it.
 */
data class TransferTask(
    val id: Long,
    val splitId: Long,
    val budgetId: Long,
    val amount: Long,
    val from: Long,
    /** Null when the money leaves for someone or something that is not one of the accounts. */
    val to: Long?,
    val eventId: Long? = null,
    val skipped: Boolean = false,
)

data class Entry(
    val at: LocalDateTime,
    val details: Details,
    val merchant: String = "",
    val note: String = "",
    /** The Inbox item this came from. Each item can be logged only once. */
    val inboxItemId: Long? = null,
)

data class Event(val id: Long, val entry: Entry) {
    val at get() = entry.at
    val details get() = entry.details
}

data class InstallmentPlan(
    val total: Long,
    /** Fees and interest for the whole plan, spread evenly over the months. */
    val fee: Long = 0,
    val months: Int,
    /** The month whose card statement shows the first installment. */
    val firstMonth: YearMonth,
    val source: Source,
    val monthly: Long = if (months > 0) (total + fee) / months else 0,
    /** Months whose charge the user deleted, so it is not created again. */
    val skipped: Set<Int> = emptySet(),
) {
    val payable get() = Math.addExact(total, fee)

    fun month(number: Int): YearMonth = firstMonth.plusMonths(number - 1L)

    /** The last month absorbs whatever does not divide evenly. */
    fun amount(number: Int): Long = if (number < months) monthly else payable - monthly * (months - 1)
}

enum class Problem(val message: String) {
    INVALID_AMOUNT("Amounts must be more than zero."),
    NOTHING_CHOSEN("Choose at least one budget."),
    SAME_ACCOUNT("Choose two different accounts."),
    COVERS_ITSELF("A budget cannot cover itself."),
    INVALID_PLAN("These installments do not add up. Check the months and monthly amount."),
    MISSING_REFERENCE("This refers to something that no longer exists."),
    NOT_REFUNDABLE("Only spending can be refunded."),
    REFUND_TOO_LARGE("Refunds cannot be more than the original amount."),
    NOT_ENOUGH_MONEY("There is not enough money there."),
    ARCHIVED_IN_USE("An archived account or budget must stay at zero. Restore it first."),
    CHANGED_SINCE("This has changed since, so it cannot be undone."),
    CREATED_AUTOMATICALLY("Monthly installment charges are created automatically."),
    ALREADY_LOGGED("This item was already logged."),
    CARD_DEBT_TOO_SMALL("The card balance is smaller than the installments still to come."),
    INVALID_NAME("Enter a name."),
}

class MoneyException(val problem: Problem) : Exception(problem.message)

internal fun ensure(condition: Boolean, problem: Problem) {
    if (!condition) throw MoneyException(problem)
}
