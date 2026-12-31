package id.personal.budget.data

import android.content.Context
import androidx.room3.Room
import id.personal.budget.core.money.*

/** Runs the specification's example on this phone, in a temporary database that never touches real data. */
suspend fun runEngineCheck(context: Context): List<String> {
    val database = Room.inMemoryDatabaseBuilder<AppDatabase>(context).build()
    try {
        val dao = database.money()
        val scenario = RequiredScenario(dao.update { defaultBook() }.after)
        return scenario.steps.map { step ->
            val saved = dao.update(step.run).after
            val loaded = dao.load()
            val ok = loaded == saved && loaded.imbalance == 0L &&
                step.expected.all { (bucket, amount) -> loaded.balance(bucket) == amount }
            val result = step.expected.keys.joinToString { "${loaded.nameOf(it)} ${formatRupiah(loaded.balance(it))}" }
            "${if (ok) "✓" else "✗ FAILED"} ${step.name}: $result"
        }
    } finally {
        database.close()
    }
}

private fun Book.nameOf(bucket: Bucket) = when (bucket) {
    is InAccount -> accounts.getValue(bucket.accountId).name
    is InBudget -> budgets.getValue(bucket.budgetId).name
    Unassigned -> "Unassigned"
    CardReserve -> "Card reserve"
}
