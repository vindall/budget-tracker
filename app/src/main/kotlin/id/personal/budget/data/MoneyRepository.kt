package id.personal.budget.data

import id.personal.budget.core.money.Book
import id.personal.budget.core.money.Change
import id.personal.budget.core.money.MoneyException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

class InvalidBackupException(cause: Exception) : Exception(cause)

/** Shares the current [Book] with every screen, and saves each change before showing it. */
class MoneyRepository(private val database: AppDatabase) {
    private val money = database.money()
    private val recorder = database.recorder()
    private val mutex = Mutex()
    private val current = MutableStateFlow<Book?>(null)

    /** Null only until the database has been read for the first time. */
    val book = current.asStateFlow()

    suspend fun update(operation: (Book) -> Book): Change = mutex.withLock {
        money.update(operation).also { current.value = it.after }
    }

    /** Called whenever the app comes to the front, so charges are never missed. */
    suspend fun refresh(today: LocalDate = LocalDate.now()): Change = update { it.chargeDueInstallments(today) }

    suspend fun export(): String {
        val book = money.load()
        return Backup.encode(
            Backup(
                Backup.FORMAT,
                book.accounts.values.map { it.toRow() },
                book.budgets.values.map { it.toRow() },
                book.events.values.map { it.toRow() },
                book.events.values.flatMap { event -> book.postingsOf(event).map { it.toRow(event.id) } },
                book.events.values.mapNotNull { it.toPlanRow() },
                book.tasks.values.map { it.toRow() },
                book.nextId,
                recorder.monitoredAppList(),
                recorder.settings().filter { it.name != SettingNames.NEXT_ID },
            ),
        )
    }

    /** Checks a backup without changing anything. */
    fun read(text: String): Pair<Backup, Book> = try {
        val backup = Backup.decode(text)
        backup to backup.toBook()
    } catch (e: MoneyException) {
        throw InvalidBackupException(e)
    } catch (e: RuntimeException) { // Not JSON, missing fields, bad dates or impossible values.
        throw InvalidBackupException(e)
    }

    suspend fun import(backup: Backup, book: Book) = mutex.withLock {
        money.restore(book, backup.monitoredApps, backup.settings)
        current.value = money.load()
    }
}
