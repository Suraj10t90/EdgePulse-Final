package io.edgepulse.remote

import io.edgepulse.data.SessionRepository
import io.edgepulse.model.Sample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest

data class AccessEntry(val time: Long, val client: String, val request: String, val status: Int, val note: String = "")

sealed interface ServerState {
    data object Stopped : ServerState
    data class Running(val port: Int) : ServerState
    data class Failed(val reason: String) : ServerState
}

/** What the server needs from the rest of the app; kept as an interface so it can be faked in tests. */
interface TelemetrySource {
    fun recent(count: Int): List<Sample>
    fun deviceId(): String
    fun appVersion(): String
    fun recordingSessionId(): Long?
}

/**
 * Small read-only HTTP/1.1 server for pulling live telemetry over the local network.
 * Each connection serves one request and is closed; concurrency and request size are bounded.
 */
class HttpServer(private val scope: CoroutineScope, private val source: TelemetrySource) {

    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = _state

    private val _accessLog = MutableStateFlow<List<AccessEntry>>(emptyList())
    val accessLog: StateFlow<List<AccessEntry>> = _accessLog

    private var socket: ServerSocket? = null
    private var job: Job? = null
    private val slots = Semaphore(MAX_CONNECTIONS)

    @Synchronized
    fun start(port: Int, requiredToken: String?) {
        stop()
        val server = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port), 16)
            }
        } catch (e: IOException) {
            _state.value = ServerState.Failed("Port $port is unavailable")
            return
        }
        socket = server
        _state.value = ServerState.Running(port)
        job = scope.launch(Dispatchers.IO) {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (e: IOException) {
                    break
                }
                if (!slots.tryAcquire()) {
                    runCatching { respond(client, 503, error("Server busy")) }
                    runCatching { client.close() }
                    continue
                }
                launch {
                    try {
                        handle(client, requiredToken)
                    } catch (e: IOException) {
                        // A client that vanishes mid-reply must never take the server down.
                    } finally {
                        runCatching { client.close() }
                        slots.release()
                    }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        runCatching { socket?.close() }
        socket = null
        job?.cancel()
        job = null
        _state.value = ServerState.Stopped
    }

    fun clearLog() {
        _accessLog.value = emptyList()
    }

    private fun handle(client: Socket, requiredToken: String?) {
        val address = client.inetAddress?.hostAddress ?: "unknown"
        client.soTimeout = READ_TIMEOUT_MS
        val request = try {
            HttpRequest.read(client.getInputStream(), deadlineMs = HEAD_DEADLINE_MS)
        } catch (e: BadRequest) {
            runCatching { respond(client, 400, error(e.message ?: "Bad request")) }
            log(address, "—", 400, e.message.orEmpty())
            return
        } catch (e: SocketTimeoutException) {
            return
        } catch (e: IOException) {
            return
        }
        val (status, body, note) = route(request, requiredToken)
        try {
            respond(client, status, body, headOnly = request.method == "HEAD")
        } catch (e: IOException) {
            return
        }
        log(address, "${request.method} ${request.path}", status, note)
    }

    private fun route(request: HttpRequest, requiredToken: String?): Triple<Int, String, String> {
        if (request.method != "GET" && request.method != "HEAD") {
            return Triple(405, error("Only GET is supported"), "")
        }
        if (requiredToken != null && !constantTimeEquals(request.bearerToken.orEmpty(), requiredToken)) {
            return Triple(401, error("Missing or invalid token"), "rejected: token")
        }
        val deviceId = source.deviceId()
        val requestedDevice = request.query["device_id"]
        if (!requestedDevice.isNullOrEmpty() && requestedDevice != deviceId) {
            return Triple(403, error("Device ID mismatch"), "rejected: device_id=$requestedDevice")
        }
        val caller = request.query["host_id"]?.take(40)?.let { "host $it" }.orEmpty()
        return when (request.path) {
            "/", "/api/v1", "/api/v1/status" -> Triple(200, status(deviceId), caller)
            "/api/v1/latest" -> {
                val latest = source.recent(1).lastOrNull()
                if (latest == null) Triple(404, error("No reading available yet"), caller)
                else Triple(200, json.encodeToString(Sample.serializer(), latest), caller)
            }
            "/api/v1/samples" -> {
                val n = count(request) ?: return Triple(400, error("n must be between 1 and $MAX_SAMPLES"), caller)
                val since = request.query["since"]?.toLongOrNull()
                // Filter first, then limit, so a poller that falls behind gets the oldest unseen rows' successors, not a gap.
                val samples = if (since != null) source.recent(MAX_SAMPLES).filter { it.timestamp > since }.takeLast(n) else source.recent(n)
                Triple(200, json.encodeToString(ListSerializer(Sample.serializer()), samples), "$caller ${samples.size} samples".trim())
            }
            // Same shape as the original EdgePulse endpoint, for collectors written against it.
            "/logs" -> {
                val n = count(request) ?: return Triple(400, error("n must be between 1 and $MAX_SAMPLES"), caller)
                val samples = source.recent(n)
                Triple(200, buildJsonArray { samples.forEach { add(LegacyFormat.encode(it)) } }.toString(), "$caller ${samples.size} samples".trim())
            }
            else -> Triple(404, error("Unknown endpoint"), "")
        }
    }

    private fun count(request: HttpRequest): Int? {
        val raw = request.query["n"] ?: return DEFAULT_SAMPLES
        return raw.toIntOrNull()?.takeIf { it in 1..MAX_SAMPLES }
    }

    private fun status(deviceId: String): String = buildJsonObject {
        put("app", "EdgePulse")
        put("version", source.appVersion())
        put("device_id", deviceId)
        put("time", System.currentTimeMillis())
        put("recording", source.recordingSessionId() != null)
        put("buffered_samples", source.recent(MAX_SAMPLES).size)
        put("endpoints", buildJsonArray {
            add(JsonPrimitive("/api/v1/status"))
            add(JsonPrimitive("/api/v1/latest"))
            add(JsonPrimitive("/api/v1/samples?n=50&since=<epoch_ms>"))
            add(JsonPrimitive("/logs?n=50"))
        })
    }.toString()

    private fun error(message: String): String = buildJsonObject {
        put("status", "error")
        put("message", message)
    }.toString()

    private fun respond(client: Socket, status: Int, body: String, headOnly: Boolean = false) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 $status ${reason(status)}\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            if (status == 401) append("WWW-Authenticate: Bearer\r\n")
            if (status == 405) append("Allow: GET, HEAD\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = client.getOutputStream()
        out.write(head.toByteArray(Charsets.US_ASCII))
        if (!headOnly) out.write(bytes)
        out.flush()
    }

    private fun log(client: String, request: String, status: Int, note: String) {
        _accessLog.update { (listOf(AccessEntry(System.currentTimeMillis(), client, request, status, note)) + it).take(LOG_SIZE) }
    }

    companion object {
        const val MAX_SAMPLES = 1000
        const val DEFAULT_SAMPLES = 50
        private const val MAX_CONNECTIONS = 8
        private const val READ_TIMEOUT_MS = 3_000
        /** The whole request head must arrive within this, however slowly it trickles in. */
        private const val HEAD_DEADLINE_MS = 8_000L
        private const val LOG_SIZE = 100
        private val json = SessionRepository.json

        fun reason(status: Int) = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            503 -> "Service Unavailable"
            else -> "Error"
        }

        fun constantTimeEquals(a: String, b: String): Boolean =
            MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }
}

/** Field names used by the first EdgePulse release, kept so existing collectors keep working. */
object LegacyFormat {
    fun encode(s: Sample) = buildJsonObject {
        put("timestamp", s.timestamp)
        put("connectionType", s.transport.label)
        put("sinr", s.sinr)
        put("rsrp", s.rsrp)
        put("rsrq", s.rsrq)
        put("ssRsrp", s.ssRsrp)
        put("ssRsrq", s.ssRsrq)
        put("ssSinr", s.ssSinr)
        put("cqi", s.cqi)
        put("asu", s.asu)
        put("scs", s.scsKhz?.let { "$it kHz" })
        put("ping", s.rttMs)
        put("jitter", s.jitterMs)
        put("medianRtt", s.rttMedianMs)
        put("rtt95", s.rttP95Ms)
        put("owd", s.owdMs)
        put("probedIp", s.probeTarget)
        put("throughput", s.totalMbps)
        put("dlSpeed", s.dlMbps)
        put("ulSpeed", s.ulMbps)
        put("batteryLevel", s.batteryPct)
        put("batteryTemp", s.batteryTempC)
        put("ipAddress", s.ipAddress)
        put("ramTotal", s.ramTotalMb)
        put("ramUsed", s.ramUsedMb)
        put("storageTotal", s.storageTotalMb)
        put("storageUsed", s.storageUsedMb)
        put("rssi", s.wifiRssi ?: s.rssi)
        put("networkOperator", s.networkName ?: s.operator)
        put("ratType", s.rat)
        put("isSa", s.nrMode?.let { it == "SA" })
        put("bandNumber", s.band)
        put("frequency", s.frequencyMhz ?: s.wifiFrequencyMhz)
        put("bandwidth", s.bandwidthMhz)
        put("cpuUtil", s.cpuPct)
        put("gpuUtil", s.gpuPct)
    }
}
