package id.personal.budget.core.money

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChecklistAndHistoryTest {
    private val jan10 = LocalDate.of(2026, 1, 10)
    private val base = defaultBook()
    private fun account(name: String) = base.accounts.values.single { it.name == name }.id
    private fun budget(name: String) = base.budgets.values.single { it.name == name }.id
    private val bca = account("BCA")
    private val goPay = account("GoPay")
    private val lunch = budget("Lunch & snacks")
    private val weekends = budget("Weekends")
    private val breakfast = budget("Breakfast")

    private fun Book.log(details: Details, date: LocalDate = jan10, merchant: String = "") =
        add(Entry(date.atTime(12, 0), details, merchant), date)
    private fun Book.budget(id: Long) = balance(InBudget(id))
    private fun split(vararg amounts: Pair<Long, Long>) = Split(amounts.toMap(), IncomeType.PAYCHECK, bca)

    private val income = base.log(Income(bca, 5_000_000, IncomeType.PAYCHECK))
    private val planned = income.log(split(lunch to 800_000, weekends to 600_000, breakfast to 400_000))
    private val splitId = income.nextId
    private fun Book.task(budgetId: Long) = openTasks().single { it.budgetId == budgetId }

    @Test fun `split plans only the transfers that are needed`() {
        // Weekends money is already in BCA, so it needs no transfer.
        assertEquals(listOf(lunch to goPay, breakfast to null), planned.openTasks().map { it.budgetId to it.to })
        assertEquals(400_000, planned.waitingToTransfer(breakfast))
        assertEquals(0, planned.waitingToTransfer(lunch))
        assertTrue(income.log(Split(mapOf(lunch to 1L))).openTasks().isEmpty())
    }

    @Test fun `ticking records the transfer once and deleting it reopens the line`() {
        val at = jan10.atTime(13, 0)
        val task = planned.task(breakfast)
        val done = planned.completeTask(task.id, 400_000, bca, at)
        assertEquals(0, done.budget(breakfast))
        assertEquals(0, done.waitingToTransfer(breakfast))
        assertSame(done, done.completeTask(task.id, 400_000, bca, at))
        assertEquals(400_000, done.delete(done.tasks.getValue(task.id).eventId!!).waitingToTransfer(breakfast))
        assertEquals(planned.openTasks(), Change(planned, done).undo(done).openTasks())

        val moved = planned.completeTask(planned.task(lunch).id, 780_000, bca, at)
        assertEquals(780_000, moved.balance(InAccount(goPay)))
        assertEquals(800_000, moved.budget(lunch))
    }

    @Test fun `skipping moves no money and can be undone`() {
        val skipped = planned.skipTask(planned.task(lunch).id)
        assertEquals(listOf(breakfast), skipped.openTasks().map { it.budgetId })
        assertEquals(planned.balances, skipped.balances)
        assertEquals(planned, Change(planned, skipped).undo(skipped))
    }

    @Test fun `editing a split plans only the difference`() {
        val at = jan10.atTime(13, 0)
        val done = planned.completeTask(planned.task(breakfast).id, 400_000, bca, at)
        val entry = done.events.getValue(splitId).entry
        val edited = done.edit(splitId, entry.copy(details = split(lunch to 900_000, breakfast to 450_000)), jan10)
        assertEquals(listOf(900_000L, 50_000L), edited.openTasks().map { it.amount })
        assertTrue(planned.delete(splitId).openTasks().isEmpty())
    }

    @Test fun `split starts from the last one of the same kind`() {
        val later = planned.log(Split(mapOf(weekends to 5L), IncomeType.BONUS), LocalDate.of(2026, 1, 11))
        assertEquals(mapOf(lunch to 800_000L, weekends to 600_000L, breakfast to 400_000L), later.lastSplit(IncomeType.PAYCHECK))
        assertEquals(mapOf(weekends to 5L), later.lastSplit(IncomeType.BONUS))
        assertTrue(later.lastSplit(IncomeType.ALLOWANCE).isEmpty())
    }

    @Test fun `usual budget is preselected only when unambiguous`() {
        assertEquals("Lunch & snacks", base.usualBudget(goPay)?.name)
        assertNull(base.usualBudget(bca))
    }

    @Test fun `overspending is asked about again once at month end`() {
        val book = planned.log(Purchase(bca, InBudget(lunch), 900_000))
        fun ask(date: LocalDate, asked: YearMonth? = null) = book.monthEndOverspends(date, asked).map { it.id }
        val january = YearMonth.of(2026, 1)
        assertTrue(ask(LocalDate.of(2026, 1, 30)).isEmpty())
        assertEquals(listOf(lunch), ask(LocalDate.of(2026, 1, 31)))
        assertEquals(listOf(lunch), ask(LocalDate.of(2026, 2, 5)))
        assertTrue(ask(LocalDate.of(2026, 2, 5), january).isEmpty())
        assertEquals(listOf(lunch), ask(LocalDate.of(2026, 2, 28), january))
        val covered = book.log(Cover(lunch, mapOf(InBudget(weekends) to 100_000L)), LocalDate.of(2026, 2, 2))
        assertTrue(covered.monthEndOverspends(LocalDate.of(2026, 2, 5), null).isEmpty())
    }

    @Test fun `statement month depends on the statement day`() {
        assertEquals(YearMonth.of(2026, 1), CardDates().statementMonth(LocalDate.of(2026, 1, 18)))
        assertEquals(YearMonth.of(2027, 1), CardDates().statementMonth(LocalDate.of(2026, 12, 19)))
    }

    @Test fun `history can be searched and filtered`() {
        val book = planned.log(Purchase(goPay, InBudget(lunch), 45_000), merchant = "Kopi Kenangan")
            .log(Purchase(bca, Unassigned, 2_500), LocalDate.of(2026, 2, 1), "Bank fee")
        fun find(filter: HistoryFilter) = book.history(filter).map { it.entry.merchant.ifEmpty { typeName(it.details) } }
        assertEquals(listOf("Bank fee", "Kopi Kenangan", "Split", "Paycheck"), find(HistoryFilter()))
        assertEquals(listOf("Kopi Kenangan"), find(HistoryFilter(text = "kopi lunch")))
        assertEquals(listOf("Kopi Kenangan"), find(HistoryFilter(text = "45.000")))
        assertEquals(listOf("Kopi Kenangan", "Split"), find(HistoryFilter(source = InBudget(lunch))))
        assertEquals(listOf("Bank fee"), find(HistoryFilter(accountId = bca, month = YearMonth.of(2026, 2))))
    }

    @Test fun `csv is escaped and sums to the balances`() {
        val book = income.log(Purchase(bca, Unassigned, 1_000), merchant = "=HYPERLINK(\"x\"), a")
        val lines = book.toCsv().trimEnd().lines()
        assertEquals(5, lines.size)
        assertTrue(lines[3].contains(",\"'=HYPERLINK(\"\"x\"\"), a\","), lines[3])
        assertEquals(4_999_000, lines.filter { ",BCA," in it }.sumOf { it.substringAfterLast(',').toLong() })
    }

    @Test fun `checklist cannot transfer to the same account`() {
        assertEquals(
            Problem.SAME_ACCOUNT,
            assertFailsWith<MoneyException> {
                planned.completeTask(planned.task(lunch).id, 1, goPay, jan10.atStartOfDay())
            }.problem,
        )
    }
}
