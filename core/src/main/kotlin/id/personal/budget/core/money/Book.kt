package id.personal.budget.core.money

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * Everything the app knows about the user's money, as one immutable value. Balances are always worked
 * out from [events]. Every operation returns a new, fully checked book or throws [MoneyException].
 */
data class Book(
    val accounts: Map<Long, Account> = emptyMap(),
    val budgets: Map<Long, Budget> = emptyMap(),
    val events: Map<Long, Event> = emptyMap(),
    /** Ids are never reused, so an undone or deleted item cannot be confused with a later one. */
    val nextId: Long = 1,
    val tasks: Map<Long, TransferTask> = emptyMap(),
) {
    // ---- Reading ----

    val balances: Map<Bucket, Long> by lazy {
        val sums = HashMap<Bucket, Long>()
        events.values.forEach { event ->
            postingsOf(event).forEach { sums.merge(it.bucket, it.change, Math::addExact) }
        }
        sums
    }

    fun balance(bucket: Bucket): Long = balances[bucket] ?: 0

    /** Zero when the core rule holds: accounts = budgets + Unassigned + card reserve. */
    val imbalance: Long
        get() = balances.entries.sumOf { (bucket, amount) -> if (bucket is InAccount) amount else -amount }

    fun overspentBudgets(): List<Budget> =
        budgets.values.filter { balance(InBudget(it.id)) < 0 }.sortedBy { it.position }

    private val refunds by lazy {
        events.values.filter { it.details is Refund }.groupBy { (it.details as Refund).originalId }
    }
    private val charges by lazy {
        events.values.filter { it.details is InstallmentCharge }.groupBy { (it.details as InstallmentCharge).purchaseId }
    }
    private val cancellations by lazy {
        events.values.filter { it.details is InstallmentRefund }.groupBy { (it.details as InstallmentRefund).purchaseId }
    }

    fun chargesOf(purchaseId: Long): List<Event> = charges[purchaseId].orEmpty()

    fun activeAccounts(): List<Account> = accounts.values.filter { !it.archived }.sortedBy { it.position }
    fun activeBudgets(): List<Budget> = budgets.values.filter { !it.archived }.sortedBy { it.position }

    private fun isDone(task: TransferTask) = task.eventId != null && task.eventId in events

    /** Transfers still to be made after a split, oldest first. */
    fun openTasks(): List<TransferTask> =
        tasks.values.filter { !it.skipped && !isDone(it) && it.splitId in events }.sortedBy { it.id }

    /** Breakfast or transportation money still in the budget because it has not been sent yet. */
    fun waitingToTransfer(budgetId: Long): Long =
        openTasks().filter { it.budgetId == budgetId && it.to == null }.map { it.amount }.total()
            .coerceAtMost(balance(InBudget(budgetId)).coerceAtLeast(0))

    /** The amounts used last time for this kind of income, without budgets archived since. */
    fun lastSplit(type: IncomeType): Map<Long, Long> {
        val last = events.values.filter { (it.details as? Split)?.incomeType == type }
            .maxWithOrNull(compareBy({ it.at }, { it.id }))
        return (last?.details as? Split)?.amounts.orEmpty().filterKeys { budgets[it]?.archived == false }
    }

    /** The budget to preselect for an account: only when it is the single budget kept there. */
    fun usualBudget(accountId: Long): Budget? = activeBudgets().singleOrNull { it.keptIn == accountId }

    /**
     * Budgets to ask about again at month end: overspent when the month closed and still overspent
     * now. [lastAsked] is the last month already asked about.
     */
    fun monthEndOverspends(today: LocalDate, lastAsked: YearMonth?): List<Budget> {
        val month = closingMonth(today)
        if (lastAsked != null && lastAsked >= month) return emptyList()
        val atClose = HashMap<Bucket, Long>()
        events.values.filter { YearMonth.from(it.at) <= month }.forEach { event ->
            postingsOf(event).forEach { atClose.merge(it.bucket, it.change, Math::addExact) }
        }
        return overspentBudgets().filter { (atClose[InBudget(it.id)] ?: 0) < 0 }
    }

    /** Installments not charged yet. This debt does not reduce today's budgets. */
    fun upcomingInstallments(): List<UpcomingInstallment> = events.values.flatMap { event ->
        val plan = (event.details as? InstallmentPurchase)?.plan ?: return@flatMap emptyList()
        if (event.id in cancellations) return@flatMap emptyList()
        val done = plan.skipped + chargesOf(event.id).map { (it.details as InstallmentCharge).number }
        (1..plan.months).filter { it !in done }
            .map { UpcomingInstallment(event.id, it, plan.month(it), plan.source, plan.amount(it)) }
    }.sortedWith(compareBy({ it.month }, { it.purchaseId }))

    /** Spending minus refunds, by source, for one calendar month. */
    fun spentIn(month: YearMonth): Map<Source, Long> {
        val spent = HashMap<Source, Long>()
        events.values.filter { YearMonth.from(it.at) == month }.forEach { event ->
            when (event.details) {
                is Purchase, is SendAway, is CardPurchase, is InstallmentCharge, is Refund, is InstallmentRefund ->
                    postingsOf(event).forEach { (bucket, change) ->
                        if (bucket is Source) spent.merge(bucket, -change, Math::addExact)
                    }
                else -> {}
            }
        }
        return spent
    }

    /** The single definition of what each kind of event does to balances. */
    fun postingsOf(event: Event): List<Posting> = when (val d = event.details) {
        is OpeningBalance -> listOf(Posting(InAccount(d.accountId), d.amount), Posting(Unassigned, d.amount))
        is OpeningCardDebt -> listOf(Posting(Unassigned, -d.amount), Posting(CardReserve, d.amount))
        is Income -> listOf(Posting(InAccount(d.accountId), d.amount), Posting(Unassigned, d.amount))
        is Split -> d.amounts.map { (id, amount) -> Posting(InBudget(id), amount) } +
            Posting(Unassigned, -d.amounts.values.total())
        is Purchase -> listOf(Posting(InAccount(d.accountId), -d.amount), Posting(d.source, -d.amount))
        is SendAway -> listOf(Posting(InAccount(d.accountId), -d.amount), Posting(InBudget(d.budgetId), -d.amount))
        is Transfer -> listOf(Posting(InAccount(d.from), -d.amount), Posting(InAccount(d.to), d.amount))
        is CardPurchase -> listOf(Posting(d.source, -d.amount), Posting(CardReserve, d.amount))
        is InstallmentPurchase -> emptyList()
        is InstallmentCharge -> listOf(Posting(d.source, -d.amount), Posting(CardReserve, d.amount))
        is CardPayment -> listOf(Posting(InAccount(d.accountId), -d.amount), Posting(CardReserve, -d.amount))
        is Cover -> d.from.map { (source, amount) -> Posting(source, -amount) } +
            Posting(InBudget(d.budgetId), d.from.values.total())
        is Refund -> when (val original = events[d.originalId]?.details) {
            is Purchase -> listOf(
                Posting(InAccount(d.accountId ?: original.accountId), d.amount),
                Posting(original.source, d.amount),
            )
            is SendAway -> listOf(
                Posting(InAccount(d.accountId ?: original.accountId), d.amount),
                Posting(InBudget(original.budgetId), d.amount),
            )
            is CardPurchase -> listOf(Posting(original.source, d.amount), Posting(CardReserve, -d.amount))
            null -> throw MoneyException(Problem.MISSING_REFERENCE)
            else -> throw MoneyException(Problem.NOT_REFUNDABLE)
        }
        is InstallmentRefund -> chargesOf(d.purchaseId).flatMap { charge ->
            postingsOf(charge).map { it.copy(change = -it.change) }
        }.groupBy { it.bucket }.map { (bucket, parts) -> Posting(bucket, parts.map { it.change }.total()) }
        is AccountAdjustment -> listOf(Posting(InAccount(d.accountId), d.change), Posting(Unassigned, d.change))
        is ReserveAdjustment -> listOf(Posting(Unassigned, -d.change), Posting(CardReserve, d.change))
    }

    // ---- Changing events ----

    /** Logs an entry. Logging the same Inbox item again, as with a double tap, changes nothing. */
    fun add(entry: Entry, today: LocalDate): Book {
        if (entry.inboxItemId != null && events.values.any { it.entry.inboxItemId == entry.inboxItemId }) return this
        ensure(entry.details !is InstallmentCharge, Problem.CREATED_AUTOMATICALLY)
        return with(Event(nextId, entry)).copy(nextId = nextId + 1)
            .planTransfers(nextId)
            .chargeDueInstallments(today)
            .checked().alsoFunded(entry.details)
    }

    /**
     * Replaces an event. This also converts between regular and installment card purchases: the old
     * effect disappears with the old details, and any months already due are charged.
     */
    fun edit(id: Long, entry: Entry, today: LocalDate): Book {
        val old = events[id] ?: throw MoneyException(Problem.MISSING_REFERENCE)
        val oldDetails = old.details
        val newDetails = entry.details
        if (oldDetails is InstallmentCharge || newDetails is InstallmentCharge) {
            ensure(
                oldDetails is InstallmentCharge && newDetails is InstallmentCharge &&
                    oldDetails.purchaseId == newDetails.purchaseId && oldDetails.number == newDetails.number,
                Problem.CREATED_AUTOMATICALLY,
            )
        }
        var next = with(Event(id, entry))
        if (oldDetails is InstallmentPurchase) {
            // Recreate charges from the new plan, but keep months the user changed by hand.
            val newMonths = (newDetails as? InstallmentPurchase)?.plan?.months ?: 0
            val outdated = chargesOf(id).filter {
                val number = (it.details as InstallmentCharge).number
                number > newMonths || it.entry == chargeEntry(old, oldDetails.plan, number)
            }
            next = next.copy(events = next.events - outdated.map { it.id }.toSet())
        }
        if (newDetails is Split) next = next.planTransfers(id)
        return next.chargeDueInstallments(today).checked().alsoFunded(newDetails)
    }

    /** Creates the checklist for a split. After an edit, transfers already made or skipped are kept. */
    private fun planTransfers(splitId: Long): Book {
        val split = events.getValue(splitId).details as? Split ?: return this
        val from = split.fromAccount ?: return this
        val (settled, open) = tasks.values.filter { it.splitId == splitId }.partition { it.skipped || isDone(it) }
        var next = copy(tasks = tasks - open.map { it.id }.toSet())
        split.amounts.forEach { (budgetId, amount) ->
            val budget = budgets[budgetId] ?: return@forEach
            val to = if (budget.behaviour == Behaviour.SENT_AWAY) null else budget.keptIn
            if (budget.behaviour != Behaviour.SENT_AWAY && (to == null || to == from)) return@forEach
            val remaining = amount - settled.filter { it.budgetId == budgetId }.map { it.amount }.total()
            if (remaining <= 0) return@forEach
            val task = TransferTask(next.nextId, splitId, budgetId, remaining, from, to)
            next = next.copy(tasks = next.tasks + (task.id to task), nextId = next.nextId + 1)
        }
        return next
    }

    /** Records the transfer a checklist line stands for. Ticking a line that is already done does nothing. */
    fun completeTask(taskId: Long, amount: Long, from: Long, at: LocalDateTime): Book {
        val task = openTasks().find { it.id == taskId } ?: return this
        val details = if (task.to == null) SendAway(from, task.budgetId, amount) else Transfer(from, task.to, amount)
        val next = add(Entry(at, details), at.toLocalDate())
        // The amount becomes what was really sent, so a later edit of the split plans only the rest.
        return next.copy(tasks = next.tasks + (taskId to task.copy(amount = amount, from = from, eventId = nextId))).checked()
    }

    /** Drops a checklist line without moving money, for example if enough is already in the account. */
    fun skipTask(taskId: Long): Book {
        val task = tasks[taskId] ?: throw MoneyException(Problem.MISSING_REFERENCE)
        return copy(tasks = tasks + (taskId to task.copy(skipped = true)))
    }

    /** Deletes an event along with its refunds and, for an installment purchase, its charges. */
    fun delete(id: Long): Book {
        val event = events[id] ?: throw MoneyException(Problem.MISSING_REFERENCE)
        val removed = listOf(event) + refunds[id].orEmpty() + chargesOf(id) + cancellations[id].orEmpty()
        var next = copy(events = events - removed.map { it.id }.toSet())
        val details = event.details
        if (details is InstallmentCharge) {
            val purchase = events.getValue(details.purchaseId)
            val plan = (purchase.details as InstallmentPurchase).plan
            next = next.with(
                purchase.copy(
                    entry = purchase.entry.copy(
                        details = InstallmentPurchase(plan.copy(skipped = plan.skipped + details.number)),
                    ),
                ),
            )
        }
        return next.checked()
    }

    /**
     * Charges every installment whose month has started. Running it again, or after months of the app
     * being closed, still charges each month exactly once and dates it in the month it was due.
     */
    fun chargeDueInstallments(today: LocalDate): Book {
        var next = this
        events.values.filter { it.details is InstallmentPurchase && it.id !in cancellations }.sortedBy { it.id }.forEach { purchase ->
            val plan = (purchase.details as InstallmentPurchase).plan
            val done = plan.skipped + chargesOf(purchase.id).map { (it.details as InstallmentCharge).number }
            for (number in 1..plan.months) {
                if (plan.month(number).atDay(1) > today) break
                if (number in done) continue
                next = next.with(Event(next.nextId, chargeEntry(purchase, plan, number))).copy(nextId = next.nextId + 1)
            }
        }
        return next
    }

    private fun chargeEntry(purchase: Event, plan: InstallmentPlan, number: Int) = Entry(
        // Never before the purchase itself, if the first due month had already started.
        at = maxOf(plan.month(number).atDay(1).atStartOfDay(), purchase.at),
        details = InstallmentCharge(purchase.id, number, plan.source, plan.amount(number)),
        merchant = purchase.entry.merchant,
    )

    /** Records the difference between the calculated and real balance. No event if they already match. */
    fun correctAccount(accountId: Long, actual: Long, at: LocalDateTime): Book {
        val change = Math.subtractExact(actual, balance(InAccount(accountId)))
        return if (change == 0L) this else add(Entry(at, AccountAdjustment(accountId, change)), at.toLocalDate())
    }

    fun correctReserve(actual: Long, at: LocalDateTime): Book {
        val change = Math.subtractExact(actual, balance(CardReserve))
        return if (change == 0L) this else add(Entry(at, ReserveAdjustment(change)), at.toLocalDate())
    }

    /**
     * Records the starting position. [fullCardBalance] includes installments still to come, which are
     * taken out here because each one reaches the reserve later, when its month is charged.
     */
    fun open(
        at: LocalDateTime,
        accountBalances: Map<Long, Long>,
        fullCardBalance: Long,
        runningInstallments: List<Pair<String, InstallmentPlan>>,
    ): Book {
        val toCome = runningInstallments.map { it.second.payable }.total()
        val cardDebt = fullCardBalance - toCome
        ensure(cardDebt >= 0, Problem.CARD_DEBT_TOO_SMALL)
        val today = at.toLocalDate()
        var book = this
        accountBalances.filterValues { it != 0L }.forEach { (id, amount) ->
            book = book.add(Entry(at, OpeningBalance(id, amount)), today)
        }
        if (cardDebt > 0) book = book.add(Entry(at, OpeningCardDebt(cardDebt)), today)
        runningInstallments.forEach { (name, plan) ->
            book = book.add(Entry(at, InstallmentPurchase(plan), merchant = name), today)
        }
        return book
    }

    // ---- Accounts and budgets ----

    fun addAccount(name: String): Book {
        val position = (accounts.values.maxOfOrNull { it.position } ?: -1) + 1
        return copy(accounts = accounts + (nextId to Account(nextId, name, position)), nextId = nextId + 1).checked()
    }

    fun addBudget(name: String, keptIn: Long?, behaviour: Behaviour): Book {
        val position = (budgets.values.maxOfOrNull { it.position } ?: -1) + 1
        return copy(
            budgets = budgets + (nextId to Budget(nextId, name, keptIn, behaviour, position)),
            nextId = nextId + 1,
        ).checked()
    }

    /** Renames, archives or restores. */
    fun update(account: Account): Book {
        ensure(account.id in accounts, Problem.MISSING_REFERENCE)
        return copy(accounts = accounts + (account.id to account)).checked()
    }

    fun update(budget: Budget): Book {
        ensure(budget.id in budgets, Problem.MISSING_REFERENCE)
        return copy(budgets = budgets + (budget.id to budget)).checked()
    }

    fun reorderAccounts(ids: List<Long>): Book {
        ensure(ids.toSet() == accounts.keys && ids.size == accounts.size, Problem.MISSING_REFERENCE)
        return copy(accounts = accounts.mapValues { (id, account) -> account.copy(position = ids.indexOf(id)) })
    }

    fun reorderBudgets(ids: List<Long>): Book {
        ensure(ids.toSet() == budgets.keys && ids.size == budgets.size, Problem.MISSING_REFERENCE)
        return copy(budgets = budgets.mapValues { (id, budget) -> budget.copy(position = ids.indexOf(id)) })
    }

    // ---- Checks ----

    private fun with(event: Event) = copy(events = events + (event.id to event))

    /** Moving money between purposes may not take it from an empty place. Spending may overspend. */
    private fun Book.alsoFunded(details: Details): Book {
        val sources = when (details) {
            is Split -> setOf(Unassigned)
            is Cover -> details.from.keys
            else -> emptySet()
        }
        sources.forEach {
            ensure(balance(it) >= 0 || balance(it) >= this@Book.balance(it), Problem.NOT_ENOUGH_MONEY)
        }
        return this
    }

    /** Verifies the whole book, so no sequence of changes can leave it inconsistent. */
    fun checked(): Book {
        accounts.values.forEach { ensure(it.name.isNotBlank(), Problem.INVALID_NAME) }
        budgets.values.forEach {
            ensure(it.name.isNotBlank(), Problem.INVALID_NAME)
            ensure(it.keptIn == null || it.keptIn in accounts, Problem.MISSING_REFERENCE)
        }
        val inboxIds = events.values.mapNotNull { it.entry.inboxItemId }
        ensure(inboxIds.size == inboxIds.toSet().size, Problem.ALREADY_LOGGED)
        events.values.forEach { event ->
            checkDetails(event.details)
            postingsOf(event).forEach { (bucket, _) ->
                when (bucket) {
                    is InAccount -> ensure(bucket.accountId in accounts, Problem.MISSING_REFERENCE)
                    is InBudget -> ensure(bucket.budgetId in budgets, Problem.MISSING_REFERENCE)
                    Unassigned, CardReserve -> {}
                }
            }
        }
        tasks.values.forEach { task ->
            ensure(
                task.budgetId in budgets && task.from in accounts && (task.to == null || task.to in accounts),
                Problem.MISSING_REFERENCE,
            )
        }
        check(imbalance == 0L) { "Accounts and purposes differ" }

        accounts.values.filter { it.archived }.forEach { account ->
            ensure(balance(InAccount(account.id)) == 0L, Problem.ARCHIVED_IN_USE)
            ensure(budgets.values.none { it.keptIn == account.id && !it.archived }, Problem.ARCHIVED_IN_USE)
        }
        val upcoming = upcomingInstallments().map { it.source }.toSet()
        budgets.values.filter { it.archived }.forEach {
            ensure(balance(InBudget(it.id)) == 0L && InBudget(it.id) !in upcoming, Problem.ARCHIVED_IN_USE)
        }
        return this
    }

    private fun checkDetails(details: Details) {
        fun positive(amount: Long) = ensure(amount > 0, Problem.INVALID_AMOUNT)
        when (details) {
            is OpeningBalance -> ensure(details.amount != 0L, Problem.INVALID_AMOUNT)
            is OpeningCardDebt -> positive(details.amount)
            is Income -> positive(details.amount)
            is Split -> {
                ensure(details.amounts.isNotEmpty(), Problem.NOTHING_CHOSEN)
                details.amounts.values.forEach(::positive)
                ensure(details.fromAccount == null || details.fromAccount in accounts, Problem.MISSING_REFERENCE)
            }
            is Purchase -> positive(details.amount)
            is SendAway -> positive(details.amount)
            is Transfer -> {
                positive(details.amount)
                ensure(details.from != details.to, Problem.SAME_ACCOUNT)
            }
            is CardPurchase -> positive(details.amount)
            is InstallmentPurchase -> {
                val plan = details.plan
                positive(plan.total)
                ensure(plan.fee >= 0, Problem.INVALID_AMOUNT)
                ensure(plan.months in 1..120 && plan.monthly > 0, Problem.INVALID_PLAN)
                ensure(plan.monthly <= plan.payable && plan.amount(plan.months) > 0, Problem.INVALID_PLAN)
                (plan.source as? InBudget)?.let { ensure(it.budgetId in budgets, Problem.MISSING_REFERENCE) }
            }
            is InstallmentCharge -> {
                positive(details.amount)
                ensure(events[details.purchaseId]?.details is InstallmentPurchase, Problem.MISSING_REFERENCE)
                ensure(
                    chargesOf(details.purchaseId).count { (it.details as InstallmentCharge).number == details.number } == 1,
                    Problem.ALREADY_LOGGED,
                )
            }
            is CardPayment -> positive(details.amount)
            is Cover -> {
                ensure(details.from.isNotEmpty(), Problem.NOTHING_CHOSEN)
                details.from.values.forEach(::positive)
                ensure(InBudget(details.budgetId) !in details.from, Problem.COVERS_ITSELF)
            }
            is Refund -> {
                positive(details.amount)
                val original = when (val d = events[details.originalId]?.details) {
                    is Purchase -> d.amount
                    is SendAway -> d.amount
                    is CardPurchase -> d.amount
                    null -> throw MoneyException(Problem.MISSING_REFERENCE)
                    else -> throw MoneyException(Problem.NOT_REFUNDABLE)
                }
                val refunded = refunds.getValue(details.originalId).map { (it.details as Refund).amount }.total()
                ensure(refunded <= original, Problem.REFUND_TOO_LARGE)
            }
            is InstallmentRefund -> {
                ensure(events[details.purchaseId]?.details is InstallmentPurchase, Problem.NOT_REFUNDABLE)
                ensure(cancellations.getValue(details.purchaseId).size == 1, Problem.REFUND_TOO_LARGE)
            }
            is AccountAdjustment -> ensure(details.change != 0L, Problem.INVALID_AMOUNT)
            is ReserveAdjustment -> ensure(details.change != 0L, Problem.INVALID_AMOUNT)
        }
    }
}

data class UpcomingInstallment(
    val purchaseId: Long,
    val number: Int,
    val month: YearMonth,
    val source: Source,
    val amount: Long,
)

/** The result of one operation, kept so that it can be undone. */
data class Change(val before: Book, val after: Book) {
    private val touched = (before.events.keys + after.events.keys)
        .filter { before.events[it] != after.events[it] }.toSet()
    private val touchedTasks = (before.tasks.keys + after.tasks.keys)
        .filter { before.tasks[it] != after.tasks[it] }.toSet()

    /** Budgets this change pushed (further) below zero, so the app should ask what covers them. */
    val newlyOverspent: List<Budget> = after.overspentBudgets()
        .filter { after.balance(InBudget(it.id)) < before.balance(InBudget(it.id)) }

    /** Reverses only this change's events and checklist lines, leaving anything logged since then alone. */
    fun undo(current: Book): Book {
        ensure(
            touched.all { current.events[it] == after.events[it] } &&
                touchedTasks.all { current.tasks[it] == after.tasks[it] },
            Problem.CHANGED_SINCE,
        )
        return current.copy(
            events = current.events - touched + before.events.filterKeys { it in touched },
            tasks = current.tasks - touchedTasks + before.tasks.filterKeys { it in touchedTasks },
        ).checked()
    }
}

/** The month whose end is today or most recently passed. */
fun closingMonth(today: LocalDate): YearMonth {
    val month = YearMonth.from(today)
    return if (today == month.atEndOfMonth()) month else month.minusMonths(1)
}

/** Adds with an overflow check rather than silently wrapping round. */
internal fun Collection<Long>.total(): Long = fold(0L, Math::addExact)
