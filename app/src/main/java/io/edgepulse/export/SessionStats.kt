package io.edgepulse.export

import io.edgepulse.model.Metric
import io.edgepulse.model.Sample

class MetricStats {
    var count = 0
        private set
    var min = Double.POSITIVE_INFINITY
        private set
    var max = Double.NEGATIVE_INFINITY
        private set
    private var sum = 0.0

    val mean: Double get() = if (count == 0) Double.NaN else sum / count

    fun add(value: Double) {
        count++
        sum += value
        if (value < min) min = value
        if (value > max) max = value
    }
}

/**
 * Single-pass summary of a session: running statistics per metric plus a fixed-size downsampled
 * series for charting, so memory use does not grow with session length.
 */
class SessionStats(private val expectedSamples: Int, private val buckets: Int = 240) {

    private val numeric = Metric.entries.filter { it.isNumeric }
    val stats: Map<Metric, MetricStats> = numeric.associateWith { MetricStats() }

    private val bucketSum = numeric.associateWith { DoubleArray(buckets) }
    private val bucketCount = numeric.associateWith { IntArray(buckets) }
    private var index = 0

    var firstTimestamp: Long? = null
        private set
    var lastTimestamp: Long? = null
        private set
    val sampleCount: Int get() = index

    fun add(sample: Sample) {
        if (firstTimestamp == null) firstTimestamp = sample.timestamp
        lastTimestamp = sample.timestamp
        val bucket = if (expectedSamples <= buckets) index.coerceAtMost(buckets - 1)
        else (index.toLong() * buckets / expectedSamples).toInt().coerceAtMost(buckets - 1)
        for (metric in numeric) {
            val value = metric.value(sample) ?: continue
            stats.getValue(metric).add(value)
            bucketSum.getValue(metric)[bucket] += value
            bucketCount.getValue(metric)[bucket]++
        }
        index++
    }

    /** Bucket means in time order; a null marks a gap with no readings. */
    fun series(metric: Metric): List<Double?> {
        val sums = bucketSum[metric] ?: return emptyList()
        val counts = bucketCount.getValue(metric)
        val used = if (expectedSamples <= buckets) index.coerceAtMost(buckets) else buckets
        return List(used) { i -> if (counts[i] == 0) null else sums[i] / counts[i] }
    }
}
