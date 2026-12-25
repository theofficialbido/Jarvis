package app.jarvis.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** One notification Jarvis kept. [priority] is null until the triage worker has ranked it. */
@Entity(tableName = "inbox")
data class InboxItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notifKey: String,
    val pkg: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    /** The chat's notification key: how a cached reply action (WhatsApp etc.) is found again. Null when there was no reply action. */
    val conversationKey: String? = null,
    val priority: String? = null, // urgent | today | later | noise
    val needsAction: Boolean = false,
    val summary: String = "",
    val suggestedAction: String = "",
    val status: String = STATUS_OPEN, // open | done | dismissed
    val snoozeUntil: Long = 0,
    val alerted: Boolean = false,
) {
    companion object {
        const val STATUS_OPEN = "open"
        const val STATUS_DONE = "done"
        const val STATUS_DISMISSED = "dismissed"
    }
}

@Entity(tableName = "reminders")
data class Reminder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val at: Long,
    val done: Boolean = false,
)

/** API spend per day, so the settings screen can show what Jarvis costs. */
@Entity(tableName = "usage")
data class UsageDay(
    @PrimaryKey val day: String, // yyyy-MM-dd
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val costMicros: Long = 0, // US dollars x 1,000,000
)

@Dao
interface InboxDao {
    @Insert suspend fun insert(item: InboxItem): Long
    @Update suspend fun update(item: InboxItem)
    @Query("SELECT * FROM inbox WHERE id = :id") suspend fun byId(id: Long): InboxItem?

    @Query("SELECT * FROM inbox WHERE notifKey = :key AND text = :text AND postedAt > :since LIMIT 1")
    suspend fun findDuplicate(key: String, text: String, since: Long): InboxItem?

    /** What is already kept from one notification (one chat). */
    @Query("SELECT text FROM inbox WHERE notifKey = :key AND postedAt > :since")
    suspend fun recentTexts(key: String, since: Long): List<String>

    @Query("SELECT * FROM inbox WHERE priority IS NULL AND status = 'open' ORDER BY postedAt LIMIT :limit")
    suspend fun unscored(limit: Int): List<InboxItem>

    @Query("SELECT * FROM inbox WHERE status = 'open' ORDER BY postedAt DESC")
    fun openFlow(): Flow<List<InboxItem>>

    @Query(
        "SELECT * FROM inbox WHERE status = 'open' AND snoozeUntil < :now " +
            "AND (:priority IS NULL OR priority = :priority) AND (:needsActionOnly = 0 OR needsAction = 1) " +
            "ORDER BY postedAt DESC LIMIT :limit"
    )
    suspend fun query(now: Long, priority: String?, needsActionOnly: Boolean, limit: Int): List<InboxItem>

    @Query("UPDATE inbox SET status = :status WHERE id = :id") suspend fun setStatus(id: Long, status: String): Int
    @Query("UPDATE inbox SET snoozeUntil = :until WHERE id = :id") suspend fun snooze(id: Long, until: Long)
    @Query("DELETE FROM inbox WHERE postedAt < :before") suspend fun purge(before: Long)

    /** Stores a ranking without touching what the user did with the item in the meantime. */
    @Query(
        "UPDATE inbox SET priority = :priority, needsAction = :needsAction, summary = :summary, " +
            "suggestedAction = :suggestedAction WHERE id = :id"
    )
    suspend fun setRanking(id: Long, priority: String, needsAction: Boolean, summary: String, suggestedAction: String)

    /** Returns 1 for the one caller that may raise the alert, and 0 when it was raised, handled or snoozed meanwhile. */
    @Query("UPDATE inbox SET alerted = 1 WHERE id = :id AND alerted = 0 AND status = 'open' AND snoozeUntil <= :now")
    suspend fun claimAlert(id: Long, now: Long): Int

    /** After replying in a chat, its open notifications are handled. */
    @Query("UPDATE inbox SET status = 'done' WHERE conversationKey = :key AND status = 'open'")
    suspend fun closeConversation(key: String)
}

@Dao
interface ReminderDao {
    @Insert suspend fun insert(r: Reminder): Long

    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun byId(id: Long): Reminder?
    @Query("SELECT * FROM reminders WHERE done = 0 ORDER BY at") suspend fun upcoming(): List<Reminder>

    /** Returns 1 for the one caller that may show the reminder: an alarm can be delivered twice. */
    @Query("UPDATE reminders SET done = 1 WHERE id = :id AND done = 0") suspend fun claim(id: Long): Int
    @Query("UPDATE reminders SET at = :at, done = 0 WHERE id = :id") suspend fun snooze(id: Long, at: Long): Int
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun delete(id: Long): Int
}

@Dao
interface UsageDao {
    @Query("SELECT * FROM usage WHERE day = :day") suspend fun get(day: String): UsageDay?
    @Query("SELECT * FROM usage WHERE day = :day") fun flow(day: String): Flow<UsageDay?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(u: UsageDay)
    @Query("SELECT COALESCE(SUM(costMicros), 0) FROM usage WHERE day LIKE :monthPrefix || '%'")
    fun monthCostFlow(monthPrefix: String): Flow<Long>
}

@Database(entities = [InboxItem::class, Reminder::class, UsageDay::class], version = 1, exportSchema = false)
abstract class JarvisDb : RoomDatabase() {
    abstract fun inbox(): InboxDao
    abstract fun reminders(): ReminderDao
    abstract fun usage(): UsageDao

    companion object {
        @Volatile private var instance: JarvisDb? = null
        fun get(ctx: Context): JarvisDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, JarvisDb::class.java, "jarvis.db").build()
                .also { instance = it }
        }
    }
}
