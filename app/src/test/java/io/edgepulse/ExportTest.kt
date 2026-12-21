package io.edgepulse

import io.edgepulse.data.SessionEntity
import io.edgepulse.data.SessionRepository
import io.edgepulse.export.Csv
import io.edgepulse.export.ExportManager
import io.edgepulse.export.JsonSessionWriter
import io.edgepulse.export.SessionStats
import io.edgepulse.model.Metric
import io.edgepulse.model.Quality
import io.edgepulse.model.Sample
import io.edgepulse.model.Transport
import io.edgepulse.remote.FtpUploader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import java.time.ZoneOffset

class ExportTest {

    private val sample = Sample(
        timestamp = 1_700_000_000_000,
        transport = Transport.WIFI,
        networkName = "Lab, \"5G\"",
        rat = "Wi-Fi 6",
        rttMs = 12.3456,
        rsrp = -97.0,
        probeTarget = "1.1.1.1:443",
        probeStatus = "SYN-ACK",
        ramUsedMb = 2048,
        ramTotalMb = 8192,
    )

    @Test
    fun `csv fields are quoted and formula-safe`() {
        assertEquals("plain", Csv.escape("plain"))
        assertEquals("\"a,b\"", Csv.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", Csv.escape("say \"hi\""))
        assertEquals("\"line\nbreak\"", Csv.escape("line\nbreak"))
        assertEquals("'=SUM(A1)", Csv.escape("=SUM(A1)"))
        assertEquals("-97", Csv.escape("-97"))     // negative readings must stay numeric
        // Free text from other people (an access point's name) is guarded more strictly.
        assertEquals("'-1+cmd", Csv.escape("-1+cmd", text = true))
        assertEquals("'\tx", Csv.escape("\tx", text = true))
        assertEquals("Lab", Csv.escape("Lab", text = true))
    }

    @Test
    fun `csv numbers use a dot and no padding`() {
        assertEquals("12.346", Csv.number(12.3456))
        assertEquals("-97", Csv.number(-97.0))
        assertEquals("0.5", Csv.number(0.5))
        assertEquals("100", Csv.number(100.0))
    }

    @Test
    fun `csv row lines up with its header`() {
        val metrics = listOf(Metric.RTT, Metric.RSRP, Metric.PROBE, Metric.RAM)
        val header = Csv.header(metrics).split(",")
        assertEquals(listOf("time", "timestamp_ms", "transport", "network", "rat", "rtt_ms", "rsrp_dbm", "probe", "ram_gb"), header.take(9))
        val row = Csv.row(sample, metrics, ZoneOffset.UTC)
        assertTrue(row.startsWith("2023-11-14T22:13:20Z,1700000000000,WIFI,\"Lab, \"\"5G\"\"\",Wi-Fi 6,12.346,-97,1.1.1.1:443 · SYN-ACK,2,"))
        // The quoted network name contains one comma; every other field is comma-free here.
        assertEquals(header.size + 1, row.split(",").size)
        val hostile = Csv.row(sample.copy(networkName = "-2+3", wifiSsid = "=HYPERLINK(1)"), metrics, ZoneOffset.UTC)
        assertTrue(hostile.contains(",'-2+3,"))
        assertTrue(hostile.endsWith(",'=HYPERLINK(1)"))
        assertTrue("numeric cells keep their sign", hostile.contains(",-97,"))
    }

    @Test
    fun `column names carry units`() {
        assertEquals("loss_pct", Csv.columnName(Metric.LOSS))
        assertEquals("temperature_c", Csv.columnName(Metric.TEMPERATURE))
        assertEquals("band", Csv.columnName(Metric.BAND))
        assertEquals("throughput_mbps", Csv.columnName(Metric.TOTAL))
    }

    @Test
    fun `json session document round-trips`() {
        val out = StringWriter()
        val session = SessionEntity(
            id = 7, name = "Drive \"test\"", startedAt = 1_700_000_000_000, endedAt = 1_700_000_060_000,
            sampleCount = 2, intervalMs = 1000, probeTarget = "1.1.1.1:443", deviceId = "UE-1",
        )
        JsonSessionWriter(out).apply {
            begin(session, "2.0.0")
            sample(sample)
            sample(sample.copy(timestamp = sample.timestamp + 1000, rttMs = null))
            end()
        }
        val doc = Json.parseToJsonElement(out.toString()).jsonObject
        assertEquals("edgepulse.session", doc["format"]!!.jsonPrimitive.content)
        assertEquals("Drive \"test\"", doc["session"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val samples = doc["samples"]!!.jsonArray
        assertEquals(2, samples.size)
        val decoded = SessionRepository.json.decodeFromString(Sample.serializer(), samples[0].toString())
        assertEquals(sample, decoded)
        assertFalse("nulls are omitted", samples[1].jsonObject.containsKey("rttMs"))
    }

    @Test
    fun `unknown fields in stored samples are ignored`() {
        val decoded = SessionRepository.json.decodeFromString(Sample.serializer(), """{"timestamp":5,"futureField":1}""")
        assertEquals(5, decoded.timestamp)
        assertEquals(Transport.NONE, decoded.transport)
    }

    @Test
    fun `session stats summarise and downsample`() {
        val stats = SessionStats(expectedSamples = 1000, buckets = 10)
        repeat(1000) { i -> stats.add(Sample(timestamp = i.toLong(), rttMs = if (i in 100..199) null else i.toDouble())) }
        val rtt = stats.stats.getValue(Metric.RTT)
        assertEquals(900, rtt.count)
        assertEquals(0.0, rtt.min, 1e-9)
        assertEquals(999.0, rtt.max, 1e-9)
        val series = stats.series(Metric.RTT)
        assertEquals(10, series.size)
        assertEquals(49.5, series[0]!!, 1e-9)
        assertNull("a bucket with no readings is a gap", series[1])
        assertEquals(949.5, series[9]!!, 1e-9)
        assertEquals(0L, stats.firstTimestamp)
        assertEquals(999L, stats.lastTimestamp)
    }

    @Test
    fun `short sessions keep one bucket per reading`() {
        val stats = SessionStats(expectedSamples = 3, buckets = 10)
        listOf(1.0, 2.0, 3.0).forEachIndexed { i, v -> stats.add(Sample(timestamp = i.toLong(), rttMs = v)) }
        assertEquals(listOf(1.0, 2.0, 3.0), stats.series(Metric.RTT))
    }

    @Test
    fun `more samples than expected never overflow`() {
        val stats = SessionStats(expectedSamples = 2, buckets = 4)
        repeat(50) { stats.add(Sample(timestamp = it.toLong(), rttMs = 1.0)) }
        assertEquals(50, stats.stats.getValue(Metric.RTT).count)
    }

    @Test
    fun `file names are sanitised`() {
        assertEquals("Session 2026-12-20 21.18.43", ExportManager.safeName("Session 2026-12-20 21.18.43"))
        assertEquals("walk_test_1", ExportManager.safeName("walk/test:1"))
        assertEquals("_.._etc_passwd", ExportManager.safeName("../../etc/passwd"))
        assertEquals("session", ExportManager.safeName("  "))
        assertFalse(ExportManager.safeName("../x").contains('/'))
    }

    @Test
    fun `metric catalogue is consistent`() {
        assertEquals(Metric.entries.size, Metric.allKeys.size)
        Metric.entries.forEach { metric ->
            assertEquals(metric, Metric.fromKey(metric.key))
            assertTrue(metric.key.matches(Regex("[a-z0-9_]+")))
            assertTrue(metric.description.isNotBlank())
        }
        assertEquals(Metric.entries.size, Metric.entries.map(Csv::columnName).toSet().size)
    }

    @Test
    fun `metric quality and display`() {
        assertEquals(Quality.GOOD, Metric.RSRP.quality(Sample(0, rsrp = -85.0)))
        assertEquals(Quality.FAIR, Metric.RSRP.quality(Sample(0, rsrp = -100.0)))
        assertEquals(Quality.POOR, Metric.RSRP.quality(Sample(0, rsrp = -118.0)))
        assertEquals(Quality.GOOD, Metric.RTT.quality(Sample(0, rttMs = 20.0)))
        assertEquals(Quality.POOR, Metric.RTT.quality(Sample(0, rttMs = 400.0)))
        assertNull(Metric.RTT.quality(Sample(0)))
        assertNull(Metric.RSRP.display(Sample(0)))
        assertEquals("-85", Metric.RSRP.display(Sample(0, rsrp = -85.0)))
        assertEquals("2.0 / 8.0", Metric.RAM.display(sample))
        assertNull(Metric.TOTAL.value(Sample(0, totalMbps = Double.NaN)))
    }

    @Test
    fun `ftp payload is valid json`() {
        val payload = FtpUploader.latestPayload("UE \"1\"", "host", listOf(sample), now = 42)
        val doc = Json.parseToJsonElement(payload).jsonObject
        assertEquals("UE \"1\"", doc["device_id"]!!.jsonPrimitive.content)
        assertEquals(42L, doc["transmission_timestamp"]!!.jsonPrimitive.content.toLong())
        assertEquals(1, doc["samples"]!!.jsonArray.size)
    }
}
