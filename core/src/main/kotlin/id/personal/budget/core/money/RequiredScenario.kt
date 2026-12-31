package id.personal.budget.core.money

import java.time.LocalDate
import java.time.YearMonth

/**
 * The end-to-end example from the original specification. Used by the unit tests and by the "Money
 * engine check" on the phone, so both verify exactly the same thing.
 */
class RequiredScenario(book: Book) {
    class Step(val name: String, val expected: Map<Bucket, Long>, val run: (Book) -> Book)

    val today: LocalDate = LocalDate.of(2026, 1, 10)

    private fun account(book: Book, name: String) = book.accounts.values.single { it.name == name }.id
    private fun budget(book: Book, name: String) = book.budgets.values.single { it.name == name }.id
    private val bca = account(book, "BCA")
    private val goPay = account(book, "GoPay")
    private val blu = account(book, "blu")
    private val lunch = budget(book, "Lunch & snacks")
    private val weekends = budget(book, "Weekends")
    private val sports = budget(book, "Badminton & sports")
    private val emergency = budget(book, "Emergency cash")
    private val breakfast = budget(book, "Breakfast")
    private val transport = budget(book, "Transportation")

    private fun step(name: String, vararg expected: Pair<Bucket, Long>, details: () -> List<Details>) =
        Step(name, expected.toMap()) { start ->
            details().fold(start) { book, d -> book.add(Entry(today.atTime(12, 0), d), today) }
        }

    val steps = listOf(
        step("Income into BCA", Unassigned to 5_000_000L) {
            listOf(Income(bca, 5_000_000, IncomeType.PAYCHECK))
        },
        step("Split income", Unassigned to 1_500_000L) {
            listOf(
                Split(
                    mapOf(
                        lunch to 800_000, weekends to 600_000, sports to 200_000,
                        emergency to 1_000_000, breakfast to 400_000, transport to 500_000,
                    ),
                ),
            )
        },
        step(
            "Transfers",
            InAccount(bca) to 3_100_000L, InAccount(goPay) to 800_000L, InAccount(blu) to 200_000L,
            InBudget(breakfast) to 0L, InBudget(transport) to 0L,
        ) {
            listOf(
                Transfer(bca, goPay, 800_000), Transfer(bca, blu, 200_000),
                SendAway(bca, breakfast, 400_000), SendAway(bca, transport, 500_000),
            )
        },
        step("Regular card purchase", InBudget(weekends) to 450_000L, CardReserve to 150_000L) {
            listOf(CardPurchase(InBudget(weekends), 150_000))
        },
        step("Card installment, first month", InBudget(weekends) to 350_000L, CardReserve to 250_000L) {
            listOf(
                InstallmentPurchase(
                    InstallmentPlan(1_200_000, months = 12, firstMonth = YearMonth.from(today), source = InBudget(weekends)),
                ),
            )
        },
        step("Lunch from GoPay", InBudget(lunch) to 20_000L, InAccount(goPay) to 20_000L) {
            listOf(Purchase(goPay, InBudget(lunch), 780_000))
        },
        step("Lunch from BCA overspends", InBudget(lunch) to -30_000L, InAccount(bca) to 3_050_000L) {
            listOf(Purchase(bca, InBudget(lunch), 50_000))
        },
        step("Cover from Weekends", InBudget(lunch) to 0L, InBudget(weekends) to 320_000L) {
            listOf(Cover(lunch, mapOf(InBudget(weekends) to 30_000L)))
        },
        step("Pay card bill", InAccount(bca) to 2_800_000L, CardReserve to 0L) {
            listOf(CardPayment(bca, 250_000))
        },
    )
}
