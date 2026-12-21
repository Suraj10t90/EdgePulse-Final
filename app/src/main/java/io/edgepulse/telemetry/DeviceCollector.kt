package io.edgepulse.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import java.io.File

data class DeviceSnapshot(
    val cpuPct: Double? = null,
    val gpuPct: Double? = null,
    val batteryPct: Int? = null,
    val batteryTempC: Double? = null,
    val ramUsedMb: Long? = null,
    val ramTotalMb: Long? = null,
    val storageUsedMb: Long? = null,
    val storageTotalMb: Long? = null,
)

class DeviceCollector(private val context: Context) {

    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val cpu = CpuReader()
    private val gpu = GpuReader()

    fun snapshot(): DeviceSnapshot {
        val memory = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return DeviceSnapshot(
            cpuPct = cpu.read(),
            gpuPct = gpu.read(),
            batteryPct = if (level >= 0 && scale > 0) level * 100 / scale else null,
            batteryTempC = if (tenths != Int.MIN_VALUE) tenths / 10.0 else null,
            ramUsedMb = (memory.totalMem - memory.availMem) / MB,
            ramTotalMb = memory.totalMem / MB,
            storageUsedMb = stat?.let { (it.totalBytes - it.availableBytes) / MB },
            storageTotalMb = stat?.let { it.totalBytes / MB },
        )
    }

    private companion object {
        const val MB = 1024L * 1024L
    }
}

/**
 * System CPU load. /proc/stat gives true utilisation but has been unreadable by apps since
 * Android 8, so the fallback is the mean clock-scaling level across cores.
 */
internal class CpuReader(private val root: File = File("/sys/devices/system/cpu"), private val procStat: File = File("/proc/stat")) {

    private var lastTotal = 0L
    private var lastIdle = 0L
    private var procStatReadable = true
    private val cores: List<Core> by lazy { discoverCores() }

    private class Core(val current: File, val min: Long, val max: Long)

    fun read(): Double? = (if (procStatReadable) fromProcStat() else null) ?: fromFrequencyScaling()

    private fun fromProcStat(): Double? {
        val line = try {
            procStat.bufferedReader().use { it.readLine() }
        } catch (e: Exception) {
            procStatReadable = false
            return null
        } ?: return null
        val usage = parseProcStat(line, lastTotal, lastIdle) ?: return null
        val first = lastTotal == 0L
        lastTotal = usage.total
        lastIdle = usage.idle
        return if (first) null else usage.percent
    }

    private fun fromFrequencyScaling(): Double? {
        if (cores.isEmpty()) return null
        var sum = 0.0
        var count = 0
        for (core in cores) {
            val now = readLong(core.current) ?: continue
            sum += ((now - core.min).toDouble() / (core.max - core.min)).coerceIn(0.0, 1.0)
            count++
        }
        return if (count == 0) null else 100.0 * sum / count
    }

    private fun discoverCores(): List<Core> =
        root.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) }.orEmpty().mapNotNull { dir ->
            val freq = File(dir, "cpufreq")
            val min = readLong(File(freq, "cpuinfo_min_freq")) ?: return@mapNotNull null
            val max = readLong(File(freq, "cpuinfo_max_freq")) ?: return@mapNotNull null
            if (max <= min) null else Core(File(freq, "scaling_cur_freq"), min, max)
        }

    internal data class Usage(val total: Long, val idle: Long, val percent: Double?)

    companion object {
        /** Parses the aggregate "cpu" line of /proc/stat against the previous totals. */
        internal fun parseProcStat(line: String, lastTotal: Long, lastIdle: Long): Usage? {
            val fields = line.trim().split(Regex("\\s+"))
            if (fields.size < 5 || fields[0] != "cpu") return null
            val values = fields.drop(1).map { it.toLongOrNull() ?: return null }
            val idle = values[3] + (values.getOrNull(4) ?: 0L)
            val total = values.take(8).sum()
            val dTotal = total - lastTotal
            val dIdle = idle - lastIdle
            val percent = if (dTotal > 0) (100.0 * (dTotal - dIdle) / dTotal).coerceIn(0.0, 100.0) else null
            return Usage(total, idle, percent)
        }

        internal fun readLong(file: File): Long? = try {
            file.bufferedReader().use { it.readLine() }?.trim()?.toLongOrNull()
        } catch (e: Exception) {
            null
        }
    }
}

/** GPU busy percentage from the Adreno (kgsl) or Mali driver, where the node is app-readable. */
internal class GpuReader {

    private var source: Int = UNKNOWN

    fun read(): Double? {
        if (source == NONE) return null
        if (source == UNKNOWN || source == ADRENO) {
            adreno()?.let { source = ADRENO; return it }
        }
        if (source == UNKNOWN || source == MALI) {
            mali()?.let { source = MALI; return it }
        }
        if (source == UNKNOWN) source = NONE
        return null
    }

    private fun adreno(): Double? = try {
        parseKgslBusy(File("/sys/class/kgsl/kgsl-3d0/gpubusy").readText())
    } catch (e: Exception) {
        null
    }

    private fun mali(): Double? = try {
        File("/sys/class/misc/mali0/device/utilization").readText().trim().toDoubleOrNull()?.coerceIn(0.0, 100.0)
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val UNKNOWN = 0
        private const val ADRENO = 1
        private const val MALI = 2
        private const val NONE = 3

        /** kgsl reports "<busy> <total>" in microseconds for the last sampling period. */
        internal fun parseKgslBusy(text: String): Double? {
            val parts = text.trim().split(Regex("\\s+"))
            if (parts.size < 2) return null
            val busy = parts[0].toLongOrNull() ?: return null
            val total = parts[1].toLongOrNull() ?: return null
            // An idle GPU reports "0 0"; that is a genuine zero, not a missing value.
            return if (total <= 0) 0.0 else (100.0 * busy / total).coerceIn(0.0, 100.0)
        }
    }
}
