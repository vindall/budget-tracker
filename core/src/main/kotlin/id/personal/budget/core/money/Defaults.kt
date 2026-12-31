package id.personal.budget.core.money

/** The accounts and budgets the app starts with. The credit card is debt, so it is not an account. */
fun defaultBook(): Book {
    var book = Book().addAccount("BCA").addAccount("GoPay").addAccount("blu")
    val (bca, goPay, blu) = book.accounts.values.map { it.id }
    book = book.addBudget("Lunch & snacks", goPay, Behaviour.PER_PURCHASE)
        .addBudget("Weekends", bca, Behaviour.PER_PURCHASE)
        .addBudget("Badminton & sports", blu, Behaviour.PER_PURCHASE)
        .addBudget("Emergency cash", bca, Behaviour.SAVINGS)
        .addBudget("Breakfast", bca, Behaviour.SENT_AWAY)
        .addBudget("Transportation", bca, Behaviour.SENT_AWAY)
    return book
}
