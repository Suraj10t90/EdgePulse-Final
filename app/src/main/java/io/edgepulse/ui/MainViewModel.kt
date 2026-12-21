package io.edgepulse.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.app.Application
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.edgepulse.EdgePulseApp
import io.edgepulse.dashboardOrAll
import io.edgepulse.data.AppSettings
import io.edgepulse.data.ExportFormat
import io.edgepulse.data.FtpSettings
import io.edgepulse.data.HttpSettings
import io.edgepulse.data.SessionEntity
import io.edgepulse.export.SessionStats
import io.edgepulse.model.Metric
import io.edgepulse.telemetry.ProbeConfig
import io.edgepulse.telemetry.ProbeMode
import io.edgepulse.telemetry.ProbeResult
import io.edgepulse.telemetry.ProbeRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A transient message for the snackbar, optionally with one action such as Undo. */
data class UiMessage(val text: String, val actionLabel: String? = null, val onAction: (() -> Unit)? = null)

enum class Tab(val label: String) { LIVE("Live"), SESSIONS("Sessions"), REMOTE("Remote"), SETTINGS("Settings") }

/** Editable copy of the probe settings; text fields stay as text so partial input is representable. */
data class ProbeDraft(val host: String, val port: String, val mode: ProbeMode, val timeoutMs: Int, val route: ProbeRoute) {
    val hostError: String? get() = if (ProbeConfig.isValidHost(host)) null else "Enter a hostname or IP address"
    val portError: String?
        get() = if (mode == ProbeMode.ICMP || port.toIntOrNull() in 1..65535) null else "1 to 65535"
    val isValid: Boolean get() = hostError == null && portError == null

    fun toConfig(fallbackPort: Int): ProbeConfig =
        ProbeConfig(host.trim(), port.toIntOrNull() ?: fallbackPort, mode, timeoutMs, route)

    companion object {
        fun of(c: ProbeConfig) = ProbeDraft(c.host, c.port.toString(), c.mode, c.timeoutMs, c.route)
    }
}

data class FtpDraft(
    val host: String,
    val port: String,
    val username: String,
    val password: String,
    val remoteDir: String,
    val hostId: String,
    val limit: String,
    val auto: Boolean,
    val autoInterval: String,
) {
    val portError: String? get() = if (port.toIntOrNull() in 1..65535) null else "1 to 65535"
    val limitError: String? get() = if (limit.toIntOrNull() in 1..1000) null else "1 to 1000"
    val intervalError: String? get() = if (autoInterval.toIntOrNull() in 5..3600) null else "5 to 3600 s"
    val isValid: Boolean get() = portError == null && limitError == null && intervalError == null

    fun toSettings() = FtpSettings(
        host.trim(), port.toInt(), username.trim(), password, remoteDir.trim(), hostId.trim(),
        limit.toInt(), auto, autoInterval.toInt(),
    )

    companion object {
        fun of(f: FtpSettings) = FtpDraft(
            f.host, f.port.toString(), f.username, f.password, f.remoteDir, f.hostId,
            f.sampleLimit.toString(), f.autoUpload, f.autoIntervalSec.toString(),
        )
    }
}

sealed interface ProbeTest {
    data object Idle : ProbeTest
    data object Running : ProbeTest
    data class Done(val target: String, val result: ProbeResult) : ProbeTest
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val container = (app as EdgePulseApp).container

    val settings: StateFlow<AppSettings> = container.settings
    val settingsLoaded = container.settingsLoaded
    val latest = container.engine.latest
    val history = container.engine.history
    val recording = container.recorder.state
    val serverState = container.httpServer.state
    val accessLog = container.httpServer.accessLog
    val ftpConsole = container.ftp.console
    val ftpBusy = container.ftp.busy
    val notices = container.notices

    val sessions: StateFlow<List<SessionEntity>> =
        container.repository.sessions.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Sessions in the recycle bin. */
    val bin: StateFlow<List<SessionEntity>> =
        container.repository.bin.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _shares = MutableSharedFlow<Intent>(extraBufferCapacity = 2)
    /** Share sheets to open. The Activity opens them; a background context is not allowed to. */
    val shares: SharedFlow<Intent> = _shares

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages

    var tab by mutableStateOf(Tab.LIVE)
    var probeDraft by mutableStateOf<ProbeDraft?>(null)
    var ftpDraft by mutableStateOf<FtpDraft?>(null)
    var probeTest by mutableStateOf<ProbeTest>(ProbeTest.Idle)
        private set
    var exporting by mutableStateOf(false)
        private set

    /** Outcome of the last export started from a session sheet, shown inside that sheet. */
    var exportMessage by mutableStateOf<String?>(null)

    val probeDirty: Boolean get() = probeDraft?.let { it != ProbeDraft.of(settings.value.probe) } ?: false
    val ftpDirty: Boolean get() = ftpDraft?.let { it != FtpDraft.of(settings.value.ftp) } ?: false

    fun consumeNotice() = container.consumeNotice()

    private fun say(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        _messages.tryEmit(UiMessage(message, actionLabel, onAction))
    }


    // Recording

    fun toggleRecording() = container.recorder.toggle()

    // Dashboard

    fun setMetricOrder(visibleOrder: List<String>) = viewModelScope.launch {
        // Hidden metrics keep their relative position after the visible ones.
        val rest = settings.value.metricOrder.filter { it !in visibleOrder }
        container.settingsStore.setMetricOrder(visibleOrder + rest)
    }

    fun resetMetricOrder() = viewModelScope.launch {
        container.settingsStore.resetMetricOrder()
        say("Dashboard order reset")
    }

    /** Hides a card from the dashboard and offers to put it back. */
    fun hideMetric(metric: Metric) = viewModelScope.launch {
        container.settingsStore.setEnabledMetrics(settings.value.enabledMetrics - metric.key)
        say("${metric.label} hidden", "Undo") { setMetricEnabled(metric, true) }
    }

    fun setMetricEnabled(metric: Metric, enabled: Boolean) = viewModelScope.launch {
        val current = settings.value.enabledMetrics
        container.settingsStore.setEnabledMetrics(if (enabled) current + metric.key else current - metric.key)
    }

    fun setEnabledMetrics(keys: Set<String>) = viewModelScope.launch { container.settingsStore.setEnabledMetrics(keys) }

    fun saveTemplate(name: String) = viewModelScope.launch {
        val clean = name.trim().take(24)
        if (clean.isEmpty()) return@launch
        if (clean in AppSettings.BUILT_IN_TEMPLATES) {
            say("\"$clean\" is a built-in template name")
            return@launch
        }
        container.settingsStore.setTemplates(settings.value.templates + (clean to settings.value.enabledMetrics))
        say("Template \"$clean\" saved")
    }

    fun deleteTemplate(name: String) = viewModelScope.launch {
        container.settingsStore.setTemplates(settings.value.templates - name)
    }

    // Settings

    fun setInterval(ms: Long) = viewModelScope.launch { container.settingsStore.setInterval(ms) }
    fun setExportFormat(format: ExportFormat) = viewModelScope.launch { container.settingsStore.setExportFormat(format) }
    fun setAutoExport(enabled: Boolean) = viewModelScope.launch { container.settingsStore.setAutoExport(enabled) }
    fun setOnboarded() = viewModelScope.launch { container.settingsStore.setOnboarded() }

    fun setDeviceId(id: String) = viewModelScope.launch {
        container.settingsStore.setDeviceId(id)
        say("Device ID saved")
    }

    fun saveProbe() = viewModelScope.launch {
        val draft = probeDraft ?: return@launch
        if (!draft.isValid) return@launch
        val config = draft.toConfig(settings.value.probe.port).sanitised()
        container.settingsStore.setProbe(config)
        probeDraft = null
        say("Probing ${config.targetLabel}")
    }

    fun discardProbe() {
        probeDraft = null
        probeTest = ProbeTest.Idle
    }

    fun testProbe() {
        val draft = probeDraft ?: ProbeDraft.of(settings.value.probe)
        if (!draft.isValid || probeTest == ProbeTest.Running) return
        val config = draft.toConfig(settings.value.probe.port).sanitised()
        probeTest = ProbeTest.Running
        viewModelScope.launch {
            val result = try {
                container.engine.prober.probeOnce(config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProbeResult(null, "Failed")
            }
            probeTest = ProbeTest.Done(config.targetLabel, result)
        }
    }

    // Remote

    fun setHttp(http: HttpSettings) = viewModelScope.launch { container.settingsStore.setHttp(http) }
    fun regenerateToken() = viewModelScope.launch {
        container.settingsStore.regenerateToken()
        say("New access token generated")
    }
    fun clearAccessLog() = container.httpServer.clearLog()

    fun saveFtp() = viewModelScope.launch {
        val draft = ftpDraft ?: return@launch
        if (!draft.isValid) return@launch
        container.settingsStore.setFtp(draft.toSettings())
        ftpDraft = null
        say("FTP settings saved")
    }

    fun discardFtp() {
        ftpDraft = null
    }

    fun testFtp() = viewModelScope.launch {
        val target = ftpDraft?.takeIf { it.isValid }?.toSettings() ?: settings.value.ftp
        container.ftp.test(target)
    }

    fun uploadNow() = viewModelScope.launch { container.ftp.uploadLatest() }
    fun uploadSession(session: SessionEntity) = viewModelScope.launch {
        exportMessage = "Uploading…"
        exportMessage = if (container.ftp.uploadSession(session)) "Uploaded to the FTP server" else "Upload failed. See Remote › FTP upload › Activity."
    }
    fun clearFtpConsole() = container.ftp.clearConsole()

    // Sessions

    suspend fun summarise(session: SessionEntity): SessionStats? = try {
        container.exports.summarise(session)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    fun renameSession(session: SessionEntity, name: String) = viewModelScope.launch {
        container.repository.rename(session.id, name)
    }

    /** Deleting moves a session to the recycle bin, so it can be undone or restored later. */
    fun deleteSession(session: SessionEntity) = viewModelScope.launch {
        container.repository.moveToBin(listOf(session.id))
        say("Session deleted", "Undo") { restore(listOf(session.id)) }
    }

    fun deleteAllSessions() = viewModelScope.launch {
        val ids = container.repository.moveFinishedToBin()
        if (ids.isEmpty()) return@launch
        val what = if (ids.size == 1) "1 session" else "${ids.size} sessions"
        say("$what deleted", "Undo") { restore(ids) }
    }

    fun restore(ids: List<Long>) = viewModelScope.launch { container.repository.restore(ids) }

    fun restoreSession(session: SessionEntity) = viewModelScope.launch {
        container.repository.restore(listOf(session.id))
        say("Restored \"${session.name}\"")
    }

    fun restoreAll() = viewModelScope.launch {
        val ids = bin.value.map { it.id }
        container.repository.restore(ids)
        say(if (ids.size == 1) "Restored 1 session" else "Restored ${ids.size} sessions")
    }

    fun deleteForever(session: SessionEntity) = viewModelScope.launch {
        container.repository.purge(session.id)
        say("Permanently deleted \"${session.name}\"")
    }

    fun emptyBin() = viewModelScope.launch {
        container.repository.emptyBin()
        say("Recycle bin emptied")
    }

    fun purgeExpiredBin() = viewModelScope.launch { container.repository.purgeExpired() }

    fun saveToDownloads(session: SessionEntity, format: ExportFormat) = export {
        val file = container.exports.export(session.id, format, settings.value.dashboardOrAll())
        val name = container.exports.saveToDownloads(file, format)
        container.exports.discard(file)
        exportMessage = "Saved to Downloads/EdgePulse/$name"
    }

    fun saveAllToDownloads(format: ExportFormat) = export {
        val finished = sessions.value.filter { !it.isActive }
        for (session in finished) {
            val file = container.exports.export(session.id, format, settings.value.dashboardOrAll())
            container.exports.saveToDownloads(file, format)
            container.exports.discard(file)
        }
        say("Saved ${finished.size} sessions to Downloads/EdgePulse")
    }

    fun share(session: SessionEntity, format: ExportFormat) = export {
        val file = container.exports.export(session.id, format, settings.value.dashboardOrAll())
        _shares.tryEmit(container.exports.shareIntent(file, format))
    }

    private fun export(block: suspend () -> Unit) {
        if (exporting) return
        exporting = true
        exportMessage = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = "Export failed: ${e.message ?: "unknown error"}"
                exportMessage = message
                say(message)
            } finally {
                exporting = false
            }
        }
    }
}
