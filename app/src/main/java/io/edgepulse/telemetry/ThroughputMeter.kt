package io.edgepulse.telemetry

data class Throughput(val dlMbps: Double, val ulMbps: Double) {
    val totalMbps: Double get() = dlMbps + ulMbps
}

/**
 * Converts cumulative byte counters into rates. The counter source and clock are injected so the
 * arithmetic can be tested; in production they are TrafficStats and the monotonic clock.
 */
class ThroughputMeter(
    private val rxBytes: () -> Long,
    private val txBytes: () -> Long,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastTime = 0L

    /** Rate since the previous call, or null on the first call or when counters are unsupported or reset. */
    @Synchronized
    fun measure(): Throughput? {
        val rx = rxBytes()
        val tx = txBytes()
        val now = nanoTime()
        val previousRx = lastRx
        val previousTx = lastTx
        val elapsedNs = now - lastTime
        lastRx = rx
        lastTx = tx
        lastTime = now
        if (rx < 0 || tx < 0 || previousRx < 0 || previousTx < 0) return null
        if (elapsedNs <= 0 || rx < previousRx || tx < previousTx) return null
        val seconds = elapsedNs / 1e9
        return Throughput(
            dlMbps = (rx - previousRx) * 8.0 / 1e6 / seconds,
            ulMbps = (tx - previousTx) * 8.0 / 1e6 / seconds,
        )
    }

    @Synchronized
    fun reset() {
        lastRx = -1L
        lastTx = -1L
    }
}
