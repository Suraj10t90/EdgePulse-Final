package io.edgepulse.model

import java.util.Locale

enum class MetricGroup(val label: String) {
    THROUGHPUT("Throughput"),
    LATENCY("Latency"),
    CELLULAR("Cellular radio"),
    WIFI("Wi-Fi"),
    DEVICE("Device"),
}

enum class Quality { GOOD, FAIR, POOR }

/**
 * Catalogue of everything EdgePulse can display and export. The [key] is the stable identifier
 * used in settings, CSV headers and JSON; never rename one without a migration.
 */
enum class Metric(
    val key: String,
    val label: String,
    val unit: String,
    val group: MetricGroup,
    val description: String,
    private val decimals: Int = 1,
    private val number: ((Sample) -> Double?)? = null,
    private val text: ((Sample) -> String?)? = null,
    /** Thresholds for GOOD and FAIR. [higherIsBetter] decides the comparison direction. */
    private val good: Double? = null,
    private val fair: Double? = null,
    private val higherIsBetter: Boolean = true,
) {
    TOTAL(
        "throughput", "Throughput", "Mbps", MetricGroup.THROUGHPUT,
        "Combined downlink and uplink traffic rate across all network interfaces, measured from the " +
            "kernel byte counters between two readings. This is the traffic actually flowing, not link capacity.",
        2, { it.totalMbps },
    ),
    DL(
        "dl", "Downlink", "Mbps", MetricGroup.THROUGHPUT,
        "Received traffic rate across all interfaces between two readings.", 2, { it.dlMbps },
    ),
    UL(
        "ul", "Uplink", "Mbps", MetricGroup.THROUGHPUT,
        "Transmitted traffic rate across all interfaces between two readings.", 2, { it.ulMbps },
    ),

    RTT(
        "rtt", "RTT", "ms", MetricGroup.LATENCY,
        "Round-trip time of the most recent probe to the configured target. In TCP mode this is the time " +
            "from SYN to SYN-ACK (or RST); in ICMP mode it is the echo reply time.",
        1, { it.rttMs }, good = 50.0, fair = 150.0, higherIsBetter = false,
    ),
    JITTER(
        "jitter", "Jitter", "ms", MetricGroup.LATENCY,
        "Mean absolute difference between consecutive round-trip times in the probe window.",
        1, { it.jitterMs }, good = 10.0, fair = 30.0, higherIsBetter = false,
    ),
    RTT_MEDIAN(
        "rtt_median", "Median RTT", "ms", MetricGroup.LATENCY,
        "Median round-trip time over the probe window (last 50 probes).",
        1, { it.rttMedianMs }, good = 50.0, fair = 150.0, higherIsBetter = false,
    ),
    RTT_P95(
        "rtt_p95", "RTT p95", "ms", MetricGroup.LATENCY,
        "95th-percentile round-trip time over the probe window (last 50 probes).",
        1, { it.rttP95Ms }, good = 80.0, fair = 250.0, higherIsBetter = false,
    ),
    OWD(
        "owd", "One-way delay", "ms", MetricGroup.LATENCY,
        "Estimated one-way delay, taken as half the round-trip time. It assumes a symmetric path; " +
            "a true one-way measurement needs synchronised clocks at both ends.",
        1, { it.owdMs },
    ),
    LOSS(
        "loss", "Probe loss", "%", MetricGroup.LATENCY,
        "Share of probes in the window that received no reply before the timeout.",
        1, { it.lossPct }, good = 0.0, fair = 2.0, higherIsBetter = false,
    ),
    PROBE(
        "probe", "Probe target", "", MetricGroup.LATENCY,
        "Host and port being probed, with the outcome of the latest probe.",
        text = { s -> s.probeTarget?.let { t -> s.probeStatus?.let { "$t · $it" } ?: t } },
    ),

    RSRP(
        "rsrp", "RSRP", "dBm", MetricGroup.CELLULAR,
        "Reference Signal Received Power of the serving cell: the average power of the reference " +
            "signal resource elements. On a 5G standalone cell this is the SS-RSRP.",
        0, { it.rsrp }, good = -90.0, fair = -105.0,
    ),
    RSRQ(
        "rsrq", "RSRQ", "dB", MetricGroup.CELLULAR,
        "Reference Signal Received Quality of the serving cell: RSRP relative to total received power.",
        0, { it.rsrq }, good = -10.0, fair = -15.0,
    ),
    SINR(
        "sinr", "SINR", "dB", MetricGroup.CELLULAR,
        "Signal to interference-plus-noise ratio of the serving cell, as reported by the modem.",
        0, { it.sinr }, good = 13.0, fair = 0.0,
    ),
    RSSI(
        "rssi", "RSSI", "dBm", MetricGroup.CELLULAR,
        "Total received wideband power on the serving carrier, including interference and noise.",
        0, { it.rssi },
    ),
    SS_RSRP(
        "ss_rsrp", "SS-RSRP", "dBm", MetricGroup.CELLULAR,
        "5G NR synchronisation-signal RSRP. In non-standalone mode this is the NR secondary cell " +
            "while RSRP shows the LTE anchor.",
        0, { it.ssRsrp }, good = -90.0, fair = -105.0,
    ),
    SS_RSRQ(
        "ss_rsrq", "SS-RSRQ", "dB", MetricGroup.CELLULAR,
        "5G NR synchronisation-signal RSRQ.", 0, { it.ssRsrq }, good = -10.0, fair = -15.0,
    ),
    SS_SINR(
        "ss_sinr", "SS-SINR", "dB", MetricGroup.CELLULAR,
        "5G NR synchronisation-signal SINR.", 0, { it.ssSinr }, good = 13.0, fair = 0.0,
    ),
    CQI(
        "cqi", "CQI", "", MetricGroup.CELLULAR,
        "Channel Quality Indicator (1 to 15) reported by the device to the network; higher values " +
            "allow higher-order modulation. Many modems do not expose it.",
        0, { it.cqi?.toDouble() }, good = 10.0, fair = 7.0,
    ),
    ASU(
        "asu", "ASU", "", MetricGroup.CELLULAR,
        "Arbitrary Strength Unit: Android's normalised signal level for the serving cell.",
        0, { it.asu?.toDouble() },
    ),
    TA(
        "ta", "Timing advance", "", MetricGroup.CELLULAR,
        "LTE timing advance index. Each step is roughly 78 m of distance to the cell.",
        0, { it.timingAdvance?.toDouble() },
    ),
    BAND(
        "band", "Band", "", MetricGroup.CELLULAR,
        "Operating band of the serving cell (B = LTE, n = NR) and the mode, where known.",
        text = { s -> s.band?.let { b -> s.nrMode?.let { "$b · $it" } ?: b } },
    ),
    FREQUENCY(
        "frequency", "Frequency", "MHz", MetricGroup.CELLULAR,
        "Downlink carrier centre frequency, converted from the cell's EARFCN or NR-ARFCN.",
        1, { it.frequencyMhz },
    ),
    BANDWIDTH(
        "bandwidth", "Bandwidth", "MHz", MetricGroup.CELLULAR,
        "Channel bandwidth of the serving carrier as reported by the modem.", 0, { it.bandwidthMhz },
    ),
    SCS(
        "scs", "Subcarrier spacing", "kHz", MetricGroup.CELLULAR,
        "LTE always uses 15 kHz. For NR, Android does not expose the configured numerology, so the " +
            "value shown is the standard spacing for the band's frequency range and duplex mode.",
        0, { it.scsKhz?.toDouble() },
    ),
    PCI(
        "pci", "PCI", "", MetricGroup.CELLULAR,
        "Physical Cell Identity of the serving cell.", 0, { it.pci?.toDouble() },
    ),

    WIFI_RSSI(
        "wifi_rssi", "Wi-Fi RSSI", "dBm", MetricGroup.WIFI,
        "Received signal strength of the connected access point.",
        0, { it.wifiRssi }, good = -60.0, fair = -75.0,
    ),
    WIFI_LINK(
        "wifi_link", "Wi-Fi link rate", "Mbps", MetricGroup.WIFI,
        "Negotiated transmit PHY rate to the access point. This is the link rate, not throughput.",
        0, { it.wifiTxLinkMbps },
    ),
    WIFI_FREQUENCY(
        "wifi_frequency", "Wi-Fi channel", "MHz", MetricGroup.WIFI,
        "Centre frequency of the connected Wi-Fi channel.", 0, { it.wifiFrequencyMhz },
    ),

    CPU(
        "cpu", "CPU load", "%", MetricGroup.DEVICE,
        "Android no longer lets apps read system-wide CPU utilisation. Where the kernel counters are " +
            "readable they are used; otherwise this is the average clock-scaling level across cores, " +
            "which tracks load closely but is not the same quantity.",
        0, { it.cpuPct },
    ),
    GPU(
        "gpu", "GPU load", "%", MetricGroup.DEVICE,
        "GPU busy percentage from the graphics driver. Only some chipsets expose it to apps.",
        0, { it.gpuPct },
    ),
    BATTERY(
        "battery", "Battery", "%", MetricGroup.DEVICE,
        "Battery charge level.", 0, { it.batteryPct?.toDouble() },
    ),
    TEMPERATURE(
        "temperature", "Battery temp", "°C", MetricGroup.DEVICE,
        "Battery temperature reported by the fuel gauge.", 1, { it.batteryTempC },
    ),
    RAM(
        "ram", "Memory", "GB", MetricGroup.DEVICE,
        "Memory in use out of total physical memory.",
        2, { it.ramUsedMb?.let { v -> v / 1024.0 } },
        text = { s ->
            val used = s.ramUsedMb
            val total = s.ramTotalMb
            if (used != null && total != null) String.format(Locale.US, "%.1f / %.1f", used / 1024.0, total / 1024.0) else null
        },
    ),
    STORAGE(
        "storage", "Storage", "GB", MetricGroup.DEVICE,
        "Internal storage in use out of total capacity.",
        1, { it.storageUsedMb?.let { v -> v / 1024.0 } },
        text = { s ->
            val used = s.storageUsedMb
            val total = s.storageTotalMb
            if (used != null && total != null) String.format(Locale.US, "%.0f / %.0f", used / 1024.0, total / 1024.0) else null
        },
    ),
    IP(
        "ip", "IP address", "", MetricGroup.DEVICE,
        "Address assigned to the device on the active network.", text = { it.ipAddress },
    );

    /** True when the metric yields a number that can be charted and summarised. */
    val isNumeric: Boolean get() = number != null

    fun value(sample: Sample): Double? = number?.invoke(sample)?.takeIf { it.isFinite() }

    /** Display text without the unit, or null when the reading is unavailable. */
    fun display(sample: Sample): String? {
        text?.invoke(sample)?.let { return it }
        return value(sample)?.let(::format)
    }

    fun format(value: Double): String = String.format(Locale.US, "%.${decimals}f", value)

    fun quality(sample: Sample): Quality? {
        val v = value(sample) ?: return null
        val g = good ?: return null
        val f = fair ?: return null
        return if (higherIsBetter) {
            when {
                v >= g -> Quality.GOOD
                v >= f -> Quality.FAIR
                else -> Quality.POOR
            }
        } else {
            when {
                v <= g -> Quality.GOOD
                v <= f -> Quality.FAIR
                else -> Quality.POOR
            }
        }
    }

    companion object {
        private val byKey = entries.associateBy { it.key }
        fun fromKey(key: String): Metric? = byKey[key]
        val allKeys: Set<String> = byKey.keys
        val defaultOrder: List<String> = entries.map { it.key }
    }
}
