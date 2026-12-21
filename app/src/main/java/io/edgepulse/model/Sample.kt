package io.edgepulse.model

import kotlinx.serialization.Serializable

/**
 * One telemetry reading. Every measurement is nullable: a null means the value could not be
 * measured at that instant (no permission, radio not attached, platform does not expose it).
 * Values are never substituted or estimated silently.
 */
@Serializable
data class Sample(
    /** Wall-clock time of the reading, epoch milliseconds. */
    val timestamp: Long,

    // Active data link
    val transport: Transport = Transport.NONE,
    val networkName: String? = null,
    val rat: String? = null,
    val ipAddress: String? = null,
    val internetValidated: Boolean = false,

    // Cellular serving cell
    val operator: String? = null,
    val plmn: String? = null,
    val cellTech: String? = null,
    val nrMode: String? = null,
    val rsrp: Double? = null,
    val rsrq: Double? = null,
    val sinr: Double? = null,
    val rssi: Double? = null,
    val ssRsrp: Double? = null,
    val ssRsrq: Double? = null,
    val ssSinr: Double? = null,
    val cqi: Int? = null,
    val asu: Int? = null,
    val timingAdvance: Int? = null,
    val band: String? = null,
    val arfcn: Int? = null,
    val frequencyMhz: Double? = null,
    val bandwidthMhz: Double? = null,
    val scsKhz: Int? = null,
    val pci: Int? = null,
    val tac: Int? = null,
    val cellId: Long? = null,

    // Wi-Fi
    val wifiSsid: String? = null,
    val wifiRssi: Double? = null,
    val wifiFrequencyMhz: Double? = null,
    val wifiTxLinkMbps: Double? = null,
    val wifiRxLinkMbps: Double? = null,
    val wifiStandard: String? = null,

    // Latency probe
    val rttMs: Double? = null,
    val jitterMs: Double? = null,
    val rttMedianMs: Double? = null,
    val rttP95Ms: Double? = null,
    val owdMs: Double? = null,
    val lossPct: Double? = null,
    val probeTarget: String? = null,
    val probeStatus: String? = null,

    // Interface throughput
    val dlMbps: Double? = null,
    val ulMbps: Double? = null,
    val totalMbps: Double? = null,

    // Device
    val cpuPct: Double? = null,
    val gpuPct: Double? = null,
    val batteryPct: Int? = null,
    val batteryTempC: Double? = null,
    val ramUsedMb: Long? = null,
    val ramTotalMb: Long? = null,
    val storageUsedMb: Long? = null,
    val storageTotalMb: Long? = null,
)

enum class Transport(val label: String) {
    WIFI("Wi-Fi"),
    CELLULAR("Cellular"),
    ETHERNET("Ethernet"),
    USB("USB tethering"),
    VPN("VPN"),
    OTHER("Other"),
    NONE("Offline"),
}
