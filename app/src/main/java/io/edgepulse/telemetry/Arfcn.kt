package io.edgepulse.telemetry

/** Channel-number conversions from 3GPP TS 36.101 (LTE) and TS 38.104 (NR). */
object Arfcn {

    private data class LteBand(val band: Int, val fDlLowMhz: Double, val first: Int, val last: Int)

    private val lteBands = listOf(
        LteBand(1, 2110.0, 0, 599),
        LteBand(2, 1930.0, 600, 1199),
        LteBand(3, 1805.0, 1200, 1949),
        LteBand(4, 2110.0, 1950, 2399),
        LteBand(5, 869.0, 2400, 2649),
        LteBand(7, 2620.0, 2750, 3449),
        LteBand(8, 925.0, 3450, 3799),
        LteBand(11, 1475.9, 4750, 4949),
        LteBand(12, 729.0, 5010, 5179),
        LteBand(13, 746.0, 5180, 5279),
        LteBand(14, 758.0, 5280, 5379),
        LteBand(17, 734.0, 5730, 5849),
        LteBand(18, 860.0, 5850, 5999),
        LteBand(19, 875.0, 6000, 6149),
        LteBand(20, 791.0, 6150, 6449),
        LteBand(21, 1495.9, 6450, 6599),
        LteBand(25, 1930.0, 8040, 8689),
        LteBand(26, 859.0, 8690, 9039),
        LteBand(28, 758.0, 9210, 9659),
        LteBand(29, 717.0, 9660, 9769),
        LteBand(30, 2350.0, 9770, 9869),
        LteBand(32, 1452.0, 9920, 10359),
        LteBand(34, 2010.0, 36200, 36349),
        LteBand(38, 2570.0, 37750, 38249),
        LteBand(39, 1880.0, 38250, 38649),
        LteBand(40, 2300.0, 38650, 39649),
        LteBand(41, 2496.0, 39650, 41589),
        LteBand(42, 3400.0, 41590, 43589),
        LteBand(43, 3600.0, 43590, 45589),
        LteBand(46, 5150.0, 46790, 54539),
        LteBand(48, 3550.0, 55240, 56739),
        LteBand(65, 2110.0, 65536, 66435),
        LteBand(66, 2110.0, 66436, 67335),
        LteBand(70, 1995.0, 68336, 68585),
        LteBand(71, 617.0, 68586, 68935),
        LteBand(85, 728.0, 70366, 70545),
    )

    private fun lteBandOf(earfcn: Int): LteBand? = lteBands.firstOrNull { earfcn in it.first..it.last }

    /** Downlink centre frequency in MHz for an LTE EARFCN, or null if the channel is not in the table. */
    fun lteFrequencyMhz(earfcn: Int): Double? =
        lteBandOf(earfcn)?.let { it.fDlLowMhz + 0.1 * (earfcn - it.first) }

    fun lteBand(earfcn: Int): Int? = lteBandOf(earfcn)?.band

    /** Centre frequency in MHz for an NR-ARFCN using the global frequency raster. */
    fun nrFrequencyMhz(nrarfcn: Int): Double? = when (nrarfcn) {
        in 0..599_999 -> nrarfcn * 0.005
        in 600_000..2_016_666 -> 3000.0 + 0.015 * (nrarfcn - 600_000)
        in 2_016_667..3_279_165 -> 24250.08 + 0.06 * (nrarfcn - 2_016_667)
        else -> null
    }

    private val nrTddFr1 = setOf(34, 38, 39, 40, 41, 46, 48, 50, 51, 53, 77, 78, 79, 90, 96)

    /**
     * Standard subcarrier spacing for data channels in an NR band. The configured numerology is
     * not exposed by Android, so this is the conventional value for the band, not a measurement.
     */
    fun nrTypicalScsKhz(band: Int): Int? = when {
        band <= 0 -> null
        band >= 257 -> 120
        band in nrTddFr1 -> 30
        else -> 15
    }
}
