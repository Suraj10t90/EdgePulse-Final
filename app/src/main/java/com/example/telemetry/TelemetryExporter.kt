package com.example.telemetry

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.TelemetryLog
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TelemetryExporter {

    private fun getExportsDir(context: Context): File {
        val dir = File(context.cacheDir, "exports")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val authority = "${context.packageName}.fileprovider"
        val uri: Uri = FileProvider.getUriForFile(context, authority, file)
        
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        
        val chooser = Intent.createChooser(intent, "Download/Share Telemetry Log")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    // Direct download helper to copy a file to the Public Downloads Directory
    fun copyToDownloads(context: Context, sourceFile: File, destName: String): Boolean {
        return try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadsDir.exists()) {
                downloadsDir.mkdirs()
            }
            val destFile = File(downloadsDir, destName)
            FileOutputStream(destFile).use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            Toast.makeText(context, "Saved to Downloads: $destName", Toast.LENGTH_LONG).show()
            true
        } catch (e: Exception) {
            e.printStackTrace()
            // Fallback: Notify user of permission limit
            Toast.makeText(context, "Saved internally (Share sheet triggered as fallback)", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun exportToCsv(context: Context, logs: List<TelemetryLog>, selectedTelemetry: Set<String>, justFile: Boolean = false, destFileName: String = ""): File? {
        if (logs.isEmpty()) return null
        
        val filename = if (destFileName.isNotEmpty()) destFileName else "Telemetry_Report_${System.currentTimeMillis()}.csv"
        val file = File(getExportsDir(context), filename)
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        FileOutputStream(file).use { out ->
            val header = StringBuilder()
            header.append("Timestamp,ConnectionType")
            if (selectedTelemetry.contains("SNR")) header.append(",SNR_dB")
            if (selectedTelemetry.contains("SINR")) header.append(",SINR_dB")
            if (selectedTelemetry.contains("RSRP")) header.append(",RSRP_dBm")
            if (selectedTelemetry.contains("RSRQ")) header.append(",RSRQ_dB")
            if (selectedTelemetry.contains("SS-RSRP")) header.append(",SS_RSRP_dBm")
            if (selectedTelemetry.contains("SS-RSRQ")) header.append(",SS_RSRQ_dB")
            if (selectedTelemetry.contains("RSSI")) header.append(",RSSI_dBm")
            if (selectedTelemetry.contains("Ping")) header.append(",Ping_ms")
            if (selectedTelemetry.contains("Jitter")) header.append(",Jitter_ms")
            if (selectedTelemetry.contains("RTT 95%")) header.append(",RTT_95_ms")
            if (selectedTelemetry.contains("Median RTT")) header.append(",Median_RTT_ms")
            if (selectedTelemetry.contains("OWD")) header.append(",OWD_ms")
            if (selectedTelemetry.contains("SCS")) header.append(",SCS")
            if (selectedTelemetry.contains("Frequency")) header.append(",Frequency_MHz")
            if (selectedTelemetry.contains("Bandwidth")) header.append(",Bandwidth_MHz")
            if (selectedTelemetry.contains("BWP")) header.append(",BWP")
            if (selectedTelemetry.contains("CQI")) header.append(",CQI")
            if (selectedTelemetry.contains("ASU")) header.append(",ASU")
            if (selectedTelemetry.contains("IP Address")) header.append(",IP_Address")
            if (selectedTelemetry.contains("Throughput")) header.append(",Throughput_Mbps")
            if (selectedTelemetry.contains("DL Speed")) header.append(",DL_Speed_Mbps")
            if (selectedTelemetry.contains("UL Speed")) header.append(",UL_Speed_Mbps")
            if (selectedTelemetry.contains("CPU")) header.append(",CPU_Util_Percent")
            if (selectedTelemetry.contains("GPU")) header.append(",GPU_Util_Percent")
            if (selectedTelemetry.contains("Temp")) header.append(",Battery_Temp_C")
            if (selectedTelemetry.contains("RAM")) header.append(",RAM_Used_MB,RAM_Total_MB")
            if (selectedTelemetry.contains("Storage")) header.append(",Storage_Used_MB,Storage_Total_MB")
            if (selectedTelemetry.contains("Battery")) header.append(",Battery_Level_Percent")
            header.append("\n")
            out.write(header.toString().toByteArray())

            for (log in logs) {
                val row = StringBuilder().apply {
                    append(sdf.format(Date(log.timestamp))).append(",")
                    append(log.connectionType)
                    if (selectedTelemetry.contains("SNR")) append(",").append(log.snr ?: "")
                    if (selectedTelemetry.contains("SINR")) append(",").append(log.sinr ?: "")
                    if (selectedTelemetry.contains("RSRP")) append(",").append(log.rsrp ?: "")
                    if (selectedTelemetry.contains("RSRQ")) append(",").append(log.rsrq ?: "")
                    if (selectedTelemetry.contains("SS-RSRP")) append(",").append(log.ssRsrp ?: "")
                    if (selectedTelemetry.contains("SS-RSRQ")) append(",").append(log.ssRsrq ?: "")
                    if (selectedTelemetry.contains("RSSI")) append(",").append(log.rssi ?: "")
                    if (selectedTelemetry.contains("Ping")) append(",").append(log.ping ?: "")
                    if (selectedTelemetry.contains("Jitter")) append(",").append(log.jitter ?: "")
                    if (selectedTelemetry.contains("RTT 95%")) append(",").append(log.rtt95 ?: "")
                    if (selectedTelemetry.contains("Median RTT")) append(",").append(log.medianRtt ?: "")
                    if (selectedTelemetry.contains("OWD")) append(",").append(log.owd ?: "")
                    if (selectedTelemetry.contains("SCS")) append(",").append(log.scs ?: "")
                    if (selectedTelemetry.contains("Frequency")) append(",").append(log.frequency ?: "")
                    if (selectedTelemetry.contains("Bandwidth")) append(",").append(log.bandwidth ?: "")
                    if (selectedTelemetry.contains("BWP")) append(",").append(log.bwp ?: "")
                    if (selectedTelemetry.contains("CQI")) append(",").append(log.cqi ?: "")
                    if (selectedTelemetry.contains("ASU")) append(",").append(log.asu ?: "")
                    if (selectedTelemetry.contains("IP Address")) append(",").append(log.ipAddress ?: "")
                    if (selectedTelemetry.contains("Throughput")) append(",").append(log.throughput ?: "")
                    if (selectedTelemetry.contains("DL Speed")) append(",").append(log.dlSpeed ?: "")
                    if (selectedTelemetry.contains("UL Speed")) append(",").append(log.ulSpeed ?: "")
                    if (selectedTelemetry.contains("CPU")) append(",").append(log.cpuUtil ?: "")
                    if (selectedTelemetry.contains("GPU")) append(",").append(log.gpuUtil ?: "")
                    if (selectedTelemetry.contains("Temp")) append(",").append(log.batteryTemp ?: "")
                    if (selectedTelemetry.contains("RAM")) append(",").append(log.ramUsed ?: "").append(",").append(log.ramTotal ?: "")
                    if (selectedTelemetry.contains("Storage")) append(",").append(log.storageUsed ?: "").append(",").append(log.storageTotal ?: "")
                    if (selectedTelemetry.contains("Battery")) append(",").append(log.batteryLevel ?: "")
                    append("\n")
                }.toString()
                
                out.write(row.toByteArray())
            }
        }

        if (!justFile) {
            shareFile(context, file, "text/csv", "Telemetry CSV Log")
        }
        return file
    }

    fun exportToJson(context: Context, logs: List<TelemetryLog>, selectedTelemetry: Set<String>, justFile: Boolean = false, destFileName: String = ""): File? {
        val filename = if (destFileName.isNotEmpty()) destFileName else "Telemetry_Report_${System.currentTimeMillis()}.json"
        val file = File(getExportsDir(context), filename)
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        FileOutputStream(file).use { out ->
            val sb = StringBuilder()
            sb.append("[\n")
            for (i in logs.indices) {
                val log = logs[i]
                sb.append("  {\n")
                sb.append("    \"id\": ${log.id},\n")
                sb.append("    \"timestamp_raw\": ${log.timestamp},\n")
                sb.append("    \"timestamp_formatted\": \"${sdf.format(Date(log.timestamp))}\",\n")
                sb.append("    \"connectionType\": \"${log.connectionType}\"")

                if (selectedTelemetry.contains("SNR")) sb.append(",\n    \"snr\": ${log.snr ?: "null"}")
                if (selectedTelemetry.contains("SINR")) sb.append(",\n    \"sinr\": ${log.sinr ?: "null"}")
                if (selectedTelemetry.contains("RSRP")) sb.append(",\n    \"rsrp\": ${log.rsrp ?: "null"}")
                if (selectedTelemetry.contains("RSRQ")) sb.append(",\n    \"rsrq\": ${log.rsrq ?: "null"}")
                if (selectedTelemetry.contains("SS-RSRP")) sb.append(",\n    \"ssRsrp\": ${log.ssRsrp ?: "null"}")
                if (selectedTelemetry.contains("SS-RSRQ")) sb.append(",\n    \"ssRsrq\": ${log.ssRsrq ?: "null"}")
                if (selectedTelemetry.contains("RSSI")) sb.append(",\n    \"rssi\": ${log.rssi ?: "null"}")
                if (selectedTelemetry.contains("Ping")) sb.append(",\n    \"ping\": ${log.ping ?: "null"}")
                if (selectedTelemetry.contains("Jitter")) sb.append(",\n    \"jitter\": ${log.jitter ?: "null"}")
                if (selectedTelemetry.contains("RTT 95%")) sb.append(",\n    \"rtt95\": ${log.rtt95 ?: "null"}")
                if (selectedTelemetry.contains("Median RTT")) sb.append(",\n    \"medianRtt\": ${log.medianRtt ?: "null"}")
                if (selectedTelemetry.contains("OWD")) sb.append(",\n    \"owd\": ${log.owd ?: "null"}")
                if (selectedTelemetry.contains("SCS")) sb.append(",\n    \"scs\": ${log.scs?.let { "\"$it\"" } ?: "null"}")
                if (selectedTelemetry.contains("Frequency")) sb.append(",\n    \"frequency\": ${log.frequency ?: "null"}")
                if (selectedTelemetry.contains("Bandwidth")) sb.append(",\n    \"bandwidth\": ${log.bandwidth ?: "null"}")
                if (selectedTelemetry.contains("BWP")) sb.append(",\n    \"bwp\": ${log.bwp?.let { "\"$it\"" } ?: "null"}")
                if (selectedTelemetry.contains("CQI")) sb.append(",\n    \"cqi\": ${log.cqi ?: "null"}")
                if (selectedTelemetry.contains("ASU")) sb.append(",\n    \"asu\": ${log.asu ?: "null"}")
                if (selectedTelemetry.contains("IP Address")) sb.append(",\n    \"ipAddress\": \"${log.ipAddress ?: ""}\"")
                if (selectedTelemetry.contains("Throughput")) sb.append(",\n    \"throughput\": ${log.throughput ?: "null"}")
                if (selectedTelemetry.contains("DL Speed")) sb.append(",\n    \"dlSpeed\": ${log.dlSpeed ?: "null"}")
                if (selectedTelemetry.contains("UL Speed")) sb.append(",\n    \"ulSpeed\": ${log.ulSpeed ?: "null"}")
                if (selectedTelemetry.contains("CPU")) sb.append(",\n    \"cpuUtil\": ${log.cpuUtil ?: "null"}")
                if (selectedTelemetry.contains("GPU")) sb.append(",\n    \"gpuUtil\": ${log.gpuUtil ?: "null"}")
                if (selectedTelemetry.contains("Temp")) sb.append(",\n    \"batteryTemp\": ${log.batteryTemp ?: "null"}")
                if (selectedTelemetry.contains("RAM")) {
                    sb.append(",\n    \"ramUsed\": ${log.ramUsed ?: "null"}")
                    sb.append(",\n    \"ramTotal\": ${log.ramTotal ?: "null"}")
                }
                if (selectedTelemetry.contains("Storage")) {
                    sb.append(",\n    \"storageUsed\": ${log.storageUsed ?: "null"}")
                    sb.append(",\n    \"storageTotal\": ${log.storageTotal ?: "null"}")
                }
                if (selectedTelemetry.contains("Battery")) sb.append(",\n    \"batteryLevel\": ${log.batteryLevel ?: "null"}")

                sb.append("\n  }")
                if (i < logs.size - 1) sb.append(",")
                sb.append("\n")
            }
            sb.append("]")
            
            out.write(sb.toString().toByteArray())
        }

        if (!justFile) {
            shareFile(context, file, "application/json", "Telemetry JSON Log")
        }
        return file
    }

    fun exportToPdf(context: Context, logs: List<TelemetryLog>, selectedTelemetry: Set<String>, justFile: Boolean = false, destFileName: String = ""): File? {
        if (logs.isEmpty()) return null
        
        val filename = if (destFileName.isNotEmpty()) destFileName else "Telemetry_Audit_Report_${System.currentTimeMillis()}.pdf"
        val file = File(getExportsDir(context), filename)
        val pdfDocument = PdfDocument()

        val textPaint = Paint().apply {
            color = Color.BLACK
            textSize = 10f
            isAntiAlias = true
        }
        val headerPaint = Paint().apply {
            color = Color.rgb(30, 41, 59)
            textSize = 18f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val subheaderPaint = Paint().apply {
            color = Color.rgb(71, 85, 105)
            textSize = 12f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val tableHeadPaint = Paint().apply {
            color = Color.WHITE
            textSize = 9f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val tableCellPaint = Paint().apply {
            color = Color.rgb(51, 65, 85)
            textSize = 8.5f
            isAntiAlias = true
        }
        val linePaint = Paint().apply {
            color = Color.rgb(203, 213, 225)
            strokeWidth = 1f
        }
        val cardBgPaint = Paint().apply {
            color = Color.rgb(248, 250, 252)
            style = Paint.Style.FILL
        }
        val activeRowPaint = Paint().apply {
            color = Color.rgb(241, 245, 249)
            style = Paint.Style.FILL
        }

        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val dateString = sdf.format(Date())

        val pingList = logs.mapNotNull { it.ping }
        val snrList = logs.mapNotNull { it.snr }
        val rsrpList = logs.mapNotNull { it.rsrp }
        val maxDl = logs.mapNotNull { log -> log.dlSpeed }.maxOrNull() ?: 0.0
        val maxUl = logs.mapNotNull { log -> log.ulSpeed }.maxOrNull() ?: 0.0
        val maxThroughput = logs.mapNotNull { log -> log.throughput ?: ((log.dlSpeed ?: 0.0) + (log.ulSpeed ?: 0.0)).takeIf { it > 0.0 } }.maxOrNull() ?: (maxDl + maxUl)

        var pageNum = 1
        var pageInfo = PdfDocument.PageInfo.Builder(595, 842, pageNum).create()
        var page = pdfDocument.startPage(pageInfo)
        var canvas = page.canvas

        val bannerPaint = Paint().apply {
            color = Color.rgb(15, 23, 42)
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, 0f, 595f, 95f, bannerPaint)

        val brandPaint = Paint().apply {
            color = Color.rgb(139, 92, 246) // Lavender Theme Accent
            textSize = 24f
            isFakeBoldText = true
            isAntiAlias = true
        }
        canvas.drawText("EDGEPULSE TELEMETRY AUDIT", 40f, 45f, brandPaint)
        
        textPaint.color = Color.WHITE
        textPaint.textSize = 9.5f
        canvas.drawText("Generated on: $dateString", 40f, 65f, textPaint)
        canvas.drawText("Audit Samples: ${logs.size} | Filter Active: ${selectedTelemetry.size} metrics", 40f, 80f, textPaint)

        textPaint.color = Color.BLACK
        canvas.drawText("SYSTEM PERFORMANCE OVERVIEW", 40f, 130f, subheaderPaint)
        canvas.drawLine(40f, 135f, 555f, 135f, linePaint)

        // Latency Card
        canvas.drawRect(40f, 150f, 195f, 220f, cardBgPaint)
        canvas.drawRect(40f, 150f, 195f, 220f, Paint().apply { color = Color.rgb(139, 92, 246); style = Paint.Style.STROKE; strokeWidth = 1.5f })
        textPaint.color = Color.rgb(100, 116, 139)
        textPaint.textSize = 10f
        canvas.drawText("Avg Ping Latency", 50f, 170f, textPaint)
        textPaint.textSize = 18f
        textPaint.color = Color.rgb(15, 23, 42)
        textPaint.isFakeBoldText = true
        val showPing = selectedTelemetry.contains("Ping")
        canvas.drawText(if (showPing && pingList.isNotEmpty()) String.format(Locale.US, "%.1f ms", pingList.average()) else "NULL", 50f, 195f, textPaint)

        // Signal Quality Card
        canvas.drawRect(215f, 150f, 370f, 220f, cardBgPaint)
        canvas.drawRect(215f, 150f, 370f, 220f, Paint().apply { color = Color.rgb(139, 92, 246); style = Paint.Style.STROKE; strokeWidth = 1.5f })
        textPaint.color = Color.rgb(100, 116, 139)
        textPaint.textSize = 10f
        textPaint.isFakeBoldText = false
        canvas.drawText("Avg SNR | RSRP", 225f, 170f, textPaint)
        textPaint.textSize = 15f
        textPaint.color = Color.rgb(15, 23, 42)
        textPaint.isFakeBoldText = true
        val showSnr = selectedTelemetry.contains("SNR")
        val showRsrp = selectedTelemetry.contains("RSRP")
        val snrS = if (showSnr && snrList.isNotEmpty()) String.format(Locale.US, "%.1f dB", snrList.average()) else "NULL"
        val rsrpS = if (showRsrp && rsrpList.isNotEmpty()) String.format(Locale.US, "%.0f dBm", rsrpList.average()) else "NULL"
        canvas.drawText("$snrS | $rsrpS", 225f, 195f, textPaint)

        // Throughput limits Card
        canvas.drawRect(390f, 150f, 545f, 220f, cardBgPaint)
        canvas.drawRect(390f, 150f, 545f, 220f, Paint().apply { color = Color.rgb(139, 92, 246); style = Paint.Style.STROKE; strokeWidth = 1.5f })
        textPaint.color = Color.rgb(100, 116, 139)
        textPaint.textSize = 10f
        textPaint.isFakeBoldText = false
        canvas.drawText("Peak Throughput", 400f, 170f, textPaint)
        textPaint.textSize = 13f
        textPaint.color = Color.rgb(15, 23, 42)
        textPaint.isFakeBoldText = true
        val showThroughput = selectedTelemetry.contains("Throughput")
        val showDl = selectedTelemetry.contains("DL Speed")
        val showUl = selectedTelemetry.contains("UL Speed")
        val tpS = if (showThroughput) String.format(Locale.US, "%.1f", maxThroughput) else "--"
        val dlS = if (showDl) String.format(Locale.US, "%.1f", maxDl) else "--"
        val ulS = if (showUl) String.format(Locale.US, "%.1f", maxUl) else "--"
        canvas.drawText("$tpS Mbps ($dlS↓ $ulS↑)", 400f, 195f, textPaint)

        // Environment Details
        canvas.drawText("HARDWARE & OPERATIONS SIGNALS", 40f, 260f, subheaderPaint)
        canvas.drawLine(40f, 265f, 555f, 265f, linePaint)

        val lastLog = logs.first()
        canvas.drawRect(40f, 280f, 545f, 380f, cardBgPaint)
        
        textPaint.isFakeBoldText = false
        textPaint.textSize = 11f
        textPaint.color = Color.rgb(51, 65, 85)
        
        canvas.drawText("Host Address node IP:", 60f, 305f, textPaint)
        canvas.drawText("Carrier Operator Network:", 60f, 325f, textPaint)
        canvas.drawText("Active RAT / Mode Service:", 60f, 345f, textPaint)
        canvas.drawText("System CPU & GPU Load:", 60f, 365f, textPaint)

        textPaint.isFakeBoldText = true
        textPaint.color = Color.rgb(15, 23, 42)
        
        val showIp = selectedTelemetry.contains("IP Address")
        val showOp = selectedTelemetry.contains("IP Address") // Network Operator/IP group
        val showBattery = selectedTelemetry.contains("Battery")
        val showCpu = selectedTelemetry.contains("CPU")
        val showGpu = selectedTelemetry.contains("GPU")

        val ipDisplay = if (showIp) (lastLog.ipAddress ?: "127.0.0.1") else "--"
        val opDisplay = (lastLog.networkOperator ?: "Quantum Cell")
        val ratDisplay = "${lastLog.ratType ?: lastLog.connectionType} (${if (lastLog.isSa == true) "SA" else "NSA"}) • Band ${lastLog.bandNumber ?: "--"}"
        val cpuGpuDisplay = if (showCpu && showGpu) "${lastLog.cpuUtil ?: "--"}% CPU | ${lastLog.gpuUtil ?: "--"}% GPU" else "--"

        canvas.drawText(ipDisplay, 250f, 305f, textPaint)
        canvas.drawText(opDisplay, 250f, 325f, textPaint)
        canvas.drawText(ratDisplay, 250f, 345f, textPaint)
        canvas.drawText(cpuGpuDisplay, 250f, 365f, textPaint)

        canvas.drawText("SAMPLE DATA JOURNAL", 40f, 420f, subheaderPaint)
        canvas.drawLine(40f, 425f, 555f, 425f, linePaint)

        val thBgPaint = Paint().apply {
            color = Color.rgb(30, 41, 59)
            style = Paint.Style.FILL
        }
        canvas.drawRect(40f, 440f, 545f, 460f, thBgPaint)

        canvas.drawText("Timestamp", 45f, 453f, tableHeadPaint)
        canvas.drawText("RAT", 160f, 453f, tableHeadPaint)
        canvas.drawText("RSRP (dBm)", 210f, 453f, tableHeadPaint)
        canvas.drawText("SNR (dB)", 280f, 453f, tableHeadPaint)
        canvas.drawText("Ping (ms)", 340f, 453f, tableHeadPaint)
        canvas.drawText("Freq (MHz)", 410f, 453f, tableHeadPaint)
        canvas.drawText("Bandwidth", 480f, 453f, tableHeadPaint)

        var index = 0
        var yPos = 475f
        val sdfShort = SimpleDateFormat("MM-dd HH:mm:ss.S", Locale.US)

        while (index < logs.size && yPos < 800f) {
            val log = logs[index]
            
            if (index % 2 == 1) {
                canvas.drawRect(40f, yPos - 11f, 545f, yPos + 4f, activeRowPaint)
            }

            canvas.drawText(sdfShort.format(Date(log.timestamp)), 45f, yPos, tableCellPaint)
            canvas.drawText(log.ratType ?: log.connectionType, 160f, yPos, tableCellPaint)
            
            val rsrpVal = if (selectedTelemetry.contains("RSRP")) (log.rsrp?.let { String.format(Locale.US, "%.0f", it) } ?: "NULL") else "--"
            val snrVal = if (selectedTelemetry.contains("SNR")) (log.snr?.let { String.format(Locale.US, "%.1f", it) } ?: "NULL") else "--"
            val pingVal = if (selectedTelemetry.contains("Ping")) (log.ping?.let { String.format(Locale.US, "%.1f", it) } ?: "NULL") else "--"
            val freqVal = if (selectedTelemetry.contains("Frequency")) (log.frequency?.let { String.format(Locale.US, "%.1f", it) } ?: "NULL") else "--"
            val bwVal = if (selectedTelemetry.contains("Bandwidth")) (log.bandwidth?.let { String.format(Locale.US, "%.0f MHz", it) } ?: "NULL") else "--"

            canvas.drawText(rsrpVal, 210f, yPos, tableCellPaint)
            canvas.drawText(snrVal, 280f, yPos, tableCellPaint)
            canvas.drawText(pingVal, 340f, yPos, tableCellPaint)
            canvas.drawText(freqVal, 410f, yPos, tableCellPaint)
            canvas.drawText(bwVal, 480f, yPos, tableCellPaint)
            
            canvas.drawLine(40f, yPos + 4f, 545f, yPos + 4f, Paint().apply { color = Color.rgb(241, 245, 249); strokeWidth = 0.5f })

            yPos += 18f
            index++
        }

        val footerPaint = Paint().apply {
            color = Color.rgb(148, 163, 184)
            textSize = 8f
            isAntiAlias = true
        }
        canvas.drawText("Page 1 | EdgePulse Core Diagnostic Node Output", 40f, 825f, footerPaint)
        pdfDocument.finishPage(page)

        // Detail pages
        while (index < logs.size) {
            pageNum++
            pageInfo = PdfDocument.PageInfo.Builder(595, 842, pageNum).create()
            page = pdfDocument.startPage(pageInfo)
            canvas = page.canvas

            canvas.drawRect(0f, 0f, 595f, 15f, bannerPaint)

            canvas.drawText("TELEMETRY DETAIL LOGS (CONTINUED)", 40f, 40f, subheaderPaint)
            canvas.drawLine(40f, 45f, 555f, 45f, linePaint)

            canvas.drawRect(40f, 55f, 545f, 75f, thBgPaint)
            canvas.drawText("Timestamp", 45f, 68f, tableHeadPaint)
            canvas.drawText("RAT", 160f, 68f, tableHeadPaint)
            canvas.drawText("RSRP (dBm)", 210f, 68f, tableHeadPaint)
            canvas.drawText("SNR (dB)", 280f, 68f, tableHeadPaint)
            canvas.drawText("Ping (ms)", 340f, 68f, tableHeadPaint)
            canvas.drawText("Freq (MHz)", 410f, 68f, tableHeadPaint)
            canvas.drawText("Bandwidth", 480f, 68f, tableHeadPaint)

            yPos = 90f
            while (index < logs.size && yPos < 800f) {
                val log = logs[index]
                
                if (index % 2 == 1) {
                    canvas.drawRect(40f, yPos - 11f, 545f, yPos + 4f, activeRowPaint)
                }

                canvas.drawText(sdfShort.format(Date(log.timestamp)), 45f, yPos, tableCellPaint)
                canvas.drawText(log.ratType ?: log.connectionType, 160f, yPos, tableCellPaint)
                
                val rsrpVal = if (selectedTelemetry.contains("RSRP")) (log.rsrp?.let { String.format(Locale.US, "%.0f", it) } ?: "NULL") else "--"
                val snrVal = if (selectedTelemetry.contains("SNR")) (log.snr?.let { String.format(Locale.US, "%.1f", it) } ?: "NULL") else "--"
                val pingVal = if (selectedTelemetry.contains("Ping")) (log.ping?.let { String.format(Locale.US, "%.1f", it) } ?: "NULL") else "--"
                val freqVal = if (selectedTelemetry.contains("Frequency")) (log.frequency?.let { String.format(Locale.US, "%.1f", it) } ?: "NULL") else "--"
                val bwVal = if (selectedTelemetry.contains("Bandwidth")) (log.bandwidth?.let { String.format(Locale.US, "%.0f MHz", it) } ?: "NULL") else "--"

                canvas.drawText(rsrpVal, 210f, yPos, tableCellPaint)
                canvas.drawText(snrVal, 280f, yPos, tableCellPaint)
                canvas.drawText(pingVal, 340f, yPos, tableCellPaint)
                canvas.drawText(freqVal, 410f, yPos, tableCellPaint)
                canvas.drawText(bwVal, 480f, yPos, tableCellPaint)
                
                canvas.drawLine(40f, yPos + 4f, 545f, yPos + 4f, Paint().apply { color = Color.rgb(241, 245, 249); strokeWidth = 0.5f })

                yPos += 18f
                index++
            }

            canvas.drawText("Page $pageNum | EdgePulse Core Diagnostic Node Output", 40f, 825f, footerPaint)
            pdfDocument.finishPage(page)
        }

        FileOutputStream(file).use { pdfOut ->
            pdfDocument.writeTo(pdfOut)
        }
        pdfDocument.close()

        if (!justFile) {
            shareFile(context, file, "application/pdf", "Telemetry PDF Audit Log")
        }
        return file
    }
}
