package com.example.telemetry

import android.content.Context
import android.util.Log
import com.example.data.TelemetryLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentLinkedDeque

data class ServerAccessLog(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val clientIp: String,
    val hostId: String,
    val targetDeviceId: String,
    val requestedN: Int,
    val status: String,
    val details: String
)

object EmbeddedHttpServer {
    private const val TAG = "EmbeddedHttpServer"
    private var serverSocket: ServerSocket? = null
    private var isRunning = false
    private val scope = CoroutineScope(Dispatchers.IO)

    // Access logs of connection requests
    private val _accessLogs = MutableStateFlow<List<ServerAccessLog>>(emptyList())
    val accessLogs: StateFlow<List<ServerAccessLog>> = _accessLogs.asStateFlow()

    private val mutableLogList = ConcurrentLinkedDeque<ServerAccessLog>()

    fun start(context: Context, port: Int = 8080) {
        if (isRunning) {
            Log.d(TAG, "Server already running")
            return
        }
        isRunning = true
        scope.launch {
            try {
                serverSocket = ServerSocket(port)
                Log.i(TAG, "Embedded HTTP Server started on port $port")
                addLog("Local", "System", "N/A", 0, "Running", "HTTP Server listening on port $port")
                
                while (isRunning) {
                    val socket = serverSocket?.accept() ?: break
                    scope.launch {
                        handleConnection(context, socket)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Server exception: ${e.message}", e)
                addLog("Local", "System", "N/A", 0, "Error", "Server stopped with error: ${e.message}")
            } finally {
                isRunning = false
            }
        }
    }

    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
            serverSocket = null
            Log.i(TAG, "Embedded HTTP Server stopped")
            addLog("Local", "System", "N/A", 0, "Stopped", "HTTP Server shut down completed")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping server: ${e.message}")
        }
    }

    fun clearLogs() {
        mutableLogList.clear()
        _accessLogs.value = emptyList()
    }

    private fun addLog(
        clientIp: String,
        hostId: String,
        targetDeviceId: String,
        requestedN: Int,
        status: String,
        details: String
    ) {
        val newLog = ServerAccessLog(
            clientIp = clientIp,
            hostId = hostId,
            targetDeviceId = targetDeviceId,
            requestedN = requestedN,
            status = status,
            details = details
        )
        mutableLogList.addFirst(newLog)
        while (mutableLogList.size > 150) {
            mutableLogList.pollLast()
        }
        _accessLogs.value = mutableLogList.toList()
    }

    private fun handleConnection(context: Context, socket: Socket) {
        val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val out = socket.getOutputStream()
            
            val requestLine = reader.readLine() ?: return
            Log.d(TAG, "Request: $requestLine")
            
            // Expected line: GET /logs?n=20&host_id=abc&device_id=xyz HTTP/1.1
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                sendResponse(out, 400, "Bad Request", "text/plain", "Invalid HTTP request line.")
                return
            }
            
            val method = parts[0].uppercase()
            val fullPath = parts[1]
            
            if (method != "GET") {
                sendResponse(out, 405, "Method Not Allowed", "text/plain", "Only GET method is supported.")
                addLog(clientIp, "Unknown", "N/A", 0, "405", "Rejected non-GET method: $method")
                return
            }
            
            val rawPath = fullPath.substringBefore("?")
            val queryString = if (fullPath.contains("?")) fullPath.substringAfter("?") else ""
            val params = parseQueryParams(queryString)

            if (rawPath != "/logs") {
                sendResponse(out, 404, "Not Found", "text/plain", "Endpoint not found. Use /logs")
                addLog(clientIp, "Unknown", "N/A", 0, "404", "Endpoint unmatched: $rawPath")
                return
            }
            
            val limit = params["n"]?.toIntOrNull() ?: 50
            val requestedHostId = params["host_id"] ?: "UnknownHost"
            val requestedDeviceId = params["device_id"] ?: ""
            
            // Get local configured device ID
            val prefs = context.getSharedPreferences("edgepulse_prefs", Context.MODE_PRIVATE)
            val expectedDeviceId = prefs.getString("device_identifier", "Device-EdgePulse") ?: "Device-EdgePulse"
            
            if (requestedDeviceId.isNotEmpty() && requestedDeviceId != expectedDeviceId) {
                val errorMsg = JSONObject().apply {
                    put("status", "error")
                    put("message", "Device ID Mismatch. Active ID: $expectedDeviceId")
                }.toString()
                
                sendResponse(out, 403, "Forbidden", "application/json", errorMsg)
                addLog(
                    clientIp = clientIp,
                    hostId = requestedHostId,
                    targetDeviceId = requestedDeviceId,
                    requestedN = limit,
                    status = "403 Forbidden",
                    details = "Access denied: Device ID mismatch. Expected: $expectedDeviceId"
                )
                return
            }
            
            // Fetch logs
            val recentLogs = TelemetryBuffer.getLatestLogs(limit)
            val responseArray = JSONArray()
            for (log in recentLogs) {
                responseArray.put(serializeLogToJson(log))
            }
            
            val jsonResponse = responseArray.toString()
            sendResponse(out, 200, "OK", "application/json", jsonResponse)
            
            addLog(
                clientIp = clientIp,
                hostId = requestedHostId,
                targetDeviceId = if (requestedDeviceId.isEmpty()) expectedDeviceId else requestedDeviceId,
                requestedN = limit,
                status = "200 OK",
                details = "Successfully served $limit (actually returned ${recentLogs.size}) logs in JSON."
            )
            
        } catch (e: Exception) {
            Log.e(TAG, "Error handling socket request: ${e.message}", e)
        } finally {
            try {
                socket.close()
            } catch (e: Exception) {
                // Ignore
            }
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        if (query.isBlank()) return result
        val pairs = query.split("&")
        for (pair in pairs) {
            val idx = pair.indexOf("=")
            if (idx > 0) {
                val key = pair.substring(0, idx)
                val value = pair.substring(idx + 1)
                result[key] = value
            }
        }
        return result
    }

    private fun sendResponse(
        out: OutputStream,
        statusCode: Int,
        statusText: String,
        contentType: String,
        body: String
    ) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $statusCode $statusText\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${bodyBytes.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" + // Enable CORS for host clients
                "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(bodyBytes)
        out.flush()
    }

    private fun serializeLogToJson(log: TelemetryLog): JSONObject {
        return JSONObject().apply {
            put("id", log.id)
            put("timestamp", log.timestamp)
            put("connectionType", log.connectionType)
            put("snr", log.snr ?: JSONObject.NULL)
            put("sinr", log.sinr ?: JSONObject.NULL)
            put("rsrp", log.rsrp ?: JSONObject.NULL)
            put("rsrq", log.rsrq ?: JSONObject.NULL)
            put("ssRsrp", log.ssRsrp ?: JSONObject.NULL)
            put("ssRsrq", log.ssRsrq ?: JSONObject.NULL)
            put("ssSinr", log.ssSinr ?: JSONObject.NULL)
            put("cqi", log.cqi ?: JSONObject.NULL)
            put("asu", log.asu ?: JSONObject.NULL)
            put("scs", log.scs ?: JSONObject.NULL)
            put("ping", log.ping ?: JSONObject.NULL)
            put("jitter", log.jitter ?: JSONObject.NULL)
            put("medianRtt", log.medianRtt ?: JSONObject.NULL)
            put("rtt95", log.rtt95 ?: JSONObject.NULL)
            put("owd", log.owd ?: JSONObject.NULL)
            put("probedIp", log.probedIp ?: JSONObject.NULL)
            put("throughput", log.throughput ?: JSONObject.NULL)
            put("dlSpeed", log.dlSpeed ?: JSONObject.NULL)
            put("ulSpeed", log.ulSpeed ?: JSONObject.NULL)
            put("batteryLevel", log.batteryLevel ?: JSONObject.NULL)
            put("batteryTemp", log.batteryTemp ?: JSONObject.NULL)
            put("ipAddress", log.ipAddress ?: JSONObject.NULL)
            put("ramTotal", log.ramTotal ?: JSONObject.NULL)
            put("ramUsed", log.ramUsed ?: JSONObject.NULL)
            put("storageTotal", log.storageTotal ?: JSONObject.NULL)
            put("storageUsed", log.storageUsed ?: JSONObject.NULL)
            put("rssi", log.rssi ?: JSONObject.NULL)
            put("networkOperator", log.networkOperator ?: JSONObject.NULL)
            put("ratType", log.ratType ?: JSONObject.NULL)
            put("isSa", log.isSa ?: JSONObject.NULL)
            put("bandNumber", log.bandNumber ?: JSONObject.NULL)
            put("frequency", log.frequency ?: JSONObject.NULL)
            put("bandwidth", log.bandwidth ?: JSONObject.NULL)
            put("bwp", log.bwp ?: JSONObject.NULL)
            put("cpuUtil", log.cpuUtil ?: JSONObject.NULL)
            put("gpuUtil", log.gpuUtil ?: JSONObject.NULL)
        }
    }
}
