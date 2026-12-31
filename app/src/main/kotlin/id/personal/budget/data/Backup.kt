package id.personal.budget.data

import id.personal.budget.core.money.Book
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The JSON backup file. Captured notifications are left out on purpose. */
@Serializable
data class Backup(
    val format: Int,
    val accounts: List<AccountRow>,
    val budgets: List<BudgetRow>,
    val events: List<EventRow>,
    val postings: List<PostingRow>,
    val plans: List<PlanRow>,
    val tasks: List<TaskRow>,
    val nextId: Long,
    val monitoredApps: List<MonitoredApp>,
    val settings: List<Setting>,
) {
    /** Rebuilds and fully checks the book, so a damaged file is refused before anything is replaced. */
    fun toBook(): Book {
        val book = readBook(accounts, budgets, events, postings, plans, tasks, nextId)
        val highestId = (book.accounts.keys + book.budgets.keys + book.events.keys + book.tasks.keys).maxOrNull() ?: 0
        return book.copy(nextId = maxOf(nextId, highestId + 1)).checked()
    }

    companion object {
        const val FORMAT = 1
        private val json = Json { prettyPrint = true }

        fun encode(backup: Backup): String = json.encodeToString(serializer(), backup)

        fun decode(text: String): Backup = json.decodeFromString(serializer(), text)
            .also { require(it.format == FORMAT) { "Unknown backup format" } }
    }
}
