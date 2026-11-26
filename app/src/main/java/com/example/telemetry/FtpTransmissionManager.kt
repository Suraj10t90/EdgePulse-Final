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
import java.io.*
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.*
import java.util.regex.Pattern

object FtpTransmissionManager {
    private const val TAG = "FtpTransmissionManager"
    private val scope = CoroutineScope(Dispatchers.IO)
    private var isUploading = false

    private val _ftpLogs = MutableStateFlow<List<String>>(emptyList())
    val ftpLogs: StateFlow<List<String>> = _ftpLogs.asStateFlow()

    private val mutableLogList = mutableListOf<String>()

    fun uploadLatestLogs(context: Context, force: Boolean = false) {
        val prefs = context.getSharedPreferences("edgepulse_prefs", Context.MODE_PRIVATE)
        val isAutoEnabled = prefs.getBoolean("ftp_auto_upload", false)
        
        if (!isAutoEnabled && !force) {
            return
        }

        if (isUploading) {
            Log.d(TAG, "FTP upload already in progress.")
            return
        }

        isUploading = true
        scope.launch {
            try {
                val serverIp = prefs.getString("ftp_server_ip", "YOUR_SERVER_STATIC_IP") ?: "YOUR_SERVER_STATIC_IP"
                val serverPort = prefs.getInt("ftp_server_port", 21)
                val username = prefs.getString("ftp_username", "anonymous") ?: "anonymous"
                val password = prefs.getString("ftp_password", "") ?: ""
                val deviceId = prefs.getString("device_identifier", "Device-EdgePulse") ?: "Device-EdgePulse"
                val hostId = prefs.getString("ftp_host_identifier", "Host-Client") ?: "Host-Client"
                val limit = prefs.getInt("ftp_upload_limit_n", 50)

                if (serverIp == "YOUR_SERVER_STATIC_IP") {
                    addLog("Warning: FTP IP is default placeholder. Configure correct IP in settings.")
                    isUploading = false
                    return@launch
                }

                addLog("FTP: Preparing package for dynamic host '$hostId'")
                
                // Retrieve telemetry
                val recentLogs = TelemetryBuffer.getLatestLogs(limit)
                
                // Build robust custom formatted payload
                val payloadJson = JSONObject().apply {
                    put("device_id", deviceId)
                    put("host_id", hostId)
                    put("transmission_timestamp", System.currentTimeMillis())
                    put("log_count", recentLogs.size)
                    
                    val array = JSONArray()
                    recentLogs.forEach { log ->
                        array.put(serializeLogToJson(log))
                    }
                    put("logs", array)
                }

                val content = payloadJson.toString(2)
                val sanitizedDeviceId = deviceId.replace("[^a-zA-Z0-9]".toRegex(), "_")
                val filename = "telemetry_${sanitizedDeviceId}_logs.json"

                addLog("FTP: Connecting to FTP host: ftp://$serverIp:$serverPort")
                telemetryFtpUpload(
                    server = serverIp,
                    port = serverPort,
                    user = username,
                    pass = password,
                    remoteFileName = filename,
                    fileContent = content
                )
                addLog("FTP: [Automatic ACK] Transmission successful for target host '$hostId'. Remote file updated: $filename")
            } catch (e: Exception) {
                val errorMsg = e.localizedMessage ?: "Unknown error"
                addLog("FTP Error: $errorMsg")
                Log.e(TAG, "FTP Error executing upload", e)
            } finally {
                isUploading = false
            }
        }
    }

    private fun telemetryFtpUpload(
        server: String,
        port: Int,
        user: String,
        pass: String,
        remoteFileName: String,
        fileContent: String
    ) {
        var cmdSocket: Socket? = null
        var dataSocket: Socket? = null
        var reader: BufferedReader? = null
        var writer: BufferedWriter? = null
        
        try {
            cmdSocket = Socket(server, port)
            cmdSocket.soTimeout = 8000
            
            reader = BufferedReader(InputStreamReader(cmdSocket.getInputStream(), "UTF-8"))
            writer = BufferedWriter(OutputStreamWriter(cmdSocket.getOutputStream(), "UTF-8"))

            var response = readLineWithTimeout(reader)
            if (!response.startsWith("220")) {
                throw IOException("Server didn't return 220 greeting. Server: $response")
            }
            addLog("FTP: Server greeting verified.")

            // Send USER
            sendCmd(writer, "USER $user")
            response = readResponseChain(reader)
            if (response.startsWith("331")) {
                // Send PASS
                sendCmd(writer, "PASS $pass")
                response = readResponseChain(reader)
            }
            if (!response.startsWith("230")) {
                throw IOException("Access Denied: $response")
            }
            addLog("FTP: Successfully authenticated.")

            // Send TYPE I for Binary
            sendCmd(writer, "TYPE I")
            response = readResponseChain(reader)
            if (!response.startsWith("200")) {
                throw IOException("Unable to set dynamic binary type: $response")
            }

            // Enter PASV
            sendCmd(writer, "PASV")
            response = readResponseChain(reader)
            if (!response.startsWith("227")) {
                throw IOException("Unable to enter NAT passive mode: $response")
            }

            // Decode passive port
            val passiveTarget = parsePasvParams(response, server)
            addLog("FTP: Decoded Passive Target connection port: ${passiveTarget.first}:${passiveTarget.second}")

            // Connect to passive data connection
            dataSocket = Socket(passiveTarget.first, passiveTarget.second)
            dataSocket.soTimeout = 8000

            // STOR filename
            sendCmd(writer, "STOR $remoteFileName")
            
            // Write stream
            val outStream = BufferedOutputStream(dataSocket.getOutputStream())
            val writerBytes = fileContent.toByteArray(Charsets.UTF_8)
            outStream.write(writerBytes)
            outStream.flush()
            outStream.close()
            dataSocket.close()
            dataSocket = null

            // Verify transfers complete
            response = readResponseChain(reader)
            if (!response.startsWith("125") && !response.startsWith("150")) {
                throw IOException("Server rejected storage session: $response")
            }

            response = readResponseChain(reader)
            if (!response.startsWith("226") && !response.startsWith("250")) {
                throw IOException("Server reporting file storage transfer failed: $response")
            }
            addLog("FTP: Transfer complete. File written of size ${writerBytes.size} bytes.")

            // QUIT
            sendCmd(writer, "QUIT")
            
        } finally {
            try { dataSocket?.close() } catch (e: Exception) {}
            try { writer?.close() } catch (e: Exception) {}
            try { reader?.close() } catch (e: Exception) {}
            try { cmdSocket?.close() } catch (e: Exception) {}
        }
    }

    private fun sendCmd(writer: BufferedWriter, cmd: String) {
        val sanitizedCmd = if (cmd.startsWith("PASS ")) "PASS *****" else cmd
        Log.d(TAG, "> $sanitizedCmd")
        writer.write("$cmd\r\n")
        writer.flush()
    }

    private fun readLineWithTimeout(reader: BufferedReader): String {
        return reader.readLine() ?: throw IOException("End of line encountered prematurely")
    }

    private fun readResponseChain(reader: BufferedReader): String {
        var line = readLineWithTimeout(reader)
        Log.d(TAG, "< $line")
        if (line.length >= 4 && line[3] == '-') {
            val code = line.substring(0, 3)
            val fullResult = StringBuilder(line).append("\n")
            while (true) {
                line = readLineWithTimeout(reader)
                Log.d(TAG, "< $line")
                fullResult.append(line).append("\n")
                if (line.startsWith("$code ")) {
                    break
                }
            }
            return fullResult.toString()
        }
        return line
    }

    private fun parsePasvParams(response: String, originalHost: String): Pair<String, Int> {
        val pattern = Pattern.compile("(\\d{1,3},\\d{1,3},\\d{1,3},\\d{1,3}),(\\d{1,3}),(\\d{1,3})")
        val matcher = pattern.matcher(response)
        if (matcher.find()) {
            val ipStr = matcher.group(1).replace(",", ".")
            val p1 = matcher.group(2).toInt()
            val p2 = matcher.group(3).toInt()
            val port = (p1 shl 8) + p2
            
            // Fallback checking for internal dynamic addresses returned from FTP setups
            val finalIp = if (ipStr.startsWith("10.") || ipStr.startsWith("192.168.") || ipStr.startsWith("172.") || ipStr.startsWith("127.0.")) {
                originalHost
            } else {
                ipStr
            }
            return Pair(finalIp, port)
        }
        throw IOException("Failed parsing PASV feedback parameters.")
    }

    private fun addLog(message: String) {
        synchronized(mutableLogList) {
            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            mutableLogList.add("[$time] $message")
            while (mutableLogList.size > 150) {
                mutableLogList.removeAt(0)
            }
            _ftpLogs.value = ArrayList(mutableLogList)
        }
    }

    fun clearLogs() {
        synchronized(mutableLogList) {
            mutableLogList.clear()
            _ftpLogs.value = emptyList()
        }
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
            put("ping", log.ping ?: JSONObject.NULL)
            put("jitter", log.jitter ?: JSONObject.NULL)
            put("medianRtt", log.medianRtt ?: JSONObject.NULL)
            put("throughput", log.throughput ?: JSONObject.NULL)
            put("dlSpeed", log.dlSpeed ?: JSONObject.NULL)
            put("ulSpeed", log.ulSpeed ?: JSONObject.NULL)
            put("batteryLevel", log.batteryLevel ?: JSONObject.NULL)
            put("batteryTemp", log.batteryTemp ?: JSONObject.NULL)
            put("ipAddress", log.ipAddress ?: JSONObject.NULL)
            put("rssi", log.rssi ?: JSONObject.NULL)
            put("networkOperator", log.networkOperator ?: JSONObject.NULL)
        }
    }
}
