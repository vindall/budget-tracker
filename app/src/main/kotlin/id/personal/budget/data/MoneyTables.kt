package id.personal.budget.data

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import id.personal.budget.core.money.Book
import id.personal.budget.core.money.Change

@Entity(tableName = "account")
data class AccountRow(@PrimaryKey val id: Long, val name: String, val position: Int, val archived: Boolean)

@Entity(tableName = "budget")
data class BudgetRow(
    @PrimaryKey val id: Long,
    val name: String,
    val keptIn: Long?,
    val behaviour: String,
    val position: Int,
    val archived: Boolean,
)

/** One event. Which columns are used depends on [type]; see MoneyMapping.kt. */
@Entity(
    tableName = "event",
    // A second line of defence behind the checks in Book: one event per Inbox item and per installment month.
    indices = [
        Index("inboxItemId", unique = true),
        Index("relatedEventId", "installmentNumber", unique = true),
        Index("at"),
    ],
)
data class EventRow(
    @PrimaryKey val id: Long,
    val type: String,
    /** Local date and time in ISO format, so sorting as text sorts by time. */
    val at: String,
    val amount: Long?,
    val accountId: Long?,
    val toAccountId: Long?,
    /** The budget, or null for Unassigned. */
    val budgetId: Long?,
    val incomeType: String?,
    /** The event being refunded, or the purchase an installment charge belongs to. */
    val relatedEventId: Long?,
    val installmentNumber: Int?,
    val merchant: String,
    val note: String,
    val inboxItemId: Long?,
)

/** One balance change made by an event. */
@Entity(
    tableName = "posting",
    primaryKeys = ["eventId", "bucket", "refId"],
    foreignKeys = [ForeignKey(EventRow::class, ["id"], ["eventId"], onDelete = ForeignKey.CASCADE)],
)
data class PostingRow(
    val eventId: Long,
    /** ACCOUNT, BUDGET, UNASSIGNED or RESERVE. */
    val bucket: String,
    /** Account or budget id; 0 for the other two. */
    val refId: Long,
    val change: Long,
)

@Entity(
    tableName = "installment_plan",
    foreignKeys = [ForeignKey(EventRow::class, ["id"], ["eventId"], onDelete = ForeignKey.CASCADE)],
)
data class PlanRow(
    @PrimaryKey val eventId: Long,
    val total: Long,
    val fee: Long,
    val months: Int,
    val monthly: Long,
    val firstMonth: String,
    /** Comma-separated installment numbers. */
    val skipped: String,
)

@Dao
interface MoneyDao {
    @Query("SELECT * FROM account") suspend fun accounts(): List<AccountRow>
    @Query("SELECT * FROM budget") suspend fun budgets(): List<BudgetRow>
    @Query("SELECT * FROM event") suspend fun events(): List<EventRow>
    @Query("SELECT * FROM posting") suspend fun postings(): List<PostingRow>
    @Query("SELECT * FROM installment_plan") suspend fun plans(): List<PlanRow>
    @Query("SELECT CAST(value AS INTEGER) FROM setting WHERE name = 'next_id'") suspend fun nextId(): Long?

    @Upsert suspend fun saveAccounts(rows: List<AccountRow>)
    @Upsert suspend fun saveBudgets(rows: List<BudgetRow>)
    @Upsert suspend fun saveEvents(rows: List<EventRow>)
    @Upsert suspend fun savePlans(rows: List<PlanRow>)
    @Upsert suspend fun saveSetting(row: Setting)
    @Insert suspend fun insertPostings(rows: List<PostingRow>)
    @Query("DELETE FROM event WHERE id = :id") suspend fun deleteEvent(id: Long)
    @Query("DELETE FROM posting WHERE eventId = :eventId") suspend fun deletePostings(eventId: Long)
    @Query("DELETE FROM installment_plan WHERE eventId = :eventId") suspend fun deletePlan(eventId: Long)

    @Transaction
    suspend fun load(): Book = readBook(accounts(), budgets(), events(), postings(), plans(), nextId() ?: 1)

    /**
     * The only way to change money data. The book is read, changed, checked and saved in one
     * transaction, so two taps at once cannot overlap and a failure saves nothing.
     */
    @Transaction
    suspend fun update(operation: (Book) -> Book): Change {
        val before = load()
        val after = operation(before).checked()

        (before.events.keys - after.events.keys).forEach { deleteEvent(it) }
        // Editing an event can also change the postings of refunds that point to it.
        val changed = after.events.values.filter { event ->
            val old = before.events[event.id]
            old == null || old != event || before.postingsOf(old) != after.postingsOf(event)
        }
        changed.forEach {
            deletePostings(it.id)
            deletePlan(it.id)
        }
        saveEvents(changed.map { it.toRow() })
        savePlans(changed.mapNotNull { it.toPlanRow() })
        insertPostings(changed.flatMap { event -> after.postingsOf(event).map { it.toRow(event.id) } })
        if (before.accounts != after.accounts) saveAccounts(after.accounts.values.map { it.toRow() })
        if (before.budgets != after.budgets) saveBudgets(after.budgets.values.map { it.toRow() })
        if (before.nextId != after.nextId) saveSetting(Setting("next_id", after.nextId.toString()))
        return Change(before, after)
    }
}
