package io.edgepulse

import io.edgepulse.telemetry.Arfcn
import io.edgepulse.telemetry.CpuReader
import io.edgepulse.telemetry.GpuReader
import io.edgepulse.telemetry.LatencyProber
import io.edgepulse.telemetry.LatencyWindow
import io.edgepulse.telemetry.ProbeConfig
import io.edgepulse.telemetry.RadioCollector
import io.edgepulse.telemetry.ThroughputMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryMathTest {

    @Test
    fun `lte earfcn converts to downlink frequency`() {
        assertEquals(2110.0, Arfcn.lteFrequencyMhz(0)!!, 1e-9)       // band 1 lower edge
        assertEquals(1815.0, Arfcn.lteFrequencyMhz(1300)!!, 1e-9)    // band 3
        assertEquals(806.0, Arfcn.lteFrequencyMhz(6300)!!, 1e-9)     // band 20
        assertEquals(2350.0, Arfcn.lteFrequencyMhz(39150)!!, 1e-9)   // band 40
        assertEquals(3, Arfcn.lteBand(1300))
        assertEquals(20, Arfcn.lteBand(6300))
        assertEquals(19, Arfcn.lteBand(6000))
        assertEquals(14, Arfcn.lteBand(5300))
        assertEquals(763.0, Arfcn.lteFrequencyMhz(5330)!!, 1e-9)
        assertNull(Arfcn.lteFrequencyMhz(2700))                      // gap between bands 5 and 7
    }

    @Test
    fun `nr arfcn follows the global raster`() {
        assertEquals(3000.0, Arfcn.nrFrequencyMhz(600_000)!!, 1e-9)
        assertEquals(3500.01, Arfcn.nrFrequencyMhz(633_334)!!, 1e-6)
        assertEquals(778.0, Arfcn.nrFrequencyMhz(155_600)!!, 1e-9)
        assertEquals(24250.08, Arfcn.nrFrequencyMhz(2_016_667)!!, 1e-6)
        assertNull(Arfcn.nrFrequencyMhz(-1))
        assertNull(Arfcn.nrFrequencyMhz(3_279_166))
    }

    @Test
    fun `nr subcarrier spacing follows band duplex and range`() {
        assertEquals(30, Arfcn.nrTypicalScsKhz(78))
        assertEquals(15, Arfcn.nrTypicalScsKhz(28))
        assertEquals(120, Arfcn.nrTypicalScsKhz(258))
        assertNull(Arfcn.nrTypicalScsKhz(0))
    }

    @Test
    fun `latency window summarises replies and loss`() {
        val window = LatencyWindow(capacity = 5)
        assertNull(window.summary().lastMs)
        listOf(10.0, 20.0, null, 40.0, 30.0).forEach(window::add)
        val s = window.summary()
        assertEquals(30.0, s.lastMs!!, 1e-9)
        assertEquals(20.0, s.medianMs!!, 1e-9)      // nearest rank of [10, 20, 30, 40]
        assertEquals(40.0, s.p95Ms!!, 1e-9)
        assertEquals((10.0 + 20.0 + 10.0) / 3, s.jitterMs!!, 1e-9)
        assertEquals(20.0, s.lossPct!!, 1e-9)
    }

    @Test
    fun `latency window evicts oldest and reports a lost last probe`() {
        val window = LatencyWindow(capacity = 3)
        listOf(100.0, 5.0, 6.0, null).forEach(window::add)
        val s = window.summary()
        assertNull(s.lastMs)
        assertEquals(5.0, s.medianMs!!, 1e-9)
        assertEquals(100.0 / 3, s.lossPct!!, 1e-9)
        assertEquals(1.0, s.jitterMs!!, 1e-9)
    }

    @Test
    fun `latency window rejects non-finite values`() {
        val window = LatencyWindow()
        window.add(Double.NaN)
        window.add(-1.0)
        assertEquals(100.0, window.summary().lossPct!!, 1e-9)
    }

    @Test
    fun `throughput is the byte delta over elapsed time`() {
        var rx = 1_000_000L
        var tx = 500_000L
        var time = 0L
        val meter = ThroughputMeter({ rx }, { tx }, { time })
        assertNull(meter.measure())                 // first call only primes the counters
        rx += 1_250_000; tx += 125_000; time += 1_000_000_000
        val rate = meter.measure()!!
        assertEquals(10.0, rate.dlMbps, 1e-9)
        assertEquals(1.0, rate.ulMbps, 1e-9)
        assertEquals(11.0, rate.totalMbps, 1e-9)
        rx += 625_000; time += 500_000_000
        assertEquals(10.0, meter.measure()!!.dlMbps, 1e-9)
    }

    @Test
    fun `throughput is null when counters reset or are unsupported`() {
        var rx = 5_000L
        var time = 0L
        val meter = ThroughputMeter({ rx }, { 0L }, { time })
        meter.measure()
        rx = 100; time += 1_000_000_000
        assertNull(meter.measure())                 // counter went backwards
        rx = -1; time += 1_000_000_000
        assertNull(meter.measure())                 // TrafficStats.UNSUPPORTED
        rx = 200; time += 1_000_000_000
        assertNull(meter.measure())                 // previous reading was unsupported
    }

    @Test
    fun `proc stat usage is derived from deltas`() {
        val first = CpuReader.parseProcStat("cpu  100 0 100 800 0 0 0 0 0 0", 0, 0)!!
        assertEquals(1000, first.total)
        assertEquals(800, first.idle)
        val second = CpuReader.parseProcStat("cpu  150 0 150 900 0 0 0 0 0 0", first.total, first.idle)!!
        assertEquals(50.0, second.percent!!, 1e-9)
        assertNull(CpuReader.parseProcStat("cpu0 1 2 3 4", 0, 0))
        assertNull(CpuReader.parseProcStat("garbage", 0, 0))
    }

    @Test
    fun `kgsl busy ratio`() {
        assertEquals(3.1055, GpuReader.parseKgslBusy("  31128 1002364\n")!!, 1e-3)
        assertEquals(0.0, GpuReader.parseKgslBusy("0 0")!!, 1e-9)
        assertNull(GpuReader.parseKgslBusy("n/a"))
    }

    @Test
    fun `ping output is parsed`() {
        assertEquals(71.1, LatencyProber.parsePingTime("64 bytes from 1.1.1.1: icmp_seq=1 ttl=59 time=71.1 ms")!!, 1e-9)
        assertEquals(1.0, LatencyProber.parsePingTime("64 bytes from 10.0.0.1: icmp_seq=1 ttl=64 time<1 ms")!!, 1e-9)
        assertNull(LatencyProber.parsePingTime("1 packets transmitted, 0 received, 100% packet loss"))
    }

    @Test
    fun `rssnr is normalised to decibels`() {
        assertEquals(12.0, RadioCollector.normaliseRssnr(12)!!, 1e-9)
        assertEquals(12.5, RadioCollector.normaliseRssnr(125)!!, 1e-9)
        assertEquals(-3.0, RadioCollector.normaliseRssnr(-3)!!, 1e-9)
        assertNull(RadioCollector.normaliseRssnr(Int.MAX_VALUE))
    }

    @Test
    fun `probe config validation`() {
        assertTrue(ProbeConfig.isValidHost("1.1.1.1"))
        assertTrue(ProbeConfig.isValidHost("upf-n6.lab.example.com"))
        assertTrue(ProbeConfig.isValidHost("2606:4700:4700::1111"))
        assertFalse(ProbeConfig.isValidHost(""))
        assertFalse(ProbeConfig.isValidHost("host; rm -rf /"))
        assertFalse(ProbeConfig.isValidHost("a b"))
        val c = ProbeConfig(host = "  ", port = 99999, timeoutMs = 1).sanitised()
        assertEquals("1.1.1.1", c.host)
        assertEquals(65535, c.port)
        assertEquals(100, c.timeoutMs)
    }
}
