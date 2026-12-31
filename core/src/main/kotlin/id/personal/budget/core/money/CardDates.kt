package id.personal.budget.core.money

import java.time.LocalDate
import java.time.YearMonth

/** Days of the month on which the card statement is generated and its payment is due. */
data class CardDates(val statementDay: Int = 18, val dueDay: Int = 3) {
    /** The month whose statement will include something bought on [date]. */
    fun statementMonth(date: LocalDate): YearMonth {
        val month = YearMonth.from(date)
        return if (date.dayOfMonth <= statementDay) month else month.plusMonths(1)
    }
}
