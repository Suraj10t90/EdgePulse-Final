package io.edgepulse.data

import androidx.room.withTransaction
import io.edgepulse.model.Sample
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

class SessionRepository(private val database: EdgePulseDatabase) {

    private val dao = database.sessionDao()

    val sessions: Flow<List<SessionEntity>> = dao.observeSessions()

    /** Sessions in the recycle bin, most recently deleted first. */
    val bin: Flow<List<SessionEntity>> = dao.observeBin()

    suspend fun session(id: Long): SessionEntity? = dao.session(id)

    suspend fun start(intervalMs: Long, probeTarget: String, deviceId: String, startedAt: Long): SessionEntity {
        val name = defaultName(startedAt)
        val session = SessionEntity(
            name = name,
            startedAt = startedAt,
            intervalMs = intervalMs,
            probeTarget = probeTarget,
            deviceId = deviceId,
        )
        return session.copy(id = dao.insert(session))
    }

    suspend fun append(sessionId: Long, sample: Sample) {
        database.withTransaction {
            dao.insert(SampleEntity(sessionId = sessionId, timestamp = sample.timestamp, payload = json.encodeToString(Sample.serializer(), sample)))
            dao.incrementCount(sessionId)
        }
    }

    suspend fun finish(sessionId: Long, endedAt: Long) = dao.finish(sessionId, endedAt)

    suspend fun rename(sessionId: Long, name: String) {
        val clean = name.trim().take(MAX_NAME_LENGTH)
        if (clean.isNotEmpty()) dao.rename(sessionId, clean)
    }

    /** Moves sessions to the recycle bin. They stay recoverable for [BIN_RETENTION_DAYS] days. */
    suspend fun moveToBin(ids: List<Long>, now: Long = System.currentTimeMillis()) {
        if (ids.isNotEmpty()) dao.setDeleted(ids, now)
    }

    /** Moves every finished session to the recycle bin and returns their ids, for undo. */
    suspend fun moveFinishedToBin(now: Long = System.currentTimeMillis()): List<Long> = database.withTransaction {
        dao.finishedIds().also { if (it.isNotEmpty()) dao.setDeleted(it, now) }
    }

    suspend fun restore(ids: List<Long>) {
        if (ids.isNotEmpty()) dao.setDeleted(ids, null)
    }

    /** Permanently deletes one session and its readings. */
    suspend fun purge(sessionId: Long) = dao.purge(sessionId)

    suspend fun emptyBin() = dao.purgeBin()

    suspend fun purgeExpired(now: Long = System.currentTimeMillis()) =
        dao.purgeDeletedBefore(now - BIN_RETENTION_DAYS * 24L * 60 * 60 * 1000)

    /**
     * Closes sessions left open by an earlier process, using the time of their last reading, and
     * discards any that never recorded one.
     */
    suspend fun recoverInterrupted(startedBefore: Long) {
        for (session in dao.unfinished()) {
            // Anything started after this process came up is a live recording, not a leftover.
            if (session.startedAt >= startedBefore) continue
            val last = dao.lastSampleTime(session.id)
            if (last == null) dao.purge(session.id) else dao.finish(session.id, last)
        }
    }

    /** Streams a session's readings in order without loading them all into memory. */
    suspend fun forEachSample(sessionId: Long, action: suspend (Sample) -> Unit) {
        var after = 0L
        while (true) {
            val page = dao.samplesAfter(sessionId, after, PAGE_SIZE)
            if (page.isEmpty()) return
            for (row in page) {
                runCatching { json.decodeFromString(Sample.serializer(), row.payload) }.getOrNull()?.let { action(it) }
            }
            after = page.last().id
        }
    }

    companion object {
        const val MAX_NAME_LENGTH = 60
        const val BIN_RETENTION_DAYS = 30
        private const val PAGE_SIZE = 500

        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = false
        }

        fun defaultName(startedAt: Long): String =
            "Session " + java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date(startedAt))
    }
}
