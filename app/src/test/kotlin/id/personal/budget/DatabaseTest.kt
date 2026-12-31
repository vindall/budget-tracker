package id.personal.budget

import android.database.sqlite.SQLiteDatabase
import id.personal.budget.core.money.*
import id.personal.budget.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class DatabaseTest {
    private val app get() = RuntimeEnvironment.getApplication() as BudgetApp
    private val today = LocalDate.of(2026, 1, 10)
    private fun entry(details: Details, day: LocalDate = today, inbox: Long? = null) =
        Entry(day.atTime(9, 5, 7), details, "Kopi 'x', \"y\"", "note\n2", inbox)

    /** Builds a database exactly as an older version of the app left it, from its saved schema. */
    private fun createOldDatabase(version: Int, vararg inserts: String) {
        val file = app.getDatabasePath("budget.db")
        file.parentFile!!.mkdirs()
        val schema = JSONObject(File("schemas/id.personal.budget.data.AppDatabase/$version.json").readText())
            .getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val name = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", name))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            inserts.forEach(db::execSQL)
            db.version = version
        }
    }

    private val sample = "INSERT INTO captured_notification(packageName,appLabel,notificationKey,androidId,postedAt," +
        "shownTime,flags,fieldsJson) VALUES('gopay','GoPay','k',1,1,0,0,'{\"text\":\"a\"}')"

    private fun assertUpgradeKeepsData(version: Int, vararg extra: String) = runBlocking {
        createOldDatabase(version, "INSERT INTO monitored_app VALUES('gopay','GoPay')", sample, *extra)
        assertEquals("GoPay", app.database.recorder().monitoredApp("gopay")!!.label)
        assertEquals(1, app.database.recorder().captured().first().size)
        val saved = app.money.update { if (it.accounts.isEmpty()) defaultBook() else it }.after
        assertEquals(saved, app.database.money().load())
        app.database.close()
    }

    @Test fun `upgrade from version 1 keeps data`() = assertUpgradeKeepsData(1)

    @Test fun `upgrade from version 2 keeps data`() = assertUpgradeKeepsData(
        2, "INSERT INTO account VALUES(1,'BCA',0,0)", "INSERT INTO setting VALUES('next_id','2')",
    )

    private suspend fun randomBook(): Book {
        val dao = app.database.money()
        var book = app.money.update { defaultBook() }.after
        val (a, b) = book.accounts.keys.toList()
        val budgets = book.budgets.keys.toList()
        val random = Random(5)
        var day = today
        val seen = HashSet<Any>()
        repeat(400) { round ->
            day = day.plusDays(random.nextLong(8))
            val amount = random.nextLong(1, 300_000)
            val source = listOf(InBudget(budgets[0]), InBudget(budgets[1]), Unassigned).random(random)
            val existing = book.events.keys.randomOrNull(random)
            val spending = book.events.values.filter { it.details is Purchase || it.details is CardPurchase || it.details is SendAway }
            val details = when (random.nextInt(16)) {
                0 -> OpeningBalance(a, amount)
                1 -> OpeningCardDebt(amount)
                2, 3 -> Income(a, amount * 5, IncomeType.BONUS)
                4, 15 -> Split(mapOf(budgets[0] to amount, budgets[4] to amount), IncomeType.PAYCHECK, a)
                5 -> Purchase(a, source, amount)
                6 -> SendAway(a, budgets[4], amount)
                7 -> Transfer(a, b, amount)
                8 -> CardPurchase(source, amount)
                9 -> InstallmentPurchase(InstallmentPlan(amount, 1000, 1 + random.nextInt(5), YearMonth.from(day), source))
                10 -> CardPayment(a, amount)
                11 -> Cover(budgets[2], mapOf(source to amount, InBudget(budgets[4]) to 1L))
                12 -> if (random.nextInt(3) > 0) Refund(spending.randomOrNull(random)?.id ?: 0, 1 + amount / 99, b)
                else InstallmentRefund(book.events.values.filter { it.details is InstallmentPurchase }.randomOrNull(random)?.id ?: 0)
                13 -> AccountAdjustment(b, -amount)
                else -> ReserveAdjustment(amount)
            }
            val task = book.openTasks().randomOrNull(random)
            try {
                book = app.money.update {
                    when {
                        task != null && round % 11 == 0 -> it.completeTask(task.id, task.amount, a, day.atStartOfDay())
                        task != null && round % 13 == 0 -> it.skipTask(task.id)
                        existing != null && round % 7 == 0 -> it.delete(existing)
                        existing != null && round % 5 == 0 -> it.edit(existing, entry(details, day), day)
                        else -> it.add(entry(details, day), day)
                    }
                }.after
            } catch (_: MoneyException) {
                // Refused; the database must still match the last accepted book.
            }
            book.events.values.mapTo(seen) { it.details::class }
            if (book.tasks.values.any { it.skipped }) seen += "skipped"
            if (book.tasks.values.any { it.eventId in book.events }) seen += "done"
            if (round % 10 == 0) assertEquals(book, dao.load())
        }
        assertEquals(book, dao.load())
        assertEquals(16, seen.count { it !is String })
        assertTrue("skipped" in seen && "done" in seen)
        return book
    }

    @Test fun `database and backup preserve every kind of entry`() = runBlocking {
        val book = randomBook()
        val recorder = app.database.recorder()
        recorder.monitor(MonitoredApp("gopay", "GoPay"))
        recorder.put(Setting(SettingNames.ALWAYS_MASK, "someone"))
        val file = app.money.export()
        assertFalse(file.contains("fieldsJson"))

        // Damage everything, then restore.
        app.money.update { it.add(entry(Income(it.accounts.keys.first(), 1, IncomeType.OTHER)), today).addAccount("Extra") }
        recorder.monitor(MonitoredApp("other", "Other"))
        recorder.put(Setting(SettingNames.ALWAYS_MASK, "changed"))
        val (backup, imported) = app.money.read(file)
        app.money.import(backup, imported)

        assertEquals(book, app.database.money().load())
        assertEquals(book, app.money.book.value)
        assertEquals(listOf("gopay"), recorder.monitoredAppList().map { it.packageName })
        assertEquals("someone", recorder.setting(SettingNames.ALWAYS_MASK).first())
        assertEquals(file, app.money.export())
        val postings = app.database.money().postings()
        assertEquals(
            postings.filter { it.bucket == "ACCOUNT" }.sumOf { it.change },
            postings.filter { it.bucket != "ACCOUNT" }.sumOf { it.change },
        )
    }

    @Test fun `damaged backups are refused`() {
        runBlocking {
            val a = app.money.update { defaultBook() }.after.accounts.keys.first()
            app.money.update { it.add(entry(Income(a, 777_777, IncomeType.OTHER)), today) }
            val file = app.money.export()
            listOf(
                "", "not json", "{}", file.replace("\"format\": 1", "\"format\": 99"), file.dropLast(20),
                file.replaceFirst("\"accountId\": $a", "\"accountId\": 999"), file.replace("INCOME", "UNKNOWN"),
                file.replace("\"amount\": 777777", "\"amount\": -5"),
            ).forEach { assertThrows(it.take(40), InvalidBackupException::class.java) { app.money.read(it) } }
        }
    }

    @Test fun `simultaneous double taps log once`() = runBlocking {
        val account = app.money.update { defaultBook() }.after.accounts.keys.first()
        suspend fun tap(times: Int, inbox: Long?) = (1..times).map {
            async(Dispatchers.IO) {
                // Straight to the database, to test it without the repository's own lock.
                app.database.money().update { it.add(entry(Purchase(account, Unassigned, 45_000), inbox = inbox), today) }
            }
        }.awaitAll()
        tap(20, inbox = 9)
        assertEquals(1, app.database.money().load().events.size)
        tap(20, inbox = null)
        assertEquals(21, app.database.money().load().events.size)
    }
}
