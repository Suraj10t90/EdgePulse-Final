package com.example.telemetry

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.telephony.*
import androidx.core.content.ContextCompat
import com.example.data.TelemetryLog
import android.net.Network
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Locale
import kotlin.math.abs

data class LiveTelemetryState(
    val current: TelemetryLog,
    val isSimulatedCellular: Boolean = false,
    val isInternetReachable: Boolean
)

class TelemetryMonitor(private val context: Context) {

    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val prefs = context.getSharedPreferences("edgepulse_prefs", Context.MODE_PRIVATE)

    // Thread-safety locks for concurrent telemetry sampling
    private val speedLock = Any()
    private val cpuLock = Any()
    private val saLock = Any()

    // Speed tracking state
    private var lastRxBytes = TrafficStats.getTotalRxBytes()
    private var lastTxBytes = TrafficStats.getTotalTxBytes()
    private var lastSpeedTime = System.currentTimeMillis()

    // 5G SA/NSA Stable Detection State Checks
    private var stableIsSa: Boolean? = null
    private var consecutiveIsSaCount = 0
    private var lastDetectedIsSa: Boolean? = null

    // Real CPU utilization tracking
    private var lastCpuTotal: Long = 0
    private var lastCpuIdle: Long = 0

    // Ping tracking state
    private val rttHistory = mutableListOf<Double>()
    private val maxHistorySize = 30

    fun clearLatencyHistory() {
        synchronized(rttHistory) {
            rttHistory.clear()
        }
    }

    fun setLatencyTarget(ip: String, port: Int, timeoutMs: Int = 1000, probeMode: String = "TCP_SYN") {
        val cleanIp = ip.trim().ifBlank { "1.1.1.1" }
        val cleanPort = port.coerceIn(1, 65535)
        val cleanTimeout = timeoutMs.coerceIn(100, 10000)
        prefs.edit()
            .putString("latency_target_ip", cleanIp)
            .putInt("latency_target_port", cleanPort)
            .putInt("latency_timeout_ms", cleanTimeout)
            .putString("latency_probe_mode", probeMode)
            .apply()
        clearLatencyHistory()
    }

    fun startMonitoring(intervalMs: Long = 2000): Flow<LiveTelemetryState> = channelFlow {
        val safeIntervalMs = intervalMs.coerceAtLeast(100L)
        val pendingSamples = Channel<Deferred<LiveTelemetryState>>(capacity = 4)

        val tickerJob = launch(Dispatchers.IO) {
            var nextTickNs = System.nanoTime()
            while (isActive) {
                val sampleDeferred = async(Dispatchers.IO) {
                    gatherTelemetry()
                }
                val sent = pendingSamples.trySend(sampleDeferred)
                if (!sent.isSuccess) {
                    sampleDeferred.cancel()
                }

                nextTickNs += safeIntervalMs * 1_000_000L
                val remainingMs = (nextTickNs - System.nanoTime()) / 1_000_000L
                if (remainingMs > 0L) {
                    delay(remainingMs)
                } else if (-remainingMs > safeIntervalMs) {
                    nextTickNs = System.nanoTime()
                }
            }
        }

        try {
            for (deferred in pendingSamples) {
                val reading = deferred.await()
                send(reading)
            }
        } finally {
            tickerJob.cancel()
            pendingSamples.close()
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun gatherTelemetry(): LiveTelemetryState = coroutineScope {
        // 1. Connection Type
        val connectionType = getConnectionType()

        // 2. Run independent hardware/network telemetry queries concurrently
        val signalDeferred = async { runCatching { getRealCellularSignal() }.getOrNull() }
        val latencyDeferred = async { measureLatencyMetrics() }
        val cpuDeferred = async { getRealCpuUtilization() }
        val ipDeferred = async { getIPAddress() }

        // 3. Network speed & system stats
        val speed = measureRxTxSpeed()
        val (batteryLevel, batteryTemp) = getBatteryStats()

        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val ramTotal = memInfo.totalMem / (1024 * 1024)
        val ramUsed = (memInfo.totalMem - memInfo.availMem) / (1024 * 1024)

        val statFs = StatFs(Environment.getDataDirectory().path)
        val storageTotal = (statFs.blockCountLong * statFs.blockSizeLong) / (1024 * 1024)
        val storageUsed = ((statFs.blockCountLong - statFs.availableBlocksLong) * statFs.blockSizeLong) / (1024 * 1024)

        val finalSignal = signalDeferred.await()
        val latencyInfo = latencyDeferred.await()
        val cpuUtil = cpuDeferred.await()
        val ipAddress = ipDeferred.await()
        val gpuUtil: Double? = null

        val is5G = connectionType == "5G" || connectionType == "5G NR"
        val is4G = connectionType == "4G/LTE" || connectionType == "4G"
        val isWifi = connectionType == "WiFi"
        val isEthernet = connectionType == "Ethernet"
        val isTethering = connectionType == "USB Tethering"

        val opName = when {
            isWifi -> getWifiSsid()
            isEthernet -> "Ethernet Link"
            isTethering -> "USB Tethering"
            else -> {
                val systemOp = telephonyManager.networkOperatorName
                if (!systemOp.isNullOrBlank() && systemOp != "Android" && systemOp != "No service") systemOp else null
            }
        }

        val rat = when {
            is5G -> "5G NR"
            is4G -> "4G LTE"
            isWifi -> "WiFi"
            isEthernet -> "Ethernet"
            isTethering -> "Tethering"
            else -> connectionType.takeIf { it != "None" }
        }

        val rawIsSa = finalSignal?.isSa
        val ssSa = synchronized(saLock) {
            if (is5G) {
                if (rawIsSa != lastDetectedIsSa) {
                    lastDetectedIsSa = rawIsSa
                    consecutiveIsSaCount = 1
                } else {
                    consecutiveIsSaCount++
                }
                if (consecutiveIsSaCount >= 3) {
                    stableIsSa = rawIsSa
                }
                stableIsSa ?: rawIsSa
            } else {
                stableIsSa = null
                lastDetectedIsSa = null
                consecutiveIsSaCount = 0
                null
            }
        }

        val bNum = when {
            isWifi -> getWifiDetails()
            isEthernet || isTethering -> {
                val activeNetwork = connectivityManager.activeNetwork
                val linkProperties = connectivityManager.getLinkProperties(activeNetwork)
                val interfaceName = linkProperties?.interfaceName ?: "N/A"
                "Interface: $interfaceName"
            }
            else -> finalSignal?.band
        }

        val freq = if (isWifi) {
            getWifiFrequency()
        } else {
            finalSignal?.frequencyMhz
        }

        val bWidth = if (isWifi) {
            null
        } else {
            finalSignal?.bandwidthMhz
        }

        val bwpVal: String? = null
        val rssiVal = getRealRssi(finalSignal, isWifi)

        val log = TelemetryLog(
            connectionType = connectionType,
            snr = finalSignal?.snr,
            sinr = finalSignal?.sinr,
            rsrp = finalSignal?.rsrp,
            rsrq = finalSignal?.rsrq,
            ssRsrp = finalSignal?.ssRsrp,
            ssRsrq = finalSignal?.ssRsrq,
            ssSinr = finalSignal?.ssSinr,
            cqi = finalSignal?.cqi,
            asu = finalSignal?.asu,
            scs = finalSignal?.scs,
            ping = latencyInfo.ping,
            jitter = latencyInfo.jitter,
            medianRtt = latencyInfo.medianRtt,
            rtt95 = latencyInfo.rtt95,
            owd = latencyInfo.owd,
            probedIp = latencyInfo.probedIp,
            dlSpeed = speed.dlSpeed,
            ulSpeed = speed.ulSpeed,
            throughput = speed.throughput,
            batteryLevel = batteryLevel,
            batteryTemp = batteryTemp,
            ipAddress = ipAddress,
            ramTotal = ramTotal,
            ramUsed = ramUsed,
            storageTotal = storageTotal,
            storageUsed = storageUsed,
            rssi = rssiVal,
            networkOperator = opName,
            ratType = rat,
            isSa = ssSa,
            bandNumber = bNum,
            frequency = freq,
            bandwidth = bWidth,
            bwp = bwpVal,
            cpuUtil = cpuUtil,
            gpuUtil = gpuUtil
        )

        LiveTelemetryState(
            current = log,
            isSimulatedCellular = false,
            isInternetReachable = latencyInfo.isReachable
        )
    }

    private fun getConnectionType(): String {
        val activeNetwork = connectivityManager.activeNetwork ?: return "None"
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return "None"
        
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                // Return descriptive cell type if possible
                getNetworkTypeString()
            }
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> {
                val linkProperties = connectivityManager.getLinkProperties(activeNetwork)
                val interfaceName = linkProperties?.interfaceName?.lowercase(Locale.US) ?: ""
                if (interfaceName.contains("rndis") || interfaceName.contains("usb")) {
                    "USB Tethering"
                } else {
                    "Ethernet"
                }
            }
            else -> "Unknown"
        }
    }

    private fun getNetworkTypeString(): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return "Cellular"
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            telephonyManager.dataNetworkType
        } else {
            telephonyManager.networkType
        }
        return when (type) {
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_IDEN -> "2G"
            
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_EHRPD,
            TelephonyManager.NETWORK_TYPE_HSPAP -> "3G"
            
            TelephonyManager.NETWORK_TYPE_LTE -> "4G/LTE"
            
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            else -> "Cellular"
        }
    }

    private data class SignalData(
        val snr: Double?,
        val sinr: Double?,
        val rsrp: Double?,
        val rsrq: Double?,
        val ssRsrp: Double?,
        val ssRsrq: Double?,
        val ssSinr: Double?,
        val cqi: Int?,
        val asu: Int?,
        val scs: String?,
        val isSa: Boolean? = null,
        val rssi: Double? = null,
        val band: String? = null,
        val frequencyMhz: Double? = null,
        val bandwidthMhz: Double? = null
    )

    private fun getRealCellularSignal(): SignalData? {
        val fineLocationPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val phoneStatePermission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

        if (!fineLocationPermission && !phoneStatePermission) {
            return null
        }

        val cellInfos = telephonyManager.allCellInfo ?: return null
        
        for (info in cellInfos) {
            if (info.isRegistered) {
                if (info is CellInfoLte) {
                    val lte = info.cellSignalStrength
                    val identity = info.cellIdentity as CellIdentityLte

                    // Range-validated LTE radio metrics; strictly null if unmeasured or invalid
                    val rsrpVal = lte.rsrp.toDouble().takeIf {
                        it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -140.0..-40.0
                    }
                    val rsrqVal = lte.rsrq.toDouble().takeIf {
                        it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -30.0..0.0
                    }
                    val snrVal = lte.rssnr.toDouble().takeIf {
                        it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -25.0..40.0
                    }
                    val cqiVal = lte.cqi.takeIf {
                        it != CellInfo.UNAVAILABLE && it != Integer.MAX_VALUE && it in 1..15
                    }
                    val asuVal = lte.asuLevel.takeIf {
                        it != CellInfo.UNAVAILABLE && it != Integer.MAX_VALUE && it in 0..97
                    }
                    val rssiVal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        lte.rssi.toDouble().takeIf {
                            it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -120.0..-30.0
                        }
                    } else {
                        lte.dbm.toDouble().takeIf {
                            it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -120.0..-30.0
                        }
                    }

                    val bandVal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && identity.bands.isNotEmpty()) {
                        "B${identity.bands[0]}"
                    } else null

                    val bwVal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        identity.bandwidth.takeIf { it != CellInfo.UNAVAILABLE && it > 0 }?.let { it / 1000.0 }
                    } else null

                    val earfcn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        identity.earfcn.takeIf { it != CellInfo.UNAVAILABLE && it > 0 }
                    } else null
                    val freqVal = earfcn?.let { convertEarfcnToFrequency(it) }
                    
                    return SignalData(
                        snr = snrVal,
                        sinr = snrVal, // Use Rssnr as LTE SINR representation
                        rsrp = rsrpVal,
                        rsrq = rsrqVal,
                        ssRsrp = null,
                        ssRsrq = null,
                        ssSinr = null,
                        cqi = cqiVal,
                        asu = asuVal,
                        scs = "15 kHz", // Standard LTE Subcarrier spacing
                        isSa = false,
                        rssi = rssiVal,
                        band = bandVal,
                        frequencyMhz = freqVal,
                        bandwidthMhz = bwVal
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info is CellInfoNr) {
                    val nr = info.cellSignalStrength as CellSignalStrengthNr
                    val identity = info.cellIdentity as CellIdentityNr
                    
                    // Range-validated NR radio metrics; strictly null if unmeasured or invalid
                    val ssRsrpVal = nr.ssRsrp.toDouble().takeIf {
                        it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -140.0..-40.0
                    }
                    val ssRsrqVal = nr.ssRsrq.toDouble().takeIf {
                        it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -43.0..0.0
                    }
                    val ssSinrVal = nr.ssSinr.toDouble().takeIf {
                        it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -25.0..40.0
                    }
                    val asuVal = nr.asuLevel.takeIf {
                        it != CellInfo.UNAVAILABLE && it != Integer.MAX_VALUE && it in 0..97
                    }
                    val rssiVal = nr.dbm.toDouble().takeIf {
                        it != CellInfo.UNAVAILABLE.toDouble() && it != Integer.MAX_VALUE.toDouble() && it in -140.0..-30.0
                    }
                    
                    val bandVal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && identity.bands.isNotEmpty()) {
                        "n${identity.bands[0]}"
                    } else null

                    val nrarfcn = identity.nrarfcn.takeIf { it != CellInfo.UNAVAILABLE && it > 0 }
                    val freqVal = nrarfcn?.let { convertNrarfcnToFrequency(it) }

                    val scsVal = if (bandVal != null) "30 kHz ($bandVal)" else "30 kHz"

                    return SignalData(
                        snr = ssSinrVal,
                        sinr = ssSinrVal,
                        rsrp = ssRsrpVal,
                        rsrq = ssRsrqVal,
                        ssRsrp = ssRsrpVal,
                        ssRsrq = ssRsrqVal,
                        ssSinr = ssSinrVal,
                        cqi = null,
                        asu = asuVal,
                        scs = scsVal,
                        isSa = true,
                        rssi = rssiVal,
                        band = bandVal,
                        frequencyMhz = freqVal,
                        bandwidthMhz = null
                    )
                }
            }
        }
        return null
    }

    private fun getRealRssi(signalInfo: SignalData?, isWifi: Boolean): Double? {
        if (isWifi) {
            return try {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                val wifiInfo = wifiManager?.connectionInfo
                val rssi = wifiInfo?.rssi
                if (rssi != null && rssi != -127 && rssi in -100..-10) rssi.toDouble() else null
            } catch (e: Exception) {
                null
            }
        }
        return signalInfo?.rssi
    }

    private fun convertEarfcnToFrequency(earfcn: Int): Double? {
        return when (earfcn) {
            in 0..599 -> 2110.0 + 0.1 * (earfcn - 0) // Band 1
            in 600..1199 -> 1930.0 + 0.1 * (earfcn - 600) // Band 2
            in 1200..1949 -> 1805.0 + 0.1 * (earfcn - 1200) // Band 3
            in 1950..2399 -> 2110.0 + 0.1 * (earfcn - 1950) // Band 4
            in 2400..2649 -> 869.0 + 0.1 * (earfcn - 2400) // Band 5
            in 2750..3449 -> 2620.0 + 0.1 * (earfcn - 2750) // Band 7
            in 3450..3799 -> 925.0 + 0.1 * (earfcn - 3450) // Band 8
            in 6000..6599 -> 791.0 + 0.1 * (earfcn - 6000) // Band 20
            in 9210..9659 -> 758.0 + 0.1 * (earfcn - 9210) // Band 28
            in 38650..39649 -> 2300.0 + 0.1 * (earfcn - 38650) // Band 40
            in 39650..41589 -> 2496.0 + 0.1 * (earfcn - 39650) // Band 41
            else -> null
        }
    }

    private fun convertNrarfcnToFrequency(nrarfcn: Int): Double? {
        return when {
            nrarfcn in 0..599999 -> nrarfcn * 0.005
            nrarfcn in 600000..2016666 -> 3000.0 + 0.015 * (nrarfcn - 600000)
            nrarfcn in 2016667..3279165 -> 24250.08 + 0.06 * (nrarfcn - 2016667)
            else -> null
        }
    }

    private fun getRealCpuUtilization(): Double? = synchronized(cpuLock) {
        return try {
            val reader = java.io.RandomAccessFile("/proc/stat", "r")
            val load = reader.readLine()
            reader.close()
            val toks = load.split("\\s+".toRegex())
            if (toks.size >= 5) {
                val user = toks[1].toLong()
                val nice = toks[2].toLong()
                val system = toks[3].toLong()
                val idle = toks[4].toLong()
                val iowait = if (toks.size > 5) toks[5].toLong() else 0L
                val total = user + nice + system + idle + iowait
                if (lastCpuTotal > 0 && total > lastCpuTotal) {
                    val totalDiff = total - lastCpuTotal
                    val idleDiff = idle - lastCpuIdle
                    val usage = 100.0 * (totalDiff - idleDiff) / totalDiff.toDouble()
                    lastCpuTotal = total
                    lastCpuIdle = idle
                    String.format(Locale.US, "%.1f", usage.coerceIn(0.0, 100.0)).toDoubleOrNull()
                } else {
                    lastCpuTotal = total
                    lastCpuIdle = idle
                    null
                }
            } else null
        } catch (e: Exception) {
            null
        }
    }

    private data class SpeedData(val dlSpeed: Double, val ulSpeed: Double, val throughput: Double)

    private fun measureRxTxSpeed(): SpeedData = synchronized(speedLock) {
        val now = System.currentTimeMillis()
        val currentRx = TrafficStats.getTotalRxBytes()
        val currentTx = TrafficStats.getTotalTxBytes()

        val timeDelta = now - lastSpeedTime
        if (timeDelta <= 0) return SpeedData(0.0, 0.0, 0.0)

        if (currentRx == TrafficStats.UNSUPPORTED.toLong() || currentTx == TrafficStats.UNSUPPORTED.toLong()) {
            val activeNetwork = connectivityManager.activeNetwork
            val capabilities = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
            val dlEst = ((capabilities?.linkDownstreamBandwidthKbps ?: 0) / 1000.0).coerceAtLeast(0.0)
            val ulEst = ((capabilities?.linkUpstreamBandwidthKbps ?: 0) / 1000.0).coerceAtLeast(0.0)
            val tpEst = dlEst + ulEst
            return SpeedData(
                dlSpeed = String.format(java.util.Locale.US, "%.2f", dlEst).toDoubleOrNull() ?: dlEst,
                ulSpeed = String.format(java.util.Locale.US, "%.2f", ulEst).toDoubleOrNull() ?: ulEst,
                throughput = String.format(java.util.Locale.US, "%.2f", tpEst).toDoubleOrNull() ?: tpEst
            )
        }

        val rxDelta = if (lastRxBytes >= 0) currentRx - lastRxBytes else 0L
        val txDelta = if (lastTxBytes >= 0) currentTx - lastTxBytes else 0L

        lastRxBytes = currentRx
        lastTxBytes = currentTx
        lastSpeedTime = now

        if (rxDelta < 0 || txDelta < 0) return SpeedData(0.0, 0.0, 0.0)

        val dlMbps = (rxDelta * 8.0) / (timeDelta * 1000.0)
        val ulMbps = (txDelta * 8.0) / (timeDelta * 1000.0)
        val totalMbps = ((rxDelta + txDelta) * 8.0) / (timeDelta * 1000.0)

        val dlFormatted = String.format(java.util.Locale.US, "%.2f", dlMbps).toDoubleOrNull() ?: 0.0
        val ulFormatted = String.format(java.util.Locale.US, "%.2f", ulMbps).toDoubleOrNull() ?: 0.0
        val throughputFormatted = String.format(java.util.Locale.US, "%.2f", totalMbps).toDoubleOrNull() ?: (dlFormatted + ulFormatted)

        return SpeedData(
            dlSpeed = dlFormatted,
            ulSpeed = ulFormatted,
            throughput = throughputFormatted
        )
    }

    private data class LatencyData(
        val ping: Double?,
        val jitter: Double?,
        val medianRtt: Double?,
        val rtt95: Double?,
        val owd: Double?,
        val isReachable: Boolean,
        val probedIp: String?
    )

    private fun findMatchingLocalNetwork(targetAddress: InetAddress): Network? {
        if (targetAddress !is Inet4Address) return null
        val targetBytes = targetAddress.address
        val targetInt = ((targetBytes[0].toInt() and 0xFF) shl 24) or
            ((targetBytes[1].toInt() and 0xFF) shl 16) or
            ((targetBytes[2].toInt() and 0xFF) shl 8) or
            (targetBytes[3].toInt() and 0xFF)

        return try {
            @Suppress("DEPRECATION")
            val networks = connectivityManager.allNetworks
            for (network in networks) {
                val caps = connectivityManager.getNetworkCapabilities(network) ?: continue
                // Skip cellular so 5G/LTE N6 tests use standard active cellular routing
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) continue
                val lp = connectivityManager.getLinkProperties(network) ?: continue
                for (linkAddr in lp.linkAddresses) {
                    val addr = linkAddr.address
                    if (addr is Inet4Address) {
                        val b = addr.address
                        val addrInt = ((b[0].toInt() and 0xFF) shl 24) or
                            ((b[1].toInt() and 0xFF) shl 16) or
                            ((b[2].toInt() and 0xFF) shl 8) or
                            (b[3].toInt() and 0xFF)
                        val prefixLen = linkAddr.prefixLength.coerceIn(0, 32)
                        val mask = if (prefixLen == 0) 0 else (-1 shl (32 - prefixLen))
                        if ((addrInt and mask) == (targetInt and mask)) {
                            return network
                        }
                    }
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun isConnectionRefused(e: Throwable): Boolean {
        var curr: Throwable? = e
        while (curr != null) {
            if (curr is android.system.ErrnoException && curr.errno == android.system.OsConstants.ECONNREFUSED) {
                return true
            }
            val msg = curr.message ?: ""
            if (msg.contains("ECONNREFUSED", ignoreCase = true) ||
                msg.contains("Connection refused", ignoreCase = true)
            ) {
                return true
            }
            curr = curr.cause
        }
        return false
    }

    suspend fun probeTcpLatency(targetIp: String, targetPort: Int, timeoutMs: Int): Pair<Double?, String> = withContext(Dispatchers.IO) {
        val targetAddress: InetAddress = try {
            InetAddress.getByName(targetIp)
        } catch (e: Exception) {
            return@withContext Pair(null, "$targetIp:$targetPort (DNS Unresolved)")
        }

        val endpoint = InetSocketAddress(targetAddress, targetPort)
        val localNet = findMatchingLocalNetwork(targetAddress)
        val socket = try {
            localNet?.socketFactory?.createSocket() ?: Socket()
        } catch (e: Exception) {
            Socket()
        }
        try {
            socket.tcpNoDelay = true
            socket.reuseAddress = true
        } catch (_: Exception) {}

        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            try {
                socket.close()
            } catch (_: Exception) {}
        }

        var rttMs: Double? = null
        var statusStr = "$targetIp:$targetPort"
        var startNano = 0L
        try {
            // Measure precise TCP wire round-trip time without socket allocation or teardown overhead
            startNano = System.nanoTime()
            socket.connect(endpoint, timeoutMs)
            val endNano = System.nanoTime()
            rttMs = (endNano - startNano) / 1_000_000.0
            statusStr = "$targetIp:$targetPort (SYN-ACK)"
        } catch (e: SocketTimeoutException) {
            statusStr = "$targetIp:$targetPort (Timeout > ${timeoutMs}ms)"
        } catch (e: ConnectException) {
            val endNano = System.nanoTime()
            if (isConnectionRefused(e)) {
                // Target host received TCP SYN and actively replied with TCP RST, ACK!
                rttMs = (endNano - startNano) / 1_000_000.0
                statusStr = "$targetIp:$targetPort (TCP RST)"
            } else {
                statusStr = "$targetIp:$targetPort (Unreachable)"
            }
        } catch (e: Exception) {
            statusStr = "$targetIp:$targetPort (${e.javaClass.simpleName})"
        } finally {
            cancelHandle?.dispose()
            try {
                socket.close()
            } catch (_: Exception) {}
        }
        Pair(rttMs, statusStr)
    }

    suspend fun probeIcmpLatency(targetIp: String, timeoutMs: Int): Pair<Double?, String> = withContext(Dispatchers.IO) {
        val timeoutSec = (timeoutMs / 1000).coerceAtLeast(1)
        var rttMs: Double? = null
        var statusStr = "$targetIp (ICMP)"
        var process: Process? = null
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            try {
                process?.destroy()
            } catch (_: Exception) {}
        }
        try {
            process = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "$timeoutSec", targetIp)
                .redirectErrorStream(true)
                .start()
            val reader = process.inputStream.bufferedReader()
            reader.forEachLine { line ->
                if (line.contains("time=")) {
                    val part = line.substringAfter("time=").substringBefore(" ms").trim()
                    rttMs = part.toDoubleOrNull()
                }
            }
            val exitCode = process.waitFor()
            if (exitCode != 0 && rttMs == null) {
                statusStr = "$targetIp (ICMP Unreachable)"
            }
        } catch (e: Exception) {
            statusStr = "$targetIp (ICMP Err)"
        } finally {
            cancelHandle?.dispose()
            try {
                process?.destroy()
            } catch (_: Exception) {}
        }
        Pair(rttMs, statusStr)
    }

    private suspend fun measureLatencyMetrics(): LatencyData = withContext(Dispatchers.IO) {
        val ip = prefs.getString("latency_target_ip", "1.1.1.1")?.trim().let { if (it.isNullOrBlank()) "1.1.1.1" else it }
        val port = prefs.getInt("latency_target_port", 53)
        val timeoutMs = prefs.getInt("latency_timeout_ms", 1000).coerceIn(100, 10000)
        val probeMode = prefs.getString("latency_probe_mode", "TCP_SYN") ?: "TCP_SYN"

        val (rtt, lastStatus) = if (probeMode == "ICMP" || port <= 0) {
            probeIcmpLatency(ip, timeoutMs)
        } else {
            probeTcpLatency(ip, port, timeoutMs)
        }

        if (rtt == null || rtt <= 0.0) {
            return@withContext LatencyData(
                ping = null,
                jitter = null,
                medianRtt = null,
                rtt95 = null,
                owd = null,
                isReachable = false,
                probedIp = lastStatus
            )
        }

        val historySnap: List<Double>
        synchronized(rttHistory) {
            rttHistory.add(rtt)
            while (rttHistory.size > maxHistorySize) {
                rttHistory.removeAt(0)
            }
            historySnap = rttHistory.toList()
        }

        val sortedHistory = historySnap.sorted()
        val currentPing = rtt
        val median = sortedHistory[sortedHistory.size / 2]
        val p95Idx = (sortedHistory.size * 0.95).toInt().coerceIn(0, sortedHistory.size - 1)
        val rtt95 = sortedHistory[p95Idx]

        var jitterSum = 0.0
        if (historySnap.size >= 2) {
            for (i in 1 until historySnap.size) {
                jitterSum += abs(historySnap[i] - historySnap[i - 1])
            }
        }
        val jitter = if (historySnap.size >= 2) jitterSum / (historySnap.size - 1) else 0.0
        val owd = currentPing / 2.0

        LatencyData(
            ping = String.format(Locale.US, "%.2f", currentPing).toDoubleOrNull(),
            jitter = String.format(Locale.US, "%.2f", jitter).toDoubleOrNull(),
            medianRtt = String.format(Locale.US, "%.2f", median).toDoubleOrNull(),
            rtt95 = String.format(Locale.US, "%.2f", rtt95).toDoubleOrNull(),
            owd = String.format(Locale.US, "%.2f", owd).toDoubleOrNull(),
            isReachable = true,
            probedIp = lastStatus
        )
    }

    private fun getLocalGatewayIp(): String? {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            val dhcpInfo = wifiManager?.dhcpInfo
            val gateway = dhcpInfo?.gateway ?: 0
            if (gateway == 0) null else {
                String.format(
                    Locale.US,
                    "%d.%d.%d.%d",
                    gateway and 0xff,
                    (gateway shr 8) and 0xff,
                    (gateway shr 16) and 0xff,
                    (gateway shr 24) and 0xff
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun getWifiSsid(): String {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            var ssid: String? = null
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val activeNetwork = connectivityManager.activeNetwork
                if (activeNetwork != null) {
                    val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
                    val transportInfo = capabilities?.transportInfo
                    if (transportInfo is android.net.wifi.WifiInfo) {
                        ssid = transportInfo.ssid
                    }
                }
            }
            
            if (ssid == null || ssid == "<unknown ssid>") {
                @Suppress("DEPRECATION")
                val wifiInfo = wifiManager?.connectionInfo
                ssid = wifiInfo?.ssid
            }

            if (ssid != null && ssid != "<unknown ssid>" && ssid.isNotEmpty() && ssid != "0x") {
                if (ssid.startsWith("\"") && ssid.endsWith("\"")) {
                    ssid.substring(1, ssid.length - 1)
                } else {
                    ssid
                }
            } else {
                "WiFi"
            }
        } catch (e: Exception) {
            "WiFi"
        }
    }

    private fun getWifiDetails(): String {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            var wifiInfo: android.net.wifi.WifiInfo? = null
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val activeNetwork = connectivityManager.activeNetwork
                if (activeNetwork != null) {
                    val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
                    val transportInfo = capabilities?.transportInfo
                    if (transportInfo is android.net.wifi.WifiInfo) {
                        wifiInfo = transportInfo
                    }
                }
            }
            
            if (wifiInfo == null) {
                @Suppress("DEPRECATION")
                wifiInfo = wifiManager?.connectionInfo
            }

            if (wifiInfo != null) {
                val freqMhz = wifiInfo.frequency
                val freqStr = when {
                    freqMhz in 2400..2500 -> "2.4 GHz"
                    freqMhz in 4900..5900 -> "5 GHz"
                    freqMhz in 5925..7125 -> "6 GHz"
                    freqMhz in 57000..71000 -> "60 GHz"
                    freqMhz > 0 -> "${String.format(Locale.US, "%.1f", freqMhz / 1000.0)} GHz"
                    else -> "WiFi"
                }

                var wifiType = "WiFi"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val std = wifiInfo.wifiStandard
                    wifiType = when (std) {
                        4 -> "WiFi 4"
                        5 -> "WiFi 5"
                        6 -> "WiFi 6"
                        8 -> "WiFi 7"
                        else -> "WiFi"
                    }
                }

                "$freqStr ($wifiType)"
            } else {
                "WiFi"
            }
        } catch (e: Exception) {
            "WiFi"
        }
    }

    private fun getWifiFrequency(): Double? {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            var wifiInfo: android.net.wifi.WifiInfo? = null
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val activeNetwork = connectivityManager.activeNetwork
                if (activeNetwork != null) {
                    val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
                    val transportInfo = capabilities?.transportInfo
                    if (transportInfo is android.net.wifi.WifiInfo) {
                        wifiInfo = transportInfo
                    }
                }
            }
            
            if (wifiInfo == null) {
                @Suppress("DEPRECATION")
                wifiInfo = wifiManager?.connectionInfo
            }

            if (wifiInfo != null) {
                val freqMhz = wifiInfo.frequency
                if (freqMhz > 0) freqMhz.toDouble() else null
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun getBatteryStats(): Pair<Int?, Double?> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val levelPct = if (level == -1 || scale <= 0) null else (level * 100 / scale.toFloat()).toInt()
        val tempRaw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempC = if (tempRaw == -1) null else tempRaw / 10.0
        return Pair(levelPct, tempC)
    }

    private fun getIPAddress(): String {
        try {
            val ips = mutableListOf<String>()
            
            // 1. First, get the active network's IP address (main communication IP)
            val activeNetwork = connectivityManager.activeNetwork
            var activeIp: String? = null
            if (activeNetwork != null) {
                val linkProperties = connectivityManager.getLinkProperties(activeNetwork)
                val linkAddresses = linkProperties?.linkAddresses
                if (linkAddresses != null) {
                    for (linkAddr in linkAddresses) {
                        val addr = linkAddr.address
                        if (!addr.isLoopbackAddress) {
                            val ip = addr.hostAddress
                            if (ip != null && ip.indexOf(':') < 0) { // IPv4
                                activeIp = ip
                                break
                            }
                        }
                    }
                }
            }

            // 2. Scan all interfaces to find other relevant local IPs (Hotspot / USB Tethering / Ethernet / WiFi)
            val interfaces = NetworkInterface.getNetworkInterfaces()
            val localIps = mutableListOf<Pair<String, String>>() // Pair(Interface Friendly Label, IP)
            
            for (intf in interfaces) {
                if (intf.isUp && !intf.isLoopback) {
                    val name = intf.name.lowercase(Locale.US)
                    // Highlight local subnet interfaces
                    val friendlyLabel = when {
                        name.contains("wlan") -> "WiFi"
                        name.contains("ap") || name.contains("softap") || name.contains("wigig") -> "Hotspot"
                        name.contains("rndis") || name.contains("usb") -> "USB"
                        name.contains("eth") -> "Ethernet"
                        else -> null
                    }
                    
                    val addrs = intf.inetAddresses
                    for (addr in addrs) {
                        if (!addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.indexOf(':') < 0) { // IPv4
                                if (friendlyLabel != null) {
                                    if (ip != activeIp) {
                                        localIps.add(Pair(friendlyLabel, ip))
                                    }
                                } else if (activeIp == null) {
                                    activeIp = ip
                                }
                            }
                        }
                    }
                }
            }

            if (activeIp != null) {
                ips.add(activeIp)
            }
            
            // Limit to adding at most 2 other local interfaces to keep it readable
            localIps.distinctBy { it.second }.take(2).forEach { (label, ip) ->
                ips.add("$ip ($label)")
            }

            if (ips.isNotEmpty()) {
                return ips.joinToString(" | ")
            }
        } catch (ex: Exception) {
            ex.printStackTrace()
        }
        return "127.0.0.1"
    }
}
