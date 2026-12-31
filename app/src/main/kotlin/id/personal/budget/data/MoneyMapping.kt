package id.personal.budget.data

import id.personal.budget.core.money.*
import java.time.LocalDateTime
import java.time.YearMonth

fun Account.toRow() = AccountRow(id, name, position, archived)
fun Budget.toRow() = BudgetRow(id, name, keptIn, behaviour.name, position, archived)

fun Posting.toRow(eventId: Long): PostingRow = when (val b = bucket) {
    is InAccount -> PostingRow(eventId, "ACCOUNT", b.accountId, change)
    is InBudget -> PostingRow(eventId, "BUDGET", b.budgetId, change)
    Unassigned -> PostingRow(eventId, "UNASSIGNED", 0, change)
    CardReserve -> PostingRow(eventId, "RESERVE", 0, change)
}

private fun Source.budgetId(): Long? = (this as? InBudget)?.budgetId
private fun source(budgetId: Long?): Source = budgetId?.let(::InBudget) ?: Unassigned

fun Event.toRow(): EventRow {
    fun row(
        type: String, amount: Long? = null, account: Long? = null, to: Long? = null, budget: Long? = null,
        income: IncomeType? = null, related: Long? = null, number: Int? = null,
    ) = EventRow(
        id, type, at.toString(), amount, account, to, budget, income?.name, related, number,
        entry.merchant, entry.note, entry.inboxItemId,
    )
    return when (val d = details) {
        is OpeningBalance -> row("OPENING_BALANCE", d.amount, d.accountId)
        is OpeningCardDebt -> row("OPENING_CARD_DEBT", d.amount)
        is Income -> row("INCOME", d.amount, d.accountId, income = d.type)
        is Split -> row("SPLIT", account = d.fromAccount, income = d.incomeType) // Amounts are read back from its postings.
        is Purchase -> row("PURCHASE", d.amount, d.accountId, budget = d.source.budgetId())
        is SendAway -> row("SEND_AWAY", d.amount, d.accountId, budget = d.budgetId)
        is Transfer -> row("TRANSFER", d.amount, d.from, to = d.to)
        is CardPurchase -> row("CARD_PURCHASE", d.amount, budget = d.source.budgetId())
        is InstallmentPurchase -> row("INSTALLMENT_PURCHASE", d.plan.payable, budget = d.plan.source.budgetId())
        is InstallmentCharge ->
            row("INSTALLMENT_CHARGE", d.amount, budget = d.source.budgetId(), related = d.purchaseId, number = d.number)
        is CardPayment -> row("CARD_PAYMENT", d.amount, d.accountId)
        is Cover -> row("COVER", budget = d.budgetId) // Sources are read back from its postings.
        is Refund -> row("REFUND", d.amount, d.accountId, related = d.originalId)
        is InstallmentRefund -> row("INSTALLMENT_REFUND", related = d.purchaseId)
        is AccountAdjustment -> row("ACCOUNT_ADJUSTMENT", d.change, d.accountId)
        is ReserveAdjustment -> row("RESERVE_ADJUSTMENT", d.change)
    }
}

fun TransferTask.toRow() = TaskRow(id, splitId, budgetId, amount, from, to, eventId, skipped)

fun Event.toPlanRow(): PlanRow? {
    val plan = (details as? InstallmentPurchase)?.plan ?: return null
    return PlanRow(
        id, plan.total, plan.fee, plan.months, plan.monthly, plan.firstMonth.toString(),
        plan.skipped.sorted().joinToString(","),
    )
}

private fun PostingRow.toSource(): Source = if (bucket == "BUDGET") InBudget(refId) else Unassigned

private fun EventRow.toEvent(postings: List<PostingRow>, plan: PlanRow?): Event {
    val details = when (type) {
        "OPENING_BALANCE" -> OpeningBalance(accountId!!, amount!!)
        "OPENING_CARD_DEBT" -> OpeningCardDebt(amount!!)
        "INCOME" -> Income(accountId!!, amount!!, IncomeType.valueOf(incomeType!!))
        "SPLIT" -> Split(postings.filter { it.bucket == "BUDGET" }.associate { it.refId to it.change }, incomeType?.let(IncomeType::valueOf), accountId)
        "PURCHASE" -> Purchase(accountId!!, source(budgetId), amount!!)
        "SEND_AWAY" -> SendAway(accountId!!, budgetId!!, amount!!)
        "TRANSFER" -> Transfer(accountId!!, toAccountId!!, amount!!)
        "CARD_PURCHASE" -> CardPurchase(source(budgetId), amount!!)
        "INSTALLMENT_PURCHASE" -> with(plan!!) {
            InstallmentPurchase(
                InstallmentPlan(
                    total, fee, months, YearMonth.parse(firstMonth), source(budgetId), monthly,
                    skipped.split(',').filter(String::isNotEmpty).map(String::toInt).toSet(),
                ),
            )
        }
        "INSTALLMENT_CHARGE" -> InstallmentCharge(relatedEventId!!, installmentNumber!!, source(budgetId), amount!!)
        "CARD_PAYMENT" -> CardPayment(accountId!!, amount!!)
        "COVER" -> Cover(budgetId!!, postings.filter { it.change < 0 }.associate { it.toSource() to -it.change })
        "REFUND" -> Refund(relatedEventId!!, amount!!, accountId)
        "INSTALLMENT_REFUND" -> InstallmentRefund(relatedEventId!!)
        "ACCOUNT_ADJUSTMENT" -> AccountAdjustment(accountId!!, amount!!)
        "RESERVE_ADJUSTMENT" -> ReserveAdjustment(amount!!)
        else -> error("Unknown event type $type")
    }
    return Event(id, Entry(LocalDateTime.parse(at), details, merchant, note, inboxItemId))
}

fun readBook(
    accounts: List<AccountRow>,
    budgets: List<BudgetRow>,
    events: List<EventRow>,
    postings: List<PostingRow>,
    plans: List<PlanRow>,
    tasks: List<TaskRow>,
    nextId: Long,
): Book {
    val postingsByEvent = postings.groupBy { it.eventId }
    val plansByEvent = plans.associateBy { it.eventId }
    return Book(
        accounts.associate { it.id to Account(it.id, it.name, it.position, it.archived) },
        budgets.associate {
            it.id to Budget(it.id, it.name, it.keptIn, Behaviour.valueOf(it.behaviour), it.position, it.archived)
        },
        events.associate { it.id to it.toEvent(postingsByEvent[it.id].orEmpty(), plansByEvent[it.id]) },
        nextId,
        tasks.associate {
            it.id to TransferTask(
                it.id, it.splitId, it.budgetId, it.amount, it.fromAccountId, it.toAccountId, it.eventId, it.skipped,
            )
        },
    )
}
