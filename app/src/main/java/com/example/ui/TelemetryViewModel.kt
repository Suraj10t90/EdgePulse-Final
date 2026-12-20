package com.example.ui

import android.util.Log
import java.io.File
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.Session
import com.example.data.TelemetryLog
import com.example.data.TelemetryRepository
import com.example.telemetry.LiveTelemetryState
import com.example.telemetry.TelemetryExporter
import com.example.telemetry.TelemetryMonitor
import com.example.telemetry.TelemetryLoggingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

class TelemetryViewModel(
    private val repository: TelemetryRepository,
    private val monitor: TelemetryMonitor,
    private val context: Context
) : ViewModel() {

    private val defaultAllSet = setOf(
        "SNR", "SINR", "RSRP", "SS-RSRP", "RSRQ", "SS-RSRQ", "RSSI", "Ping", "Jitter",
        "RTT 95%", "Median RTT", "OWD", "Probed IP", "Throughput", "DL Speed", "UL Speed", "SCS", "Frequency", "Bandwidth", "BWP", "CQI",
        "ASU", "IP Address", "CPU", "GPU", "Temp", "RAM", "Storage", "Battery"
    )

    // Embedded HTTP Server and FRP Tunnel States & persistence
    private val prefs = context.getSharedPreferences("edgepulse_prefs", Context.MODE_PRIVATE)

    private val _liveState = MutableStateFlow<LiveTelemetryState?>(null)
    val liveState: StateFlow<LiveTelemetryState?> = _liveState.asStateFlow()

    private val _isSessionLogging = MutableStateFlow(false)
    val isSessionLogging: StateFlow<Boolean> = _isSessionLogging.asStateFlow()

    private val _loggingIntervalMs = MutableStateFlow(prefs.getLong("logging_interval_ms", 1000L))
    val loggingIntervalMs: StateFlow<Long> = _loggingIntervalMs.asStateFlow()

    private val _sessionLogs = MutableStateFlow<List<TelemetryLog>>(emptyList())
    val sessionLogs: StateFlow<List<TelemetryLog>> = _sessionLogs.asStateFlow()

    private val _selectedTab = MutableStateFlow("data") // "data", "log", "config"
    val selectedTab: StateFlow<String> = _selectedTab.asStateFlow()

    private val _deviceIdentifier = MutableStateFlow(prefs.getString("device_identifier", "Device-EdgePulse") ?: "Device-EdgePulse")
    val deviceIdentifier: StateFlow<String> = _deviceIdentifier.asStateFlow()

    private val _ftpServerIp = MutableStateFlow(prefs.getString("ftp_server_ip", "YOUR_SERVER_STATIC_IP") ?: "YOUR_SERVER_STATIC_IP")
    val ftpServerIp: StateFlow<String> = _ftpServerIp.asStateFlow()

    private val _ftpServerPort = MutableStateFlow(prefs.getInt("ftp_server_port", 21))
    val ftpServerPort: StateFlow<Int> = _ftpServerPort.asStateFlow()

    private val _ftpUsername = MutableStateFlow(prefs.getString("ftp_username", "anonymous") ?: "anonymous")
    val ftpUsername: StateFlow<String> = _ftpUsername.asStateFlow()

    private val _ftpPassword = MutableStateFlow(prefs.getString("ftp_password", "") ?: "")
    val ftpPassword: StateFlow<String> = _ftpPassword.asStateFlow()

    private val _ftpHostIdentifier = MutableStateFlow(prefs.getString("ftp_host_identifier", "Host-Client") ?: "Host-Client")
    val ftpHostIdentifier: StateFlow<String> = _ftpHostIdentifier.asStateFlow()

    private val _ftpUploadLimitN = MutableStateFlow(prefs.getInt("ftp_upload_limit_n", 50))
    val ftpUploadLimitN: StateFlow<Int> = _ftpUploadLimitN.asStateFlow()

    private val _ftpAutoUpload = MutableStateFlow(prefs.getBoolean("ftp_auto_upload", false))
    val ftpAutoUpload: StateFlow<Boolean> = _ftpAutoUpload.asStateFlow()

    // Configurable Latency / N6 Target parameters
    private val _latencyTargetIp = MutableStateFlow(prefs.getString("latency_target_ip", "1.1.1.1") ?: "1.1.1.1")
    val latencyTargetIp: StateFlow<String> = _latencyTargetIp.asStateFlow()

    private val _latencyTargetPort = MutableStateFlow(prefs.getInt("latency_target_port", 53))
    val latencyTargetPort: StateFlow<Int> = _latencyTargetPort.asStateFlow()

    private val _latencyTimeoutMs = MutableStateFlow(prefs.getInt("latency_timeout_ms", 1000))
    val latencyTimeoutMs: StateFlow<Int> = _latencyTimeoutMs.asStateFlow()

    private val _latencyProbeMode = MutableStateFlow(prefs.getString("latency_probe_mode", "TCP_SYN") ?: "TCP_SYN")
    val latencyProbeMode: StateFlow<String> = _latencyProbeMode.asStateFlow()

    // Selected format for the ongoing/new logs
    private val _selectedFormatForNewSession = MutableStateFlow("CSV")
    val selectedFormatForNewSession: StateFlow<String> = _selectedFormatForNewSession.asStateFlow()

    // Telemetry Selection states
    private val _selectedTelemetry = MutableStateFlow<Set<String>>(defaultAllSet)
    val selectedTelemetry: StateFlow<Set<String>> = _selectedTelemetry.asStateFlow()

    val defaultTelemetryOrderList = listOf(
        "Throughput", "DL Speed", "UL Speed",
        "SNR", "SINR", "RSRP", "SS-RSRP", "RSRQ", "SS-RSRQ", "RSSI", "Ping", "Jitter",
        "RTT 95%", "Median RTT", "OWD", "Probed IP", "SCS", "Frequency", "Bandwidth",
        "BWP", "CQI", "ASU", "IP Address", "CPU", "GPU", "Temp", "RAM", "Storage", "Battery"
    )

    private val _telemetryOrder = MutableStateFlow<List<String>>(loadTelemetryOrder())
    val telemetryOrder: StateFlow<List<String>> = _telemetryOrder.asStateFlow()

    private fun loadTelemetryOrder(): List<String> {
        val saved = prefs.getString("telemetry_card_order", null)
        if (!saved.isNullOrBlank()) {
            val list = saved.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val merged = list.toMutableList()
            for (key in defaultTelemetryOrderList) {
                if (!merged.contains(key)) merged.add(key)
            }
            return merged
        }
        return defaultTelemetryOrderList
    }

    private val _customTemplates = MutableStateFlow<Map<String, Set<String>>>(
        mapOf(
            "Throughput" to setOf("Throughput", "DL Speed", "UL Speed", "Ping", "Bandwidth"),
            "Radio" to setOf("RSRP", "RSRQ", "RSSI", "SS-RSRP", "SS-RSRQ", "SINR"),
            "Latency" to setOf("Ping", "Jitter", "RTT 95%", "Median RTT", "OWD", "Probed IP"),
            "Quality" to setOf("CQI", "ASU", "BWP", "SCS", "Frequency")
        )
    )
    val customTemplates: StateFlow<Map<String, Set<String>>> = _customTemplates.asStateFlow()

    val allSessions: StateFlow<List<Session>> = repository.allSessionsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val allDbLogs: StateFlow<List<TelemetryLog>> = repository.allLogsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private var monitoringJob: Job? = null
    private var sessionStartTime: Long = 0L
    private val dbInsertChannel = Channel<TelemetryLog>(Channel.UNLIMITED)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            for (logEntry in dbInsertChannel) {
                runCatching { repository.insertLog(logEntry) }
            }
        }
        startLiveMonitoring()
    }

    fun setTab(tab: String) {
        _selectedTab.value = tab
    }

    fun setDeviceIdentifier(id: String) {
        val trimmed = id.trim()
        _deviceIdentifier.value = trimmed
        prefs.edit().putString("device_identifier", trimmed).apply()
    }

    fun setFtpServerIp(ip: String) {
        val trimmed = ip.trim()
        _ftpServerIp.value = trimmed
        prefs.edit().putString("ftp_server_ip", trimmed).apply()
    }

    fun setFtpServerPort(port: Int) {
        _ftpServerPort.value = port
        prefs.edit().putInt("ftp_server_port", port).apply()
    }

    fun setFtpUsername(user: String) {
        val trimmed = user.trim()
        _ftpUsername.value = trimmed
        prefs.edit().putString("ftp_username", trimmed).apply()
    }

    fun setFtpPassword(pass: String) {
        _ftpPassword.value = pass
        prefs.edit().putString("ftp_password", pass).apply()
    }

    fun setFtpHostIdentifier(hostId: String) {
        val trimmed = hostId.trim()
        _ftpHostIdentifier.value = trimmed
        prefs.edit().putString("ftp_host_identifier", trimmed).apply()
    }

    fun setFtpUploadLimitN(n: Int) {
        _ftpUploadLimitN.value = n
        prefs.edit().putInt("ftp_upload_limit_n", n).apply()
    }

    fun setFtpAutoUpload(checked: Boolean) {
        _ftpAutoUpload.value = checked
        prefs.edit().putBoolean("ftp_auto_upload", checked).apply()
    }

    fun setLoggingInterval(intervalMs: Long) {
        _loggingIntervalMs.value = intervalMs
        prefs.edit().putLong("logging_interval_ms", intervalMs).apply()
        startLiveMonitoring()
    }

    fun updateLatencyTarget(ip: String, port: Int, timeoutMs: Int = 1000, probeMode: String = "TCP_SYN") {
        val cleanIp = ip.trim().ifBlank { "1.1.1.1" }
        val cleanPort = port.coerceIn(1, 65535)
        val cleanTimeout = timeoutMs.coerceIn(100, 10000)
        _latencyTargetIp.value = cleanIp
        _latencyTargetPort.value = cleanPort
        _latencyTimeoutMs.value = cleanTimeout
        _latencyProbeMode.value = probeMode

        prefs.edit()
            .putString("latency_target_ip", cleanIp)
            .putInt("latency_target_port", cleanPort)
            .putInt("latency_timeout_ms", cleanTimeout)
            .putString("latency_probe_mode", probeMode)
            .apply()

        monitor.setLatencyTarget(cleanIp, cleanPort, cleanTimeout, probeMode)
    }

    fun testLatencyProbe(
        targetIp: String? = null,
        targetPort: Int? = null,
        timeoutMs: Int? = null,
        probeMode: String? = null,
        onResult: (Double?, String) -> Unit
    ) {
        val ip = (targetIp ?: _latencyTargetIp.value).trim().ifBlank { "1.1.1.1" }
        val port = targetPort ?: _latencyTargetPort.value
        val timeout = timeoutMs ?: _latencyTimeoutMs.value
        val mode = probeMode ?: _latencyProbeMode.value

        viewModelScope.launch {
            val result = if (mode == "ICMP" || port <= 0) {
                monitor.probeIcmpLatency(ip, timeout)
            } else {
                monitor.probeTcpLatency(ip, port, timeout)
            }
            onResult(result.first, result.second)
        }
    }

    fun setFormatForNewSession(format: String) {
        _selectedFormatForNewSession.value = format
    }

    // Telemetry selection configuration
    fun selectAllTelemetry(select: Boolean) {
        _selectedTelemetry.value = if (select) defaultAllSet else emptySet()
    }

    fun toggleTelemetryKey(key: String) {
        val current = _selectedTelemetry.value.toMutableSet()
        if (current.contains(key)) {
            current.remove(key)
        } else {
            current.add(key)
        }
        _selectedTelemetry.value = current
    }

    fun applyTemplate(templateName: String) {
        _customTemplates.value[templateName]?.let { keys ->
            _selectedTelemetry.value = keys
        }
    }

    fun createTemplate(name: String) {
        if (name.isBlank()) return
        val current = _customTemplates.value.toMutableMap()
        current[name] = _selectedTelemetry.value
        _customTemplates.value = current
    }

    fun updateTelemetryOrder(newOrder: List<String>) {
        val fullList = newOrder.toMutableList()
        for (key in defaultTelemetryOrderList) {
            if (!fullList.contains(key)) fullList.add(key)
        }
        _telemetryOrder.value = fullList
        prefs.edit().putString("telemetry_card_order", fullList.joinToString(",")).apply()
    }

    fun resetTelemetryOrder() {
        _telemetryOrder.value = defaultTelemetryOrderList
        prefs.edit().remove("telemetry_card_order").apply()
    }

    private fun startLiveMonitoring() {
        monitoringJob?.cancel()
        monitoringJob = viewModelScope.launch {
            monitor.startMonitoring(_loggingIntervalMs.value).collect { state ->
                val currentTime = System.currentTimeMillis()
                // Apply telemetry selection filter as data arrives
                val filteredLog = filterTelemetryLog(state.current.copy(timestamp = currentTime), _selectedTelemetry.value)
                val modifiedState = state.copy(current = filteredLog)

                _liveState.value = modifiedState

                // Always append to our size-limited thread-safe log buffer for JSON endpoint rendering
                com.example.telemetry.TelemetryBuffer.append(filteredLog)

                // Trigger automatic remote FTP upload if enabled in configurations with no delay
                com.example.telemetry.FtpTransmissionManager.uploadLatestLogs(context, force = false)

                if (_isSessionLogging.value) {
                    val logWithTimestamp = filteredLog.copy(timestamp = currentTime)
                    _sessionLogs.value = _sessionLogs.value + logWithTimestamp
                    dbInsertChannel.trySend(logWithTimestamp)
                }
            }
        }
    }

    private fun filterTelemetryLog(log: TelemetryLog, keys: Set<String>): TelemetryLog {
        return log.copy(
            snr = if (keys.contains("SNR")) log.snr else null,
            sinr = if (keys.contains("SINR")) log.sinr else null,
            rsrp = if (keys.contains("RSRP")) log.rsrp else null,
            ssRsrp = if (keys.contains("SS-RSRP")) log.ssRsrp else null,
            rsrq = if (keys.contains("RSRQ")) log.rsrq else null,
            ssRsrq = if (keys.contains("SS-RSRQ")) log.ssRsrq else null,
            ssSinr = if (keys.contains("SINR")) log.ssSinr else null,
            rssi = if (keys.contains("RSSI")) log.rssi else null,
            ping = if (keys.contains("Ping")) log.ping else null,
            jitter = if (keys.contains("Jitter")) log.jitter else null,
            rtt95 = if (keys.contains("RTT 95%")) log.rtt95 else null,
            medianRtt = if (keys.contains("Median RTT")) log.medianRtt else null,
            owd = if (keys.contains("OWD")) log.owd else null,
            scs = if (keys.contains("SCS")) log.scs else null,
            frequency = if (keys.contains("Frequency")) log.frequency else null,
            bandwidth = if (keys.contains("Bandwidth")) log.bandwidth else null,
            bwp = if (keys.contains("BWP")) log.bwp else null,
            cqi = if (keys.contains("CQI")) log.cqi else null,
            asu = if (keys.contains("ASU")) log.asu else null,
            throughput = if (keys.contains("Throughput")) log.throughput else null,
            dlSpeed = if (keys.contains("DL Speed")) log.dlSpeed else null,
            ulSpeed = if (keys.contains("UL Speed")) log.ulSpeed else null,
            batteryLevel = if (keys.contains("Battery")) log.batteryLevel else null,
            batteryTemp = if (keys.contains("Temp")) log.batteryTemp else null,
            ipAddress = if (keys.contains("IP Address")) log.ipAddress else null,
            cpuUtil = if (keys.contains("CPU")) log.cpuUtil else null,
            gpuUtil = if (keys.contains("GPU")) log.gpuUtil else null,
            ramUsed = if (keys.contains("RAM")) log.ramUsed else null,
            ramTotal = if (keys.contains("RAM")) log.ramTotal else null,
            storageUsed = if (keys.contains("Storage")) log.storageUsed else null,
            storageTotal = if (keys.contains("Storage")) log.storageTotal else null,
            probedIp = log.probedIp
        )
    }

    fun toggleSessionLogging() {
        viewModelScope.launch {
            val nextState = !_isSessionLogging.value
            _isSessionLogging.value = nextState
            
            if (nextState) {
                // START SESSION
                _sessionLogs.value = emptyList()
                sessionStartTime = System.currentTimeMillis()
                
                // Start compliance Background Foreground Service
                val serviceIntent = Intent(context, TelemetryLoggingService::class.java).apply {
                    putExtra("session_name", "Logging Active")
                }
                context.startService(serviceIntent)
            } else {
                // STOP SESSION - SAVE METADATA TO ROOM DB
                val currentLogs = _sessionLogs.value
                val startTime = sessionStartTime
                if (currentLogs.isNotEmpty()) {
                    val scount = allSessions.value.size
                    val newSessionName = "Session_${String.format(Locale.US, "%02d", scount + 1)}"
                    
                    val sdfDate = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
                    val sdfTime = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
                    
                    val dateLabel = sdfDate.format(Date(startTime))
                    val timeLabel = sdfTime.format(Date(startTime))
                    
                    val durationSeconds = (System.currentTimeMillis() - startTime) / 1000
                    val logsJson = serializeLogsList(currentLogs)
                    val kbSize = String.format(Locale.US, "%.2f KB", logsJson.length / 1024.0)
                    
                    val session = Session(
                        sessionName = newSessionName,
                        date = dateLabel,
                        time = timeLabel,
                        durationSeconds = durationSeconds,
                        formattedSize = kbSize,
                        fileFormat = _selectedFormatForNewSession.value,
                        logsJson = logsJson
                    )
                    
                    repository.insertSession(session)
                    
                    // Autosave feature if enabled
                    val isAutosaveEnabled = prefs.getBoolean("autosave_logs", false)
                    if (isAutosaveEnabled) {
                        saveSessionFile(session, isDirectDownload = true)
                    }
                }
                
                // Stopcompliance Background Foreground Service
                val serviceIntent = Intent(context, TelemetryLoggingService::class.java)
                context.stopService(serviceIntent)
            }
        }
    }

    // Session file actions (recreating individual files dynamically on request)
    fun renameSession(sessionId: Long, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            repository.updateSessionName(sessionId, newName)
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            repository.deleteSessionById(sessionId)
        }
    }

    fun clearAllSessions() {
        viewModelScope.launch {
            repository.clearAllSessions()
        }
    }

    fun saveSessionFile(session: Session, isDirectDownload: Boolean) {
        val list = deserializeLogsList(session.logsJson)
        val format = session.fileFormat.uppercase()
        val extension = format.lowercase()
        val nameWithExtension = "${session.sessionName}.$extension"
        
        val tempFile = when (format) {
            "CSV" -> TelemetryExporter.exportToCsv(context, list, _selectedTelemetry.value, justFile = true, destFileName = nameWithExtension)
            "JSON" -> TelemetryExporter.exportToJson(context, list, _selectedTelemetry.value, justFile = true, destFileName = nameWithExtension)
            "PDF" -> TelemetryExporter.exportToPdf(context, list, _selectedTelemetry.value, justFile = true, destFileName = nameWithExtension)
            else -> null
        }

        if (tempFile != null) {
            if (isDirectDownload) {
                // Direct public downloads copy
                TelemetryExporter.copyToDownloads(context, tempFile, nameWithExtension)
            } else {
                // Standard share sheets (brings up chooser to let user choose customizable locations)
                val formatType = when (format) {
                    "CSV" -> "text/csv"
                    "JSON" -> "application/json"
                    "PDF" -> "application/pdf"
                    else -> "*/*"
                }
                val authority = "${context.packageName}.fileprovider"
                val uri = androidx.core.content.FileProvider.getUriForFile(context, authority, tempFile)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = formatType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "EdgePulse Export: ${session.sessionName}")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(Intent.createChooser(intent, "Save ${session.sessionName} As...").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private fun saveSessionTempFile(session: Session): File? {
        val list = deserializeLogsList(session.logsJson)
        val format = session.fileFormat.uppercase()
        val extension = format.lowercase()
        val nameWithExtension = "${session.sessionName}.$extension"
        return when (format) {
            "CSV" -> TelemetryExporter.exportToCsv(context, list, _selectedTelemetry.value, justFile = true, destFileName = nameWithExtension)
            "JSON" -> TelemetryExporter.exportToJson(context, list, _selectedTelemetry.value, justFile = true, destFileName = nameWithExtension)
            "PDF" -> TelemetryExporter.exportToPdf(context, list, _selectedTelemetry.value, justFile = true, destFileName = nameWithExtension)
            else -> null
        }
    }

    fun downloadAllSessions() {
        val sessionsList = allSessions.value
        if (sessionsList.isEmpty()) {
            android.widget.Toast.makeText(context, "No completed session files available to download.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        sessionsList.forEach { valSession ->
            saveSessionFile(valSession, isDirectDownload = true)
        }
    }

    fun deleteLog(logId: Long) {
        viewModelScope.launch {
            repository.deleteLogById(logId)
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            repository.clearAllLogs()
            _sessionLogs.value = emptyList()
        }
    }

    // JSON serialize/deserialize utils
    private fun serializeLogsList(logs: List<TelemetryLog>): String {
        val array = JSONArray()
        for (log in logs) {
            val obj = JSONObject()
            obj.put("connectionType", log.connectionType)
            obj.put("snr", log.snr ?: JSONObject.NULL)
            obj.put("sinr", log.sinr ?: JSONObject.NULL)
            obj.put("rsrp", log.rsrp ?: JSONObject.NULL)
            obj.put("rsrq", log.rsrq ?: JSONObject.NULL)
            obj.put("ssRsrp", log.ssRsrp ?: JSONObject.NULL)
            obj.put("ssRsrq", log.ssRsrq ?: JSONObject.NULL)
            obj.put("ssSinr", log.ssSinr ?: JSONObject.NULL)
            obj.put("cqi", log.cqi ?: JSONObject.NULL)
            obj.put("asu", log.asu ?: JSONObject.NULL)
            obj.put("scs", log.scs ?: JSONObject.NULL)
            obj.put("ping", log.ping ?: JSONObject.NULL)
            obj.put("jitter", log.jitter ?: JSONObject.NULL)
            obj.put("medianRtt", log.medianRtt ?: JSONObject.NULL)
            obj.put("rtt95", log.rtt95 ?: JSONObject.NULL)
            obj.put("owd", log.owd ?: JSONObject.NULL)
            obj.put("probedIp", log.probedIp ?: JSONObject.NULL)
            obj.put("throughput", log.throughput ?: JSONObject.NULL)
            obj.put("dlSpeed", log.dlSpeed ?: JSONObject.NULL)
            obj.put("ulSpeed", log.ulSpeed ?: JSONObject.NULL)
            obj.put("batteryLevel", log.batteryLevel ?: JSONObject.NULL)
            obj.put("batteryTemp", log.batteryTemp ?: JSONObject.NULL)
            obj.put("ipAddress", log.ipAddress ?: JSONObject.NULL)
            obj.put("ramTotal", log.ramTotal ?: JSONObject.NULL)
            obj.put("ramUsed", log.ramUsed ?: JSONObject.NULL)
            obj.put("storageTotal", log.storageTotal ?: JSONObject.NULL)
            obj.put("storageUsed", log.storageUsed ?: JSONObject.NULL)
            obj.put("rssi", log.rssi ?: JSONObject.NULL)
            obj.put("networkOperator", log.networkOperator ?: JSONObject.NULL)
            obj.put("ratType", log.ratType ?: JSONObject.NULL)
            obj.put("isSa", log.isSa ?: JSONObject.NULL)
            obj.put("bandNumber", log.bandNumber ?: JSONObject.NULL)
            obj.put("frequency", log.frequency ?: JSONObject.NULL)
            obj.put("bandwidth", log.bandwidth ?: JSONObject.NULL)
            obj.put("bwp", log.bwp ?: JSONObject.NULL)
            obj.put("cpuUtil", log.cpuUtil ?: JSONObject.NULL)
            obj.put("gpuUtil", log.gpuUtil ?: JSONObject.NULL)
            obj.put("timestamp", log.timestamp)
            array.put(obj)
        }
        return array.toString()
    }

    private fun deserializeLogsList(jsonStr: String): List<TelemetryLog> {
        val list = mutableListOf<TelemetryLog>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(TelemetryLog(
                    connectionType = obj.optString("connectionType", "WiFi"),
                    snr = if (obj.isNull("snr")) null else obj.optDouble("snr"),
                    sinr = if (obj.isNull("sinr")) null else obj.optDouble("sinr"),
                    rsrp = if (obj.isNull("rsrp")) null else obj.optDouble("rsrp"),
                    rsrq = if (obj.isNull("rsrq")) null else obj.optDouble("rsrq"),
                    ssRsrp = if (obj.isNull("ssRsrp")) null else obj.optDouble("ssRsrp"),
                    ssRsrq = if (obj.isNull("ssRsrq")) null else obj.optDouble("ssRsrq"),
                    ssSinr = if (obj.isNull("ssSinr")) null else obj.optDouble("ssSinr"),
                    cqi = if (obj.isNull("cqi")) null else obj.optInt("cqi"),
                    asu = if (obj.isNull("asu")) null else obj.optInt("asu"),
                    scs = if (obj.isNull("scs")) null else obj.optString("scs"),
                    ping = if (obj.isNull("ping")) null else obj.optDouble("ping"),
                    jitter = if (obj.isNull("jitter")) null else obj.optDouble("jitter"),
                    medianRtt = if (obj.isNull("medianRtt")) null else obj.optDouble("medianRtt"),
                    rtt95 = if (obj.isNull("rtt95")) null else obj.optDouble("rtt95"),
                    owd = if (obj.isNull("owd")) null else obj.optDouble("owd"),
                    probedIp = if (obj.isNull("probedIp")) null else obj.optString("probedIp"),
                    throughput = if (obj.isNull("throughput")) null else obj.optDouble("throughput"),
                    dlSpeed = if (obj.isNull("dlSpeed")) null else obj.optDouble("dlSpeed"),
                    ulSpeed = if (obj.isNull("ulSpeed")) null else obj.optDouble("ulSpeed"),
                    batteryLevel = if (obj.isNull("batteryLevel")) null else obj.optInt("batteryLevel"),
                    batteryTemp = if (obj.isNull("batteryTemp")) null else obj.optDouble("batteryTemp"),
                    ipAddress = if (obj.isNull("ipAddress")) null else obj.optString("ipAddress"),
                    ramTotal = if (obj.isNull("ramTotal")) null else obj.optLong("ramTotal"),
                    ramUsed = if (obj.isNull("ramUsed")) null else obj.optLong("ramUsed"),
                    storageTotal = if (obj.isNull("storageTotal")) null else obj.optLong("storageTotal"),
                    storageUsed = if (obj.isNull("storageUsed")) null else obj.optLong("storageUsed"),
                    rssi = if (obj.isNull("rssi")) null else obj.optDouble("rssi"),
                    networkOperator = if (obj.isNull("networkOperator")) null else obj.optString("networkOperator"),
                    ratType = if (obj.isNull("ratType")) null else obj.optString("ratType"),
                    isSa = if (obj.isNull("isSa")) null else { if (obj.has("isSa")) obj.optBoolean("isSa") else null },
                    bandNumber = if (obj.isNull("bandNumber")) null else obj.optString("bandNumber"),
                    frequency = if (obj.isNull("frequency")) null else obj.optDouble("frequency"),
                    bandwidth = if (obj.isNull("bandwidth")) null else obj.optDouble("bandwidth"),
                    bwp = if (obj.isNull("bwp")) null else obj.optString("bwp"),
                    cpuUtil = if (obj.isNull("cpuUtil")) null else obj.optDouble("cpuUtil"),
                    gpuUtil = if (obj.isNull("gpuUtil")) null else obj.optDouble("gpuUtil"),
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                ))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    override fun onCleared() {
        super.onCleared()
        monitoringJob?.cancel()
        dbInsertChannel.close()
    }
}

class TelemetryViewModelFactory(
    private val repository: TelemetryRepository,
    private val monitor: TelemetryMonitor,
    private val context: Context
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(TelemetryViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return TelemetryViewModel(repository, monitor, context) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
