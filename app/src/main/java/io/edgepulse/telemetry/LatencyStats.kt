package io.edgepulse.telemetry

import kotlin.math.abs
import kotlin.math.ceil

data class LatencySummary(
    val lastMs: Double?,
    val medianMs: Double?,
    val p95Ms: Double?,
    val jitterMs: Double?,
    val lossPct: Double?,
)

/**
 * Sliding window of probe outcomes. A null entry is a probe that got no reply.
 * Not thread-safe; the prober confines it to one coroutine and publishes immutable summaries.
 */
class LatencyWindow(private val capacity: Int = 50) {

    init {
        require(capacity > 0)
    }

    private val window = ArrayDeque<Double?>(capacity)

    fun add(rttMs: Double?) {
        if (window.size == capacity) window.removeFirst()
        window.addLast(rttMs?.takeIf { it.isFinite() && it >= 0.0 })
    }

    fun clear() = window.clear()

    fun summary(): LatencySummary {
        if (window.isEmpty()) return LatencySummary(null, null, null, null, null)
        val replies = window.filterNotNull()
        val sorted = replies.sorted()
        val diffs = replies.zipWithNext { a, b -> abs(b - a) }
        return LatencySummary(
            lastMs = window.last(),
            medianMs = percentile(sorted, 50.0),
            p95Ms = percentile(sorted, 95.0),
            jitterMs = if (diffs.isEmpty()) null else diffs.average(),
            lossPct = 100.0 * (window.size - replies.size) / window.size,
        )
    }

    companion object {
        /** Nearest-rank percentile of an ascending list. */
        fun percentile(sorted: List<Double>, p: Double): Double? {
            if (sorted.isEmpty()) return null
            val rank = ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }
    }
}
