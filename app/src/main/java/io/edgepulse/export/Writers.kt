package io.edgepulse.export

import io.edgepulse.data.SessionEntity
import io.edgepulse.data.SessionRepository
import io.edgepulse.model.Metric
import io.edgepulse.model.Sample
import kotlinx.serialization.json.JsonPrimitive
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Csv {

    /**
     * RFC 4180 quoting. A leading character a spreadsheet would run as a formula is neutralised;
     * for [text] cells (names typed by other people, such as an access point's) that includes a
     * leading minus, which must stay untouched on numeric cells like -95.
     */
    fun escape(field: String, text: Boolean = false): String {
        val risky = if (text) "=+-@\t\r" else "=+@"
        val safe = if (field.isNotEmpty() && field[0] in risky) "'$field" else field
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + safe.replace("\"", "\"\"") + "\""
        } else safe
    }

    fun columnName(metric: Metric): String {
        val unit = when (metric.unit) {
            "" -> ""
            "%" -> "_pct"
            "°C" -> "_c"
            else -> "_" + metric.unit.lowercase(Locale.US)
        }
        return metric.key + unit
    }

    private val fixedColumns = listOf("time", "timestamp_ms", "transport", "network", "rat")
    private val identityColumns = listOf("operator", "plmn", "cell_tech", "nr_mode", "arfcn", "tac", "cell_id", "wifi_ssid")

    fun header(metrics: List<Metric>): String =
        (fixedColumns + metrics.map(::columnName) + identityColumns).joinToString(",")

    fun row(sample: Sample, metrics: List<Metric>, zone: ZoneId = ZoneId.systemDefault()): String {
        val cells = ArrayList<String>(fixedColumns.size + metrics.size + identityColumns.size)
        // Values the app produces itself are quoted as-is; names that come from the network are
        // also guarded against being read as formulas.
        fun plain(value: String?) { cells += escape(value.orEmpty()) }
        fun text(value: String?) { cells += escape(value.orEmpty(), text = true) }
        plain(isoTime(sample.timestamp, zone))
        plain(sample.timestamp.toString())
        plain(sample.transport.name)
        text(sample.networkName)
        text(sample.rat)
        for (metric in metrics) {
            if (metric.isNumeric) plain(metric.value(sample)?.let(::number)) else text(metric.display(sample))
        }
        text(sample.operator)
        plain(sample.plmn)
        plain(sample.cellTech)
        plain(sample.nrMode)
        plain(sample.arfcn?.toString())
        plain(sample.tac?.toString())
        plain(sample.cellId?.toString())
        text(sample.wifiSsid)
        return cells.joinToString(",")
    }

    /** Up to three decimals, without trailing zeros, always with a dot as the separator. */
    fun number(value: Double): String {
        val text = String.format(Locale.US, "%.3f", value)
        return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
    }

    private val iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun isoTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        iso.format(Instant.ofEpochMilli(epochMs).atZone(zone))
}

/** Writes a session as one JSON document, streaming the samples array. */
class JsonSessionWriter(private val out: Writer) {

    private var first = true

    fun begin(session: SessionEntity, appVersion: String) {
        out.write("{\"format\":\"edgepulse.session\",\"version\":1,")
        out.write("\"app_version\":${quote(appVersion)},")
        out.write("\"session\":{")
        out.write("\"name\":${quote(session.name)},")
        out.write("\"device_id\":${quote(session.deviceId)},")
        out.write("\"started_at\":${quote(Csv.isoTime(session.startedAt))},")
        out.write("\"ended_at\":${session.endedAt?.let { quote(Csv.isoTime(it)) } ?: "null"},")
        out.write("\"interval_ms\":${session.intervalMs},")
        out.write("\"probe_target\":${quote(session.probeTarget)},")
        out.write("\"sample_count\":${session.sampleCount}")
        out.write("},\"samples\":[")
    }

    fun sample(sample: Sample) {
        if (!first) out.write(",")
        first = false
        out.write("\n")
        out.write(SessionRepository.json.encodeToString(Sample.serializer(), sample))
    }

    fun end() {
        out.write("\n]}\n")
    }

    private fun quote(text: String) = JsonPrimitive(text).toString()
}
