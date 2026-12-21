package io.edgepulse

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import io.edgepulse.data.AppSettings
import io.edgepulse.data.EdgePulseDatabase
import io.edgepulse.data.SessionRepository
import io.edgepulse.data.SettingsStore
import io.edgepulse.export.ExportManager
import io.edgepulse.model.Sample
import io.edgepulse.recording.Recorder
import io.edgepulse.remote.FtpUploader
import io.edgepulse.remote.HttpServer
import io.edgepulse.remote.TelemetrySource
import io.edgepulse.telemetry.EngineConfig
import io.edgepulse.telemetry.TelemetryEngine
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class EdgePulseApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Application-scoped object graph. Everything here outlives any single screen. */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    private val startedAt = System.currentTimeMillis()

    /**
     * Background work must never take the process, and with it a recording, down. Anything
     * that escapes a job here is logged and that job alone ends.
     */
    private val safetyNet = CoroutineExceptionHandler { _, error -> Log.e("EdgePulse", "Background job failed", error) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + safetyNet)

    val settingsStore = SettingsStore(appContext)

    private val _settingsLoaded = MutableStateFlow(false)
    /** False until the stored settings have been read for the first time. */
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded

    val settings: StateFlow<AppSettings> = settingsStore.settings.stateIn(scope, SharingStarted.Eagerly, AppSettings())

    val repository = SessionRepository(EdgePulseDatabase.create(appContext))

    val engine = TelemetryEngine(
        context = appContext,
        scope = scope,
        config = settings.map { EngineConfig(it.intervalMs, it.probe) },
    )

    val recorder = Recorder(appContext, scope, engine, repository, settings)
    val exports = ExportManager(appContext, repository, BuildConfig.VERSION_NAME)
    val ftp = FtpUploader(engine, settings, exports)

    val httpServer = HttpServer(
        scope,
        object : TelemetrySource {
            override fun recent(count: Int): List<Sample> = engine.recent(count)
            override fun deviceId(): String = settings.value.deviceId
            override fun appVersion(): String = BuildConfig.VERSION_NAME
            override fun recordingSessionId(): Long? = recorder.state.value?.sessionId
        },
    )

    private val _notices = MutableStateFlow<String?>(null)
    /** One-line outcome of background work (auto-export, auto-upload) for the UI to surface. */
    val notices: StateFlow<String?> = _notices

    fun consumeNotice() {
        _notices.value = null
    }

    init {
        scope.launch {
            settingsStore.initialise(defaultDeviceId())
            settingsStore.settings.first()
            _settingsLoaded.value = true
            repository.recoverInterrupted(startedBefore = startedAt)
            repository.purgeExpired()
            exports.clearCache()
        }
        scope.launch { recorder.problems.collect { _notices.value = it } }
        runHttpServer()
        runAutoUpload()
        handleFinishedSessions()
    }

    /** The API server runs only while telemetry is being produced and the user has enabled it. */
    private fun runHttpServer() = scope.launch {
        combine(settings.map { it.http }.distinctUntilChanged(), engine.clientCount.map { it > 0 }.distinctUntilChanged()) { http, active ->
            http to active
        }.collectLatest { (http, active) ->
            if (http.enabled && active && http.token.isNotEmpty()) {
                httpServer.start(http.port, http.token.takeIf { http.requireToken })
            } else {
                httpServer.stop()
            }
        }
    }

    private fun runAutoUpload() = scope.launch {
        combine(recorder.state.map { it != null }.distinctUntilChanged(), settings.map { it.ftp }.distinctUntilChanged()) { recording, ftp ->
            if (recording && ftp.autoUpload && ftp.isConfigured) ftp.autoIntervalSec else null
        }.distinctUntilChanged().collectLatest { intervalSec ->
            if (intervalSec != null) {
                while (true) {
                    delay(intervalSec * 1000L)
                    ftp.uploadLatest()
                }
            }
        }
    }

    private fun handleFinishedSessions() = scope.launch {
        recorder.finished.collect { session ->
            val current = settings.value
            if (current.autoExport) {
                launch {
                    _notices.value = try {
                        val file = exports.export(session.id, current.exportFormat, current.dashboardOrAll())
                        val name = exports.saveToDownloads(file, current.exportFormat)
                        exports.discard(file)
                        "Saved $name to Downloads/EdgePulse"
                    } catch (e: Exception) {
                        "Automatic export failed: ${e.message}"
                    }
                }
            }
            if (current.ftp.autoUpload && current.ftp.isConfigured) {
                launch { ftp.uploadSession(session) }
            }
        }
    }

    private fun defaultDeviceId(): String =
        Build.MODEL.orEmpty().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifEmpty { "EdgePulse" }
}

/** Metrics to export: the user's selection, or everything if the selection is empty. */
fun AppSettings.dashboardOrAll() = dashboard.ifEmpty { io.edgepulse.model.Metric.entries.toList() }
