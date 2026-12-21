package io.edgepulse.recording

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import io.edgepulse.data.AppSettings
import io.edgepulse.data.SessionEntity
import io.edgepulse.data.SessionRepository
import io.edgepulse.telemetry.TelemetryEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class RecordingState(val sessionId: Long, val name: String, val startedAt: Long, val samples: Int)

/**
 * Owns the recording lifecycle. Readings are written to the database as they arrive, so a crash
 * or a kill loses at most the reading in flight, never the session.
 *
 * Starting and stopping run in the application's scope, not a screen's, so closing the app
 * half-way through either can never leave the state, the engine and the service out of step.
 */
class Recorder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val engine: TelemetryEngine,
    private val repository: SessionRepository,
    private val settings: StateFlow<AppSettings>,
) {
    private val mutex = Mutex()
    private var job: Job? = null
    private var lease: TelemetryEngine.Lease? = null

    private val _state = MutableStateFlow<RecordingState?>(null)
    val state: StateFlow<RecordingState?> = _state

    private val _finished = MutableSharedFlow<SessionEntity>(extraBufferCapacity = 4)
    /** Emits each session once it has been closed and has at least one reading. */
    val finished: SharedFlow<SessionEntity> = _finished

    private val _problems = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Plain-language reasons a recording could not start or had to stop. */
    val problems: SharedFlow<String> = _problems

    /** Starts a session if none is running, otherwise stops the one that is. */
    fun toggle() {
        scope.launch { if (_state.value == null) start() else stop() }
    }

    fun requestStop() {
        scope.launch { stop() }
    }

    private suspend fun start() = mutex.withLock {
        if (_state.value != null) return@withLock
        val current = settings.value
        val session = try {
            repository.start(
                intervalMs = current.intervalMs,
                probeTarget = current.probe.sanitised().targetLabel,
                deviceId = current.deviceId,
                startedAt = System.currentTimeMillis(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _problems.tryEmit("Recording could not start: ${e.message ?: "the session could not be saved"}")
            return@withLock
        }
        // The service reads this state when it comes up, so it is set before the service is asked for.
        _state.value = RecordingState(session.id, session.name, session.startedAt, 0)
        try {
            ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
        } catch (e: Exception) {
            // Android can refuse a foreground service, for example when the app is not in front.
            _state.value = null
            runCatching { repository.purge(session.id) }
            _problems.tryEmit("Recording could not start. Open EdgePulse and try again.")
            return@withLock
        }
        lease = engine.acquire()
        job = scope.launch {
            try {
                engine.samples.collect { sample ->
                    repository.append(session.id, sample)
                    _state.update { it?.copy(samples = it.samples + 1) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Most likely the disk is full. Keep what was saved and stop cleanly.
                _problems.tryEmit("Recording stopped: readings could not be saved (${e.message ?: "storage error"})")
                scope.launch { stop() }
            }
        }
    }

    private suspend fun stop() = withContext(NonCancellable) {
        mutex.withLock {
            val active = _state.value ?: return@withLock
            job?.cancelAndJoin()
            job = null
            lease?.release()
            lease = null
            runCatching {
                if (active.samples == 0) {
                    repository.purge(active.sessionId)
                } else {
                    repository.finish(active.sessionId, System.currentTimeMillis())
                    repository.session(active.sessionId)?.let { _finished.tryEmit(it) }
                }
            }
            // The service watches this state and stops itself. It is not stopped from here: a
            // service asked to stop before it has gone foreground makes Android kill the app.
            _state.value = null
        }
    }
}
