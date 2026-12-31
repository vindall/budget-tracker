package id.personal.budget.core.money

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BookTest {
    private val jan10 = LocalDate.of(2026, 1, 10)
    private val base = defaultBook()
    private val bca = base.accounts.values.single { it.name == "BCA" }.id
    private val goPay = base.accounts.values.single { it.name == "GoPay" }.id
    private val lunch = base.budgets.values.single { it.name == "Lunch & snacks" }.id
    private val weekends = base.budgets.values.single { it.name == "Weekends" }.id
    private val breakfast = base.budgets.values.single { it.name == "Breakfast" }.id

    private fun Book.log(details: Details, date: LocalDate = jan10, today: LocalDate = date, inbox: Long? = null) =
        add(Entry(date.atTime(12, 0), details, inboxItemId = inbox), today)
    private fun Book.change(id: Long, details: Details, today: LocalDate = jan10) =
        edit(id, events.getValue(id).entry.copy(details = details), today)
    private val Book.lastId get() = events.keys.max()
    private fun Book.budget(id: Long) = balance(InBudget(id))
    private fun Book.account(id: Long) = balance(InAccount(id))
    private val Book.reserve get() = balance(CardReserve)
    private val Book.unassigned get() = balance(Unassigned)
    private fun fails(problem: Problem, block: () -> Unit) =
        assertEquals(problem, assertFailsWith<MoneyException> { block() }.problem)

    private val funded = base.log(Income(bca, 2_000_000, IncomeType.PAYCHECK))
        .log(Split(mapOf(lunch to 500_000L, weekends to 1_000_000L)))
    private fun plan(total: Long = 1_200_000, months: Int = 12, first: YearMonth = YearMonth.of(2026, 1), fee: Long = 0) =
        InstallmentPlan(total, fee, months, first, InBudget(weekends))

    @Test fun `required scenario`() {
        val scenario = RequiredScenario(base)
        var book = base
        val overspendPrompts = mutableListOf<String>()
        scenario.steps.forEach { step ->
            val before = book
            book = step.run(book)
            step.expected.forEach { (bucket, amount) -> assertEquals(amount, book.balance(bucket), "${step.name}: $bucket") }
            assertEquals(0, book.imbalance, step.name)
            Change(before, book).newlyOverspent.forEach { overspendPrompts += "${step.name}: ${it.name}" }
            if (step.name == "Pay card bill") {
                assertEquals(before.spentIn(YearMonth.of(2026, 1)), book.spentIn(YearMonth.of(2026, 1)))
            }
        }
        assertEquals(listOf("Lunch from BCA overspends: Lunch & snacks"), overspendPrompts)
        assertEquals(1_100_000, book.upcomingInstallments().sumOf { it.amount })
    }

    @Test fun `double tap logs once but identical purchases both count`() {
        val once = funded.log(Purchase(bca, InBudget(lunch), 45_000), inbox = 7)
        assertSame(once, once.log(Purchase(bca, InBudget(lunch), 45_000), inbox = 7))
        val twice = once.log(Purchase(bca, InBudget(lunch), 45_000), inbox = 8)
        assertEquals(500_000 - 90_000, twice.budget(lunch))
    }

    @Test fun `transfers are neither income nor spending`() {
        val book = funded.log(Transfer(bca, goPay, 300_000))
        assertEquals(1_700_000, book.account(bca))
        assertEquals(300_000, book.account(goPay))
        assertEquals(500_000, book.budget(lunch))
        assertTrue(book.spentIn(YearMonth.of(2026, 1)).isEmpty())
        fails(Problem.SAME_ACCOUNT) { funded.log(Transfer(bca, bca, 1)) }
    }

    @Test fun `split and cover cannot use money that is not there but spending can`() {
        fails(Problem.NOT_ENOUGH_MONEY) { funded.log(Split(mapOf(lunch to 500_001L))) }
        fails(Problem.NOT_ENOUGH_MONEY) { funded.log(Cover(lunch, mapOf(InBudget(weekends) to 1_000_001L))) }
        val split = funded.events.values.single { it.details is Split }.id
        fails(Problem.NOT_ENOUGH_MONEY) { funded.change(split, Split(mapOf(lunch to 2_000_001L))) }
        assertEquals(0, funded.change(split, Split(mapOf(lunch to 2_000_000L))).unassigned)
        assertEquals(-100, funded.log(Purchase(bca, InBudget(lunch), 500_100)).budget(lunch))
        assertEquals(499_000, funded.log(Purchase(bca, Unassigned, 1_000)).unassigned)
    }

    @Test fun `cover can be split across several sources`() {
        val book = funded.log(Purchase(bca, InBudget(lunch), 600_000))
            .log(Cover(lunch, mapOf(InBudget(weekends) to 60_000L, Unassigned to 40_000L)))
        assertEquals(0, book.budget(lunch))
        assertEquals(940_000, book.budget(weekends))
        assertEquals(460_000, book.unassigned)
    }

    @Test fun `uneven installments put the difference in the last month`() {
        val uneven = plan(total = 1_000_000, months = 3)
        assertEquals(listOf(333_333L, 333_333L, 333_334L), (1..3).map(uneven::amount))
        val withFee = plan(total = 1_000_000, months = 3, fee = 50_000)
        assertEquals(1_050_000, (1..3).sumOf(withFee::amount))
        assertEquals(350_000, withFee.monthly)
        val custom = uneven.copy(monthly = 400_000)
        assertEquals(200_000, custom.amount(3))
        fails(Problem.INVALID_PLAN) { funded.log(InstallmentPurchase(uneven.copy(monthly = 500_000))) }
        fails(Problem.INVALID_PLAN) { funded.log(InstallmentPurchase(uneven.copy(monthly = Long.MAX_VALUE / 2))) }
        fails(Problem.INVALID_PLAN) { funded.log(InstallmentPurchase(plan(months = 0))) }
    }

    @Test fun `installments catch up after two unopened months and charge once`() {
        val start = funded.log(InstallmentPurchase(plan(first = YearMonth.of(2026, 2))))
        assertEquals(0, start.reserve)
        assertEquals(start, start.chargeDueInstallments(LocalDate.of(2026, 1, 31)))
        val march = start.chargeDueInstallments(LocalDate.of(2026, 3, 15))
        assertEquals(200_000, march.reserve)
        assertEquals(800_000, march.budget(weekends))
        assertEquals(
            listOf(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 1)),
            march.chargesOf(start.lastId).map { it.at.toLocalDate() },
        )
        assertEquals(march, march.chargeDueInstallments(LocalDate.of(2026, 3, 31)))
        val finished = march.chargeDueInstallments(LocalDate.of(2030, 1, 1))
        assertEquals(1_200_000, finished.reserve)
        assertTrue(finished.upcomingInstallments().isEmpty())
    }

    @Test fun `first month already started is charged on the purchase date`() {
        val book = funded.log(InstallmentPurchase(plan()))
        assertEquals(jan10, book.chargesOf(book.lastId - 1).single().at.toLocalDate())
    }

    @Test fun `converting a regular purchase to installments and back`() {
        val regular = funded.log(CardPurchase(InBudget(weekends), 1_200_000))
        val id = regular.lastId
        assertEquals(-200_000, regular.budget(weekends))
        val converted = regular.change(id, InstallmentPurchase(plan()))
        assertEquals(900_000, converted.budget(weekends))
        assertEquals(100_000, converted.reserve)
        val back = converted.change(id, CardPurchase(InBudget(weekends), 1_200_000))
        assertEquals(regular.balances.filterValues { it != 0L }, back.balances.filterValues { it != 0L })
    }

    @Test fun `editing a plan updates charged months but keeps ones changed by hand`() {
        val march = LocalDate.of(2026, 3, 1)
        var book = funded.log(InstallmentPurchase(plan()), today = march)
        val id = funded.nextId
        val february = book.chargesOf(id).single { (it.details as InstallmentCharge).number == 2 }
        book = book.change(february.id, (february.details as InstallmentCharge).copy(amount = 90_000), march)
        assertEquals(290_000, book.reserve)
        book = book.change(id, InstallmentPurchase(plan(total = 2_400_000)), march)
        assertEquals(200_000 + 90_000 + 200_000, book.reserve)
    }

    @Test fun `a deleted monthly charge stays deleted`() {
        val book = funded.log(InstallmentPurchase(plan()))
        val charge = book.chargesOf(funded.nextId).single()
        val deleted = book.delete(charge.id)
        assertEquals(0, deleted.reserve)
        assertEquals(0, deleted.chargeDueInstallments(jan10).reserve)
        assertEquals(1_100_000, deleted.upcomingInstallments().sumOf { it.amount })
        assertEquals(book, Change(book, deleted).undo(deleted))
    }

    @Test fun `charges cannot be added by hand and deleting the purchase removes them`() {
        val book = funded.log(InstallmentPurchase(plan()))
        fails(Problem.CREATED_AUTOMATICALLY) { book.log(InstallmentCharge(funded.nextId, 2, Unassigned, 1)) }
        assertEquals(funded.events, book.delete(funded.nextId).events)
    }

    @Test fun `refunds reverse the original and cannot exceed it`() {
        val bought = funded.log(Purchase(bca, InBudget(lunch), 100_000))
        val id = bought.lastId
        val partly = bought.log(Refund(id, 40_000, accountId = goPay), LocalDate.of(2026, 2, 3))
        assertEquals(440_000, partly.budget(lunch))
        assertEquals(40_000, partly.account(goPay))
        assertEquals(mapOf<Source, Long>(InBudget(lunch) to -40_000L), partly.spentIn(YearMonth.of(2026, 2)))
        fails(Problem.REFUND_TOO_LARGE) { partly.log(Refund(id, 60_001)) }
        fails(Problem.REFUND_TOO_LARGE) { partly.change(id, Purchase(bca, InBudget(lunch), 39_999)) }
        // Moving the purchase to another budget moves its refund too.
        assertEquals(500_000, partly.change(id, Purchase(bca, InBudget(weekends), 100_000)).budget(lunch))
        assertEquals(funded.events, partly.delete(id).events)
        fails(Problem.NOT_REFUNDABLE) { funded.log(Refund(funded.lastId, 1)) }

        val card = funded.log(CardPurchase(InBudget(weekends), 80_000))
        assertEquals(0, card.log(Refund(card.lastId, 80_000)).reserve)
        val sent = funded.log(SendAway(bca, breakfast, 10_000))
        assertEquals(0, sent.log(Refund(sent.lastId, 10_000)).budget(breakfast))
    }

    @Test fun `refunding an installment purchase cancels it`() {
        val id = funded.nextId
        val book = funded.log(InstallmentPurchase(plan()), today = LocalDate.of(2026, 2, 1))
            .log(InstallmentRefund(id), LocalDate.of(2026, 2, 20))
        assertEquals(0, book.reserve)
        assertEquals(1_000_000, book.budget(weekends))
        assertEquals(book, book.chargeDueInstallments(LocalDate.of(2026, 9, 1)))
        assertTrue(book.upcomingInstallments().isEmpty())
        fails(Problem.REFUND_TOO_LARGE) { book.log(InstallmentRefund(id)) }
    }

    @Test fun `editing and deleting an old transaction`() {
        val december = LocalDate.of(2025, 12, 1)
        val book = funded.log(Purchase(bca, InBudget(lunch), 100_000), december).log(Purchase(bca, InBudget(lunch), 50_000))
        val old = book.events.values.single { it.at.toLocalDate() == december }.id
        val edited = book.change(old, Purchase(goPay, InBudget(weekends), 70_000))
        assertEquals(450_000, edited.budget(lunch))
        assertEquals(930_000, edited.budget(weekends))
        assertEquals(1_950_000, edited.account(bca))
        assertEquals(-70_000, edited.account(goPay))
        assertEquals(450_000, edited.delete(old).budget(lunch))
        assertEquals(1_000_000, edited.delete(old).budget(weekends))
    }

    @Test fun `undo reverses one change and leaves later ones`() {
        val bought = funded.log(Purchase(bca, InBudget(lunch), 100_000))
        val later = bought.log(Purchase(bca, InBudget(lunch), 5_000))
        assertEquals(495_000, Change(funded, bought).undo(later).budget(lunch))
        val deleted = later.delete(bought.lastId)
        assertEquals(395_000, Change(later, deleted).undo(deleted).budget(lunch))
        fails(Problem.CHANGED_SINCE) { Change(funded, bought).undo(deleted) }
    }

    @Test fun `balance corrections go to Unassigned`() {
        val at = jan10.atStartOfDay()
        val book = funded.correctAccount(bca, 1_990_000, at)
        assertEquals(1_990_000, book.account(bca))
        assertEquals(490_000, book.unassigned)
        assertSame(book, book.correctAccount(bca, 1_990_000, at))
        val reserve = funded.correctReserve(25_000, at)
        assertEquals(25_000, reserve.reserve)
        assertEquals(475_000, reserve.unassigned)
    }

    @Test fun `opening position does not count future installments twice`() {
        val at = jan10.atStartOfDay()
        val running = plan(total = 600_000, months = 6, first = YearMonth.of(2026, 2))
        val book = base.open(at, mapOf(bca to 3_000_000L, goPay to 0L), 900_000, listOf("Laptop" to running))
        assertEquals(300_000, book.reserve)
        assertEquals(2_700_000, book.unassigned)
        assertEquals(900_000, book.chargeDueInstallments(LocalDate.of(2026, 7, 1)).reserve)
        fails(Problem.CARD_DEBT_TOO_SMALL) { base.open(at, emptyMap(), 599_999, listOf("Laptop" to running)) }
        // More debt than cash is allowed; Unassigned simply starts negative.
        assertEquals(-50, base.open(at, mapOf(bca to 50L), 100, emptyList()).unassigned)
    }

    @Test fun `archived accounts and budgets must stay at zero`() {
        val weekendBudget = funded.budgets.getValue(weekends)
        fails(Problem.ARCHIVED_IN_USE) { funded.update(weekendBudget.copy(archived = true)) }
        fails(Problem.ARCHIVED_IN_USE) { base.update(base.accounts.getValue(bca).copy(archived = true)) }
        val upcoming = base.log(InstallmentPurchase(plan(first = YearMonth.of(2027, 1))))
        fails(Problem.ARCHIVED_IN_USE) { upcoming.update(weekendBudget.copy(archived = true)) }
        val archived = base.update(weekendBudget.copy(archived = true))
        fails(Problem.ARCHIVED_IN_USE) { archived.log(CardPurchase(InBudget(weekends), 1)) }
    }

    @Test fun `accounts and budgets can be added, renamed and reordered`() {
        val book = base.addAccount("Cash").update(base.accounts.getValue(bca).copy(name = "BCA main"))
            .addBudget("Gifts", null, Behaviour.PER_PURCHASE)
        assertEquals("BCA main", book.accounts.getValue(bca).name)
        val reversed = book.budgets.keys.reversed()
        assertEquals(reversed, book.reorderBudgets(reversed).budgets.values.sortedBy { it.position }.map { it.id })
        fails(Problem.INVALID_NAME) { base.addBudget(" ", null, Behaviour.SAVINGS) }
    }

    @Test fun `invalid amounts and references are refused`() {
        fails(Problem.INVALID_AMOUNT) { funded.log(Purchase(bca, Unassigned, 0)) }
        fails(Problem.INVALID_AMOUNT) { funded.log(CardPayment(bca, -5)) }
        fails(Problem.MISSING_REFERENCE) { funded.log(Purchase(999, Unassigned, 5)) }
        fails(Problem.MISSING_REFERENCE) { funded.log(CardPurchase(InBudget(999), 5)) }
        fails(Problem.COVERS_ITSELF) { funded.log(Cover(lunch, mapOf(InBudget(lunch) to 5L))) }
        assertFailsWith<ArithmeticException> { funded.log(Income(bca, Long.MAX_VALUE, IncomeType.OTHER)) }
    }

    /** Thousands of random adds, edits, deletes and undos. The balance rule must hold after each one. */
    @Test fun `balance rule survives random operations`() {
        repeat(40) { seed ->
            val random = Random(seed)
            var book = funded
            var today = jan10
            var accepted = 0
            repeat(80) {
                today = today.plusDays(random.nextLong(12))
                val source = listOf(InBudget(lunch), InBudget(weekends), Unassigned).random(random)
                val amount = random.nextLong(1, 400_000)
                val existing = book.events.keys.randomOrNull(random)
                val details = when (random.nextInt(11)) {
                    0 -> Income(bca, amount * 3, IncomeType.OTHER)
                    1 -> Split(mapOf(lunch to amount, weekends to amount))
                    2 -> Purchase(goPay, source, amount)
                    3 -> CardPurchase(source, amount)
                    4 -> InstallmentPurchase(
                        InstallmentPlan(amount, 0, random.nextInt(1, 13), YearMonth.from(today).plusMonths(random.nextLong(3)), source),
                    )
                    5 -> CardPayment(bca, amount)
                    6 -> Cover(breakfast, mapOf(source to amount))
                    7 -> Refund(existing ?: 0, amount)
                    8 -> InstallmentRefund(existing ?: 0)
                    9 -> AccountAdjustment(goPay, -amount)
                    else -> Transfer(bca, goPay, amount)
                }
                val before = book
                try {
                    book = when (if (existing == null) 9 else random.nextInt(6)) {
                        0 -> book.delete(existing!!)
                        1 -> book.change(existing!!, details, today)
                        else -> book.log(details, today)
                    }
                    accepted++
                    if (random.nextInt(4) == 0) assertEquals(before.events, Change(before, book).undo(book).events)
                } catch (_: MoneyException) {
                    // Refused operations must leave the book as it was.
                    assertSame(before, book)
                }
                assertEquals(0, book.imbalance)
                assertEquals(
                    book.balance(InAccount(bca)) + book.balance(InAccount(goPay)),
                    book.budgets.keys.sumOf { book.budget(it) } + book.unassigned + book.reserve,
                )
            }
            assertTrue(accepted > 30, "Only $accepted operations were accepted")
        }
    }

    @Test fun `rupiah formatting`() {
        assertEquals("Rp0", formatRupiah(0))
        assertEquals("Rp999", formatRupiah(999))
        assertEquals("Rp45.000", formatRupiah(45_000))
        assertEquals("-Rp1.234.567", formatRupiah(-1_234_567))
    }
}
