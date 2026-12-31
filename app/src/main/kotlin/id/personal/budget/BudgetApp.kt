package id.personal.budget

import android.app.Application
import android.content.Context
import androidx.room3.Room
import id.personal.budget.data.AppDatabase
import id.personal.budget.data.MoneyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Android creates one of these per process, before any screen or service. It holds shared objects. */
class BudgetApp : Application() {
    /** Work that must finish even if the user leaves the screen that started it. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database by lazy { Room.databaseBuilder<AppDatabase>(this, "budget.db").build() }

    val money by lazy { MoneyRepository(database) }

    fun deleteExpiredNotifications() {
        scope.launch {
            database.recorder().deleteOlderThan(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30))
        }
    }
}

val Context.budgetApp get() = applicationContext as BudgetApp
