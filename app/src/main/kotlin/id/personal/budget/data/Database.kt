package id.personal.budget.data

import androidx.room3.AutoMigration
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** An app whose notifications the user chose to record. */
@Serializable
@Entity(tableName = "monitored_app")
data class MonitoredApp(@PrimaryKey val packageName: String, val label: String)

/** Small on-device settings, such as the words to always mask. */
@Serializable
@Entity(tableName = "setting")
data class Setting(@PrimaryKey val name: String, val value: String)

/**
 * One notification exactly as Android delivered it. Updates to a notification are stored as separate
 * rows sharing a [notificationKey], because Phase 4 needs to see how each app updates and repeats.
 */
@Entity(
    tableName = "captured_notification",
    // Android redelivers visible notifications on reconnect; this makes those inserts do nothing.
    indices = [Index(value = ["notificationKey", "postedAt", "fieldsJson"], unique = true), Index("postedAt")],
)
data class CapturedNotification(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val appLabel: String,
    val notificationKey: String,
    val androidId: Int,
    val tag: String?,
    val postedAt: Long,
    /** The time the sending app put on the notification; 0 if none. */
    val shownTime: Long,
    val channelId: String?,
    val category: String?,
    val flags: Int,
    /** Raw text by field name, as a JSON object. */
    val fieldsJson: String,
    /** The masked version the user approved for export, or null if not reviewed yet. */
    @ColumnInfo(defaultValue = "NULL") val reviewedJson: String? = null,
)

@Dao
interface RecorderDao {
    @Query("SELECT * FROM monitored_app ORDER BY label")
    fun monitoredApps(): Flow<List<MonitoredApp>>

    @Query("SELECT * FROM monitored_app ORDER BY label")
    suspend fun monitoredAppList(): List<MonitoredApp>

    @Query("SELECT * FROM monitored_app WHERE packageName = :packageName")
    suspend fun monitoredApp(packageName: String): MonitoredApp?

    @Upsert suspend fun monitor(app: MonitoredApp)

    @Query("DELETE FROM monitored_app WHERE packageName = :packageName")
    suspend fun stopMonitoring(packageName: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(notification: CapturedNotification): Long

    @Query("SELECT * FROM captured_notification ORDER BY postedAt DESC, id DESC")
    fun captured(): Flow<List<CapturedNotification>>

    @Query("SELECT * FROM captured_notification WHERE reviewedJson IS NOT NULL ORDER BY postedAt, id")
    suspend fun reviewed(): List<CapturedNotification>

    @Query("UPDATE captured_notification SET reviewedJson = :reviewedJson WHERE id = :id")
    suspend fun setReviewed(id: Long, reviewedJson: String?)

    @Query("DELETE FROM captured_notification WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM captured_notification")
    suspend fun deleteAll()

    @Query("DELETE FROM captured_notification WHERE postedAt < :time")
    suspend fun deleteOlderThan(time: Long)

    @Query("SELECT value FROM setting WHERE name = :name")
    fun setting(name: String): Flow<String?>

    @Query("SELECT * FROM setting") suspend fun settings(): List<Setting>

    @Upsert suspend fun put(setting: Setting)

    @Query(
        """INSERT INTO setting (name, value) VALUES (:name, '1')
           ON CONFLICT(name) DO UPDATE SET value = CAST(value AS INTEGER) + 1""",
    )
    suspend fun increment(name: String)
}

@Database(
    entities = [
        MonitoredApp::class, Setting::class, CapturedNotification::class,
        AccountRow::class, BudgetRow::class, EventRow::class, PostingRow::class, PlanRow::class,
        TaskRow::class,
    ],
    version = 3,
    // Room writes these migrations by comparing the saved schema files. Adding tables needs no custom code.
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recorder(): RecorderDao
    abstract fun money(): MoneyDao
}

object SettingNames {
    const val ALWAYS_MASK = "always_mask"
    const val NEXT_ID = "next_id"
    const val MONTH_END_ASKED = "month_end_asked"
    const val DISCARDED_OTPS = "discarded_otps"
}
