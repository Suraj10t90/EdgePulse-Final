package io.edgepulse.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    /** Null while the session is still being recorded. */
    @ColumnInfo(name = "ended_at") val endedAt: Long? = null,
    @ColumnInfo(name = "sample_count") val sampleCount: Int = 0,
    @ColumnInfo(name = "interval_ms") val intervalMs: Long,
    @ColumnInfo(name = "probe_target") val probeTarget: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    /** When the session was moved to the recycle bin; null while it is live. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
) {
    val durationMs: Long get() = ((endedAt ?: System.currentTimeMillis()) - startedAt).coerceAtLeast(0)
    val isActive: Boolean get() = endedAt == null
}

/**
 * One row per reading. The reading itself is stored as JSON so that adding a measurement never
 * needs a schema migration; only the columns used for querying are relational.
 */
@Entity(
    tableName = "samples",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["session_id", "id"])],
)
data class SampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    val timestamp: Long,
    val payload: String,
)

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE deleted_at IS NULL ORDER BY started_at DESC")
    fun observeSessions(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC")
    fun observeBin(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun session(id: Long): SessionEntity?

    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Insert
    suspend fun insert(sample: SampleEntity): Long

    @Query("UPDATE sessions SET sample_count = sample_count + 1 WHERE id = :id")
    suspend fun incrementCount(id: Long)

    @Query("UPDATE sessions SET ended_at = :endedAt WHERE id = :id")
    suspend fun finish(id: Long, endedAt: Long)

    @Query("UPDATE sessions SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    /** Moves sessions into the recycle bin, or back out when [deletedAt] is null. */
    @Query("UPDATE sessions SET deleted_at = :deletedAt WHERE id IN (:ids)")
    suspend fun setDeleted(ids: List<Long>, deletedAt: Long?)

    @Query("SELECT id FROM sessions WHERE ended_at IS NOT NULL AND deleted_at IS NULL")
    suspend fun finishedIds(): List<Long>

    /** Permanent removal; the session's readings go with it. */
    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun purge(id: Long)

    @Query("DELETE FROM sessions WHERE deleted_at IS NOT NULL")
    suspend fun purgeBin()

    @Query("DELETE FROM sessions WHERE deleted_at IS NOT NULL AND deleted_at < :cutoff")
    suspend fun purgeDeletedBefore(cutoff: Long)

    @Query("SELECT * FROM sessions WHERE ended_at IS NULL")
    suspend fun unfinished(): List<SessionEntity>

    @Query("SELECT MAX(timestamp) FROM samples WHERE session_id = :sessionId")
    suspend fun lastSampleTime(sessionId: Long): Long?

    /** Keyset pagination: a session can hold far more rows than fit in one cursor window. */
    @Query("SELECT * FROM samples WHERE session_id = :sessionId AND id > :afterId ORDER BY id LIMIT :limit")
    suspend fun samplesAfter(sessionId: Long, afterId: Long, limit: Int): List<SampleEntity>
}

@Database(entities = [SessionEntity::class, SampleEntity::class], version = 2, exportSchema = true)
abstract class EdgePulseDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao

    companion object {
        fun create(context: Context): EdgePulseDatabase =
            Room.databaseBuilder(context, EdgePulseDatabase::class.java, "edgepulse.db")
                .addMigrations(MIGRATION_1_2)
                .build()

        /** Version 2 adds the recycle bin. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN deleted_at INTEGER")
            }
        }
    }
}
