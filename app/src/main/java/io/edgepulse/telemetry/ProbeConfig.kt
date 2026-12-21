package io.edgepulse.telemetry

import kotlinx.serialization.Serializable

enum class ProbeMode(val label: String) { TCP("TCP handshake"), ICMP("ICMP echo") }

/** Which network the probe leaves through. */
/** [label] names the route in messages; [short] is the same thing under a "Route" heading. */
enum class ProbeRoute(val label: String, val short: String = label) { DEFAULT("Default route", "Default"), CELLULAR("Cellular"), WIFI("Wi-Fi") }

@Serializable
data class ProbeConfig(
    val host: String = "1.1.1.1",
    val port: Int = 443,
    val mode: ProbeMode = ProbeMode.TCP,
    val timeoutMs: Int = 1000,
    val route: ProbeRoute = ProbeRoute.DEFAULT,
) {
    val targetLabel: String get() = if (mode == ProbeMode.ICMP) host else "$host:$port"

    fun sanitised(): ProbeConfig = copy(
        host = host.trim().ifEmpty { "1.1.1.1" },
        port = port.coerceIn(1, 65535),
        timeoutMs = timeoutMs.coerceIn(100, 10_000),
    )

    companion object {
        /** A hostname or IP literal: letters, digits, dots, hyphens and colons only. */
        fun isValidHost(host: String): Boolean {
            val h = host.trim()
            return h.isNotEmpty() && h.length <= 253 && h.all { it.isLetterOrDigit() || it in ".-:_" }
        }
    }
}

data class ProbeResult(val rttMs: Double?, val status: String) {
    val replied: Boolean get() = rttMs != null
}
