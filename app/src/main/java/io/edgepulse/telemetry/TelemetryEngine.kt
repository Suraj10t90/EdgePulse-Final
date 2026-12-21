package io.edgepulse.telemetry

import android.content.Context
import android.net.TrafficStats
import io.edgepulse.model.Sample
import io.edgepulse.model.Transport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

data class EngineConfig(val intervalMs: Long, val probe: ProbeConfig)

/**
 * Produces one [Sample] per interval while at least one client holds it active. It is owned by
 * the application, not a screen, so recording continues when the UI is gone.
 */
class TelemetryEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val config: Flow<EngineConfig>,
) {
    private val appContext = context.applicationContext
    private val radio = RadioCollector(appContext)
    private val link = LinkCollector(appContext)
    private val device = DeviceCollector(appContext)
    private val throughput = ThroughputMeter(TrafficStats::getTotalRxBytes, TrafficStats::getTotalTxBytes)
    val prober = LatencyProber(appContext)

    private val _latest = MutableStateFlow<Sample?>(null)
    val latest: StateFlow<Sample?> = _latest

    private val _history = MutableStateFlow<List<Sample>>(emptyList())
    /** The most recent readings, oldest first, for charts. */
    val history: StateFlow<List<Sample>> = _history

    private val _samples = MutableSharedFlow<Sample>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Every reading exactly once, for the recorder. */
    val samples: SharedFlow<Sample> = _samples

    private val buffer = ArrayDeque<Sample>()
    private val clients = MutableStateFlow(0)
    private var job: Job? = null

    /** Number of clients currently holding the engine active. */
    val clientCount: StateFlow<Int> = clients

    /**
     * A claim on the engine. The engine runs while at least one lease is open. Releasing a lease
     * twice does nothing, so one owner can never cancel out another's claim.
     */
    inner class Lease internal constructor() {
        private val open = AtomicBoolean(true)
        fun release() {
            if (open.compareAndSet(true, false)) releaseOne()
        }
    }

    fun acquire(): Lease {
        synchronized(this) {
            clients.value += 1
            if (job == null) job = scope.launch(Dispatchers.Default) { run() }
        }
        return Lease()
    }

    private fun releaseOne() {
        synchronized(this) {
            clients.value = (clients.value - 1).coerceAtLeast(0)
            if (clients.value == 0) {
                job?.cancel()
                job = null
            }
        }
    }

    /** Up to [count] most recent readings, oldest first. */
    fun recent(count: Int): List<Sample> = synchronized(buffer) {
        buffer.takeLast(count.coerceIn(0, BUFFER_SIZE))
    }

    private suspend fun run() {
        val registration = radio.start()
        throughput.reset()
        try {
            config.distinctUntilChanged().collectLatest { cfg ->
                val interval = cfg.intervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
                kotlinx.coroutines.coroutineScope {
                    launch { prober.run(cfg.probe.sanitised(), interval) }
                    launch { sampleLoop(interval) }
                }
            }
        } finally {
            radio.stop(registration)
        }
    }

    private suspend fun sampleLoop(intervalMs: Long) {
        val intervalNs = intervalMs * 1_000_000
        var next = System.nanoTime()
        while (true) {
            val sample = collect()
            publish(sample)
            next += intervalNs
            val now = System.nanoTime()
            // After a stall (doze, debugger) resynchronise rather than firing a burst of catch-up samples.
            if (now - next > intervalNs) next = now
            delay(((next - now) / 1_000_000).coerceAtLeast(1))
        }
    }

    private fun publish(sample: Sample) {
        synchronized(buffer) {
            buffer.addLast(sample)
            while (buffer.size > BUFFER_SIZE) buffer.removeFirst()
            _history.value = buffer.takeLast(HISTORY_SIZE)
        }
        _latest.value = sample
        _samples.tryEmit(sample)
    }

    private fun collect(): Sample {
        val linkNow = runCatching { link.link() }.getOrDefault(LinkSnapshot())
        val wifi = runCatching { link.wifi() }.getOrNull()
        val cell = runCatching { radio.snapshot() }.getOrNull()
        val dev = runCatching { device.snapshot() }.getOrDefault(DeviceSnapshot())
        val rate = throughput.measure()
        val latency = prober.state.value
        val onWifi = linkNow.transport == Transport.WIFI
        val wifiNow = wifi?.takeIf { onWifi || it.ssid != null }

        return Sample(
            timestamp = System.currentTimeMillis(),
            transport = linkNow.transport,
            networkName = when (linkNow.transport) {
                Transport.WIFI -> wifiNow?.ssid ?: "Wi-Fi"
                Transport.CELLULAR -> cell?.operator
                Transport.NONE -> null
                else -> linkNow.interfaceName
            },
            rat = when (linkNow.transport) {
                Transport.WIFI -> wifiNow?.standard ?: "Wi-Fi"
                Transport.CELLULAR -> cell?.rat
                Transport.NONE -> null
                else -> linkNow.transport.label
            },
            ipAddress = linkNow.ipAddress,
            internetValidated = linkNow.validated,
            operator = cell?.operator,
            plmn = cell?.plmn,
            cellTech = cell?.tech,
            nrMode = cell?.nrMode,
            rsrp = cell?.rsrp,
            rsrq = cell?.rsrq,
            sinr = cell?.sinr,
            rssi = cell?.rssi,
            ssRsrp = cell?.ssRsrp,
            ssRsrq = cell?.ssRsrq,
            ssSinr = cell?.ssSinr,
            cqi = cell?.cqi,
            asu = cell?.asu,
            timingAdvance = cell?.timingAdvance,
            band = cell?.band,
            arfcn = cell?.arfcn,
            frequencyMhz = cell?.frequencyMhz,
            bandwidthMhz = cell?.bandwidthMhz,
            scsKhz = cell?.scsKhz,
            pci = cell?.pci,
            tac = cell?.tac,
            cellId = cell?.cellId,
            wifiSsid = wifiNow?.ssid,
            wifiRssi = wifiNow?.rssi,
            wifiFrequencyMhz = wifiNow?.frequencyMhz,
            wifiTxLinkMbps = wifiNow?.txLinkMbps,
            wifiRxLinkMbps = wifiNow?.rxLinkMbps,
            wifiStandard = wifiNow?.standard,
            rttMs = latency.summary.lastMs.rounded(),
            jitterMs = latency.summary.jitterMs.rounded(),
            rttMedianMs = latency.summary.medianMs.rounded(),
            rttP95Ms = latency.summary.p95Ms.rounded(),
            owdMs = latency.summary.lastMs?.let { it / 2.0 }.rounded(),
            lossPct = latency.summary.lossPct.rounded(),
            probeTarget = latency.target,
            probeStatus = latency.status,
            dlMbps = rate?.dlMbps.rounded(),
            ulMbps = rate?.ulMbps.rounded(),
            totalMbps = rate?.totalMbps.rounded(),
            cpuPct = dev.cpuPct.rounded(1),
            gpuPct = dev.gpuPct.rounded(1),
            batteryPct = dev.batteryPct,
            batteryTempC = dev.batteryTempC,
            ramUsedMb = dev.ramUsedMb,
            ramTotalMb = dev.ramTotalMb,
            storageUsedMb = dev.storageUsedMb,
            storageTotalMb = dev.storageTotalMb,
        )
    }

    /** Stored precision: more digits than this is measurement noise. */
    private fun Double?.rounded(decimals: Int = 3): Double? {
        if (this == null || !isFinite()) return null
        val scale = if (decimals == 1) 10.0 else 1000.0
        return Math.round(this * scale) / scale
    }

    companion object {
        const val MIN_INTERVAL_MS = 250L
        const val MAX_INTERVAL_MS = 60_000L
        const val BUFFER_SIZE = 1000
        const val HISTORY_SIZE = 90
    }
}
