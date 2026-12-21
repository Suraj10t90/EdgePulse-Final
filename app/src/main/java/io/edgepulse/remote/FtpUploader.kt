package io.edgepulse.remote

import io.edgepulse.data.AppSettings
import io.edgepulse.data.ExportFormat
import io.edgepulse.data.FtpSettings
import io.edgepulse.data.SessionEntity
import io.edgepulse.data.SessionRepository
import io.edgepulse.export.ExportManager
import io.edgepulse.model.Metric
import io.edgepulse.model.Sample
import io.edgepulse.telemetry.TelemetryEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pushes telemetry to the configured FTP server and keeps a short human-readable activity log. */
class FtpUploader(
    private val engine: TelemetryEngine,
    private val settings: StateFlow<AppSettings>,
    private val exports: ExportManager,
) {
    private val mutex = Mutex()

    private val _console = MutableStateFlow<List<String>>(emptyList())
    val console: StateFlow<List<String>> = _console

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun clearConsole() {
        _console.value = emptyList()
    }

    /** Verifies that the server accepts the credentials and the remote directory. */
    suspend fun test(ftp: FtpSettings): Boolean = transfer(ftp, "Connection test") { }

    /** Uploads the most recent buffered readings as one JSON file, replacing the previous upload. */
    suspend fun uploadLatest(): Boolean {
        val current = settings.value
        val ftp = current.ftp
        val samples = engine.recent(ftp.sampleLimit)
        if (samples.isEmpty()) {
            say("Nothing to upload yet")
            return false
        }
        val name = "telemetry_${ExportManager.safeName(current.deviceId).replace(' ', '_')}_latest.json"
        val payload = latestPayload(current.deviceId, ftp.hostId, samples)
        return transfer(ftp, "Upload of ${samples.size} readings") { client ->
            client.upload(name, ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)))
        }
    }

    /** Uploads a complete recorded session as JSON. */
    suspend fun uploadSession(session: SessionEntity): Boolean {
        val ftp = settings.value.ftp
        val file = try {
            exports.export(session.id, ExportFormat.JSON, Metric.entries)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say("Could not prepare ${session.name}: ${e.message}")
            return false
        }
        return try {
            transfer(ftp, "Upload of ${session.name}") { client ->
                file.inputStream().use { client.upload(file.name.replace(' ', '_'), it) }
            }
        } finally {
            exports.discard(file)
        }
    }

    private suspend fun transfer(ftp: FtpSettings, what: String, action: (FtpClient) -> Unit): Boolean {
        if (!ftp.isConfigured) {
            say("No FTP server configured")
            return false
        }
        return mutex.withLock {
            _busy.value = true
            try {
                withContext(Dispatchers.IO) {
                    FtpClient(ftp.host, ftp.port, log = ::say).use { client ->
                        // Socket writes have no timeout of their own, so a server that stops reading
                        // would hold this lock for ever. The watchdog closes the sockets instead.
                        val watchdog = launch {
                            delay(TRANSFER_DEADLINE_MS)
                            say("$what timed out")
                            client.abort()
                        }
                        try {
                            client.connect(ftp.username, ftp.password)
                            if (ftp.remoteDir.isNotBlank()) client.changeDirectory(ftp.remoteDir)
                            action(client)
                        } finally {
                            watchdog.cancel()
                        }
                    }
                }
                say("$what succeeded")
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say("$what failed: ${e.message ?: e.javaClass.simpleName}")
                false
            } finally {
                _busy.value = false
            }
        }
    }

    private fun say(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _console.update { (it + "$time  $message").takeLast(CONSOLE_LINES) }
    }

    companion object {
        private const val CONSOLE_LINES = 120
        private const val TRANSFER_DEADLINE_MS = 120_000L

        fun latestPayload(deviceId: String, hostId: String, samples: List<Sample>, now: Long = System.currentTimeMillis()): String {
            val body = SessionRepository.json.encodeToString(ListSerializer(Sample.serializer()), samples)
            return "{\"device_id\":${JsonPrimitive(deviceId)},\"host_id\":${JsonPrimitive(hostId)}," +
                "\"transmission_timestamp\":$now,\"sample_count\":${samples.size},\"samples\":$body}"
        }
    }
}
