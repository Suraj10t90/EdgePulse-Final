package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface TelemetryDao {
    @Query("SELECT * FROM telemetry_logs ORDER BY timestamp DESC")
    fun getAllLogsFlow(): Flow<List<TelemetryLog>>

    @Query("SELECT * FROM telemetry_logs ORDER BY timestamp DESC")
    suspend fun getAllLogs(): List<TelemetryLog>

    @Query("SELECT * FROM telemetry_logs WHERE timestamp >= :startTime AND timestamp <= :endTime ORDER BY timestamp ASC")
    suspend fun getLogsInRange(startTime: Long, endTime: Long): List<TelemetryLog>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: TelemetryLog): Long

    @Query("DELETE FROM telemetry_logs WHERE id = :id")
    suspend fun deleteLogById(id: Long)

    @Query("DELETE FROM telemetry_logs")
    suspend fun clearAllLogs()

    // Session Operations
    @Query("SELECT * FROM sessions ORDER BY id DESC")
    fun getAllSessionsFlow(): Flow<List<Session>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: Session): Long

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteSessionById(id: Long)

    @Query("UPDATE sessions SET sessionName = :newName WHERE id = :id")
    suspend fun updateSessionName(id: Long, newName: String)

    @Query("DELETE FROM sessions")
    suspend fun clearAllSessions()
}
