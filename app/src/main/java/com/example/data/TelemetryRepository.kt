package com.example.data

import kotlinx.coroutines.flow.Flow

class TelemetryRepository(private val telemetryDao: TelemetryDao) {
    val allLogsFlow: Flow<List<TelemetryLog>> = telemetryDao.getAllLogsFlow()

    suspend fun getAllLogs(): List<TelemetryLog> = telemetryDao.getAllLogs()

    suspend fun getLogsInRange(startTime: Long, endTime: Long): List<TelemetryLog> {
        return telemetryDao.getLogsInRange(startTime, endTime)
    }

    suspend fun insertLog(log: TelemetryLog): Long = telemetryDao.insertLog(log)

    suspend fun deleteLogById(id: Long) = telemetryDao.deleteLogById(id)

    suspend fun clearAllLogs() = telemetryDao.clearAllLogs()

    // Session Operations
    val allSessionsFlow: Flow<List<Session>> = telemetryDao.getAllSessionsFlow()

    suspend fun insertSession(session: Session): Long = telemetryDao.insertSession(session)

    suspend fun deleteSessionById(id: Long) = telemetryDao.deleteSessionById(id)

    suspend fun updateSessionName(id: Long, newName: String) = telemetryDao.updateSessionName(id, newName)

    suspend fun clearAllSessions() = telemetryDao.clearAllSessions()
}
