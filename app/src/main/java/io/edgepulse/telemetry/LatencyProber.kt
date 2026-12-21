package io.edgepulse.telemetry

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.system.ErrnoException
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class LatencyState(
    val summary: LatencySummary = LatencySummary(null, null, null, null, null),
    val target: String? = null,
    val status: String? = null,
)

/**
 * Measures round-trip time to a configurable target on its own cadence, independent of the
 * sampling loop, so a slow or unreachable target can never delay or drop a telemetry sample.
 */
class LatencyProber(context: Context) {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private val _state = MutableStateFlow(LatencyState())
    val state: StateFlow<LatencyState> = _state

    /** Probes until cancelled. Restart with a new config to change target. */
    suspend fun run(config: ProbeConfig, intervalMs: Long) {
        val window = LatencyWindow()
        val routed = RoutedNetwork(connectivity, config.route)
        _state.value = LatencyState(target = config.targetLabel)
        try {
            var resolved: InetAddress? = null
            var resolvedAt = 0L
            while (coroutineContext.isActive) {
                val started = System.nanoTime()
                val network = routed.current()
                val result = when {
                    config.route != ProbeRoute.DEFAULT && network == null ->
                        ProbeResult(null, "${config.route.label} unavailable")
                    else -> {
                        if (resolved == null || started - resolvedAt > DNS_TTL_NS) {
                            resolved = resolve(config.host, network)
                            resolvedAt = started
                        }
                        val address = resolved
                        when {
                            address == null -> ProbeResult(null, "DNS failed")
                            config.mode == ProbeMode.ICMP -> icmp(address, config.timeoutMs, routed.interfaceName())
                            else -> tcp(address, config.port, config.timeoutMs, network)
                        }
                    }
                }
                // A failure may mean the address is stale (network change), so look it up again next time.
                if (!result.replied) resolved = null
                window.add(result.rttMs)
                _state.value = LatencyState(window.summary(), config.targetLabel, result.status)
                val elapsedMs = (System.nanoTime() - started) / 1_000_000
                delay((intervalMs - elapsedMs).coerceAtLeast(MIN_GAP_MS))
            }
        } finally {
            routed.release()
        }
    }

    /** One-off probe for the settings screen. */
    suspend fun probeOnce(config: ProbeConfig): ProbeResult {
        val routed = RoutedNetwork(connectivity, config.route)
        try {
            val network = routed.awaitCurrent()
            if (config.route != ProbeRoute.DEFAULT && network == null) {
                return ProbeResult(null, "${config.route.label} unavailable")
            }
            val address = resolve(config.host, network) ?: return ProbeResult(null, "DNS failed")
            return if (config.mode == ProbeMode.ICMP) {
                icmp(address, config.timeoutMs, routed.interfaceName())
            } else {
                tcp(address, config.port, config.timeoutMs, network)
            }
        } finally {
            routed.release()
        }
    }

    private suspend fun resolve(host: String, network: Network?): InetAddress? = withContext(Dispatchers.IO) {
        try {
            runInterruptible {
                if (network != null) network.getByName(host) else InetAddress.getByName(host)
            }
        } catch (e: UnknownHostException) {
            null
        } catch (e: SecurityException) {
            null
        }
    }

    /**
     * Times the TCP three-way handshake. A refused connection still proves the path: the host
     * answered our SYN with a RST, so its round trip is just as valid a measurement.
     */
    private suspend fun tcp(address: InetAddress, port: Int, timeoutMs: Int, network: Network?): ProbeResult =
        withContext(Dispatchers.IO) {
            val socket = Socket()
            // A blocking connect ignores coroutine cancellation; closing the socket is what unblocks it.
            val onCancel = coroutineContext[Job]?.invokeOnCompletion { runCatching { socket.close() } }
            try {
                socket.tcpNoDelay = true
                network?.bindSocket(socket)
                val endpoint = InetSocketAddress(address, port)
                val start = System.nanoTime()
                try {
                    runInterruptible { socket.connect(endpoint, timeoutMs) }
                    ProbeResult(elapsedMs(start), "SYN-ACK")
                } catch (e: SocketTimeoutException) {
                    ProbeResult(null, "Timeout")
                } catch (e: ConnectException) {
                    if (isRefused(e)) ProbeResult(elapsedMs(start), "RST") else ProbeResult(null, "Unreachable")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProbeResult(null, "Unreachable")
            } finally {
                onCancel?.dispose()
                runCatching { socket.close() }
            }
        }

    private suspend fun icmp(address: InetAddress, timeoutMs: Int, interfaceName: String?): ProbeResult =
        withContext(Dispatchers.IO) {
            val timeoutSec = ((timeoutMs + 999) / 1000).coerceAtLeast(1)
            val command = buildList {
                add(if (address is java.net.Inet6Address) "/system/bin/ping6" else "/system/bin/ping")
                add("-c"); add("1")
                add("-W"); add(timeoutSec.toString())
                if (interfaceName != null) { add("-I"); add(interfaceName) }
                add(address.hostAddress ?: return@withContext ProbeResult(null, "Unreachable"))
            }
            var process: Process? = null
            val onCancel = coroutineContext[Job]?.invokeOnCompletion { runCatching { process?.destroy() } }
            try {
                val started = ProcessBuilder(command).redirectErrorStream(true).start()
                process = started
                val output = runInterruptible {
                    val text = started.inputStream.bufferedReader().readText()
                    started.waitFor(timeoutSec + 1L, TimeUnit.SECONDS)
                    text
                }
                val rtt = parsePingTime(output)
                if (rtt != null) ProbeResult(rtt, "Echo reply") else ProbeResult(null, "Timeout")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProbeResult(null, "ICMP unavailable")
            } finally {
                onCancel?.dispose()
                process?.destroy()
            }
        }

    private fun elapsedMs(startNs: Long) = (System.nanoTime() - startNs) / 1_000_000.0

    private fun isRefused(e: Throwable): Boolean {
        var cause: Throwable? = e
        while (cause != null) {
            if (cause is ErrnoException && cause.errno == OsConstants.ECONNREFUSED) return true
            if (cause.message?.contains("ECONNREFUSED") == true) return true
            cause = cause.cause
        }
        return false
    }

    companion object {
        private const val DNS_TTL_NS = 60_000_000_000L
        private const val MIN_GAP_MS = 100L
        private val pingTime = Regex("""time[=<]\s*([0-9]+(?:\.[0-9]+)?)\s*ms""")

        /** Extracts the reply time from `ping` output, e.g. "64 bytes from 1.1.1.1: icmp_seq=1 ttl=59 time=71.1 ms". */
        fun parsePingTime(output: String): Double? =
            pingTime.find(output)?.groupValues?.get(1)?.toDoubleOrNull()
    }
}

/**
 * Holds a request for a specific transport so probes can leave through cellular while Wi-Fi is
 * the default route (or the reverse). For [ProbeRoute.DEFAULT] it does nothing.
 */
private class RoutedNetwork(private val connectivity: ConnectivityManager, private val route: ProbeRoute) {

    @Volatile
    private var network: Network? = null
    private var callback: ConnectivityManager.NetworkCallback? = null

    init {
        if (route != ProbeRoute.DEFAULT) {
            val transport = if (route == ProbeRoute.CELLULAR) NetworkCapabilities.TRANSPORT_CELLULAR else NetworkCapabilities.TRANSPORT_WIFI
            val request = NetworkRequest.Builder()
                .addTransportType(transport)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n: Network) { network = n }
                override fun onLost(n: Network) { if (network == n) network = null }
            }
            try {
                connectivity.requestNetwork(request, cb)
                callback = cb
            } catch (e: SecurityException) {
                callback = null
            }
        }
    }

    fun current(): Network? = if (route == ProbeRoute.DEFAULT) null else network

    suspend fun awaitCurrent(timeoutMs: Long = 4000): Network? {
        if (route == ProbeRoute.DEFAULT) return null
        var waited = 0L
        while (network == null && waited < timeoutMs) {
            delay(100)
            waited += 100
        }
        return network
    }

    fun interfaceName(): String? = network?.let { connectivity.getLinkProperties(it)?.interfaceName }

    fun release() {
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
        network = null
    }
}
