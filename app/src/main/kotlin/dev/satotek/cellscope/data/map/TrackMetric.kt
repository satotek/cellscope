package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.replay.TrackPoint

/**
 * Colouring metric for the drive track on the map.
 *
 * Numeric metrics map values through [SignalThresholds] (and fixed RTT / throughput bands) to
 * good / fair / poor colours. Categorical metrics ([BAND], [PCI]) hash each distinct value into
 * a fixed palette so the same band or cell keeps the same colour across sessions.
 */
enum class TrackMetric(val key: String, val isCategorical: Boolean = false) {
    RSRP("rsrp"),
    SINR("sinr"),
    RSRQ("rsrq"),
    RTT("rtt"),
    THROUGHPUT("throughput"),
    BAND("band", isCategorical = true),
    PCI("pci", isCategorical = true),
    ;

    companion object {
        /**
         * Downlink throughput bands for live TrafficStats samples:
         * - Good: >= 20 Mbps (active high-rate download, 4K streaming, or speed test)
         * - Fair: >= 5 Mbps (smooth HD video or interactive browsing)
         * - Poor: < 5 Mbps (idle, low rate, or congested link)
         */
        const val THROUGHPUT_GOOD_BPS = 20_000_000L
        const val THROUGHPUT_FAIR_BPS = 5_000_000L
        const val THROUGHPUT_GOOD_MBPS = 20
        const val THROUGHPUT_FAIR_MBPS = 5

        fun throughputQuality(rxBps: Long): SignalQuality = when {
            rxBps >= THROUGHPUT_GOOD_BPS -> SignalQuality.GOOD
            rxBps >= THROUGHPUT_FAIR_BPS -> SignalQuality.FAIR
            else -> SignalQuality.POOR
        }

        fun fromKey(key: String?): TrackMetric = entries.firstOrNull { it.key == key } ?: RSRP
    }
}

/** Semantic colours used to resolve a [TrackPoint] into an ARGB colour for the active theme. */
data class TrackMetricPalette(
    val good: Int,
    val fair: Int,
    val poor: Int,
    val none: Int,
    val dark: Boolean,
) {
    fun quality(q: SignalQuality): Int = when (q) {
        SignalQuality.GOOD -> good
        SignalQuality.FAIR -> fair
        SignalQuality.POOR -> poor
    }
}

data class TrackLegendItem(
    val colorArgb: Int,
    val label: String,
)

data class TrackLegend(
    val items: List<TrackLegendItem>,
    val overflowCount: Int = 0,
)

object TrackColorMapper {
    // Twelve perceptually separated hues tuned for contrast on dark and light basemaps.
    internal val DARK_CATEGORICAL_PALETTE = intArrayOf(
        0xFF3DDC97.toInt(), // emerald
        0xFF64B5F6.toInt(), // sky
        0xFFFFC857.toInt(), // amber
        0xFFFF7070.toInt(), // coral
        0xFFB39DFF.toInt(), // violet
        0xFF4DD0E1.toInt(), // cyan
        0xFFFF8AD8.toInt(), // pink
        0xFFC5E164.toInt(), // lime
        0xFFFFA36E.toInt(), // tangerine
        0xFF8C9EFF.toInt(), // indigo
        0xFF80CBC4.toInt(), // teal
        0xFFF48FB1.toInt(), // rose
    )

    internal val LIGHT_CATEGORICAL_PALETTE = intArrayOf(
        0xFF0E8A5A.toInt(), // emerald
        0xFF1565C0.toInt(), // sky
        0xFFB26A00.toInt(), // amber
        0xFFC62828.toInt(), // coral
        0xFF5E35B1.toInt(), // violet
        0xFF00838F.toInt(), // cyan
        0xFFAD1457.toInt(), // pink
        0xFF558B2F.toInt(), // lime
        0xFFD84315.toInt(), // tangerine
        0xFF283593.toInt(), // indigo
        0xFF00695C.toInt(), // teal
        0xFFC2185B.toInt(), // rose
    )

    /** Resolves a categorical identifier to a deterministic palette entry via 32-bit FNV-1a. */
    fun categoricalColor(key: String, dark: Boolean): Int {
        val colors = if (dark) DARK_CATEGORICAL_PALETTE else LIGHT_CATEGORICAL_PALETTE
        val idx = (fnv1a32(key).toLong() and 0xFFFF_FFFFL) % colors.size.toLong()
        return colors[idx.toInt()]
    }

    fun bandColor(band: String, dark: Boolean): Int = categoricalColor("band:$band", dark)

    fun pciColor(pci: Int, dark: Boolean): Int = categoricalColor("pci:$pci", dark)

    fun colorFor(
        point: TrackPoint,
        metric: TrackMetric,
        thresholds: SignalThresholds,
        palette: TrackMetricPalette,
    ): Int = when (metric) {
        TrackMetric.RSRP -> point.rsrp?.let { palette.quality(thresholds.rsrpQuality(it)) } ?: palette.none
        TrackMetric.SINR -> point.sinr?.let { palette.quality(thresholds.sinrQuality(it)) } ?: palette.none
        TrackMetric.RSRQ -> point.rsrq?.let { palette.quality(thresholds.rsrqQuality(it)) } ?: palette.none
        TrackMetric.RTT -> point.rttMs?.let { palette.quality(SignalThresholds.rttQuality(it)) } ?: palette.none
        TrackMetric.THROUGHPUT -> point.rxBps?.let { palette.quality(TrackMetric.throughputQuality(it)) } ?: palette.none
        TrackMetric.BAND -> point.band?.let { bandColor(it, palette.dark) } ?: palette.none
        TrackMetric.PCI -> point.pci?.let { pciColor(it, palette.dark) } ?: palette.none
    }

    fun legend(
        points: List<TrackPoint>,
        metric: TrackMetric,
        thresholds: SignalThresholds,
        palette: TrackMetricPalette,
        maxCategories: Int = 6,
    ): TrackLegend = when (metric) {
        TrackMetric.RSRP -> TrackLegend(
            listOf(
                TrackLegendItem(palette.good, "≥ ${signed(thresholds.rsrpGood)}"),
                TrackLegendItem(palette.fair, "≥ ${signed(thresholds.rsrpFair)}"),
                TrackLegendItem(palette.poor, "< ${signed(thresholds.rsrpFair)} dBm"),
            ),
        )

        TrackMetric.SINR -> TrackLegend(
            listOf(
                TrackLegendItem(palette.good, "≥ ${signed(thresholds.sinrGood)}"),
                TrackLegendItem(palette.fair, "≥ ${signed(thresholds.sinrFair)}"),
                TrackLegendItem(palette.poor, "< ${signed(thresholds.sinrFair)} dB"),
            ),
        )

        TrackMetric.RSRQ -> TrackLegend(
            listOf(
                TrackLegendItem(palette.good, "≥ ${signed(thresholds.rsrqGood)}"),
                TrackLegendItem(palette.fair, "≥ ${signed(thresholds.rsrqFair)}"),
                TrackLegendItem(palette.poor, "< ${signed(thresholds.rsrqFair)} dB"),
            ),
        )

        TrackMetric.RTT -> TrackLegend(
            listOf(
                TrackLegendItem(palette.good, "< ${SignalThresholds.RTT_GOOD_MS}"),
                TrackLegendItem(palette.fair, "< ${SignalThresholds.RTT_FAIR_MS}"),
                TrackLegendItem(palette.poor, "≥ ${SignalThresholds.RTT_FAIR_MS} ms"),
            ),
        )

        TrackMetric.THROUGHPUT -> TrackLegend(
            listOf(
                TrackLegendItem(palette.good, "≥ ${TrackMetric.THROUGHPUT_GOOD_MBPS}"),
                TrackLegendItem(palette.fair, "≥ ${TrackMetric.THROUGHPUT_FAIR_MBPS}"),
                TrackLegendItem(palette.poor, "< ${TrackMetric.THROUGHPUT_FAIR_MBPS} Mbps"),
            ),
        )

        TrackMetric.BAND -> {
            val counts = HashMap<String, Int>()
            for (p in points) {
                val b = p.band ?: continue
                counts[b] = (counts[b] ?: 0) + 1
            }
            val ordered = counts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            val shown = ordered.take(maxCategories).map { (b, _) ->
                TrackLegendItem(bandColor(b, palette.dark), b)
            }
            TrackLegend(shown, (ordered.size - shown.size).coerceAtLeast(0))
        }

        TrackMetric.PCI -> {
            val counts = HashMap<Int, Int>()
            for (p in points) {
                val pci = p.pci ?: continue
                counts[pci] = (counts[pci] ?: 0) + 1
            }
            val ordered = counts.entries
                .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            val shown = ordered.take(maxCategories).map { (pci, _) ->
                TrackLegendItem(pciColor(pci, palette.dark), "PCI $pci")
            }
            TrackLegend(shown, (ordered.size - shown.size).coerceAtLeast(0))
        }
    }

    private fun signed(v: Int): String = if (v < 0) "−${-v}" else "$v"

    /** Explicit 32-bit FNV-1a hash so categorical colours stay stable across runtimes. */
    internal fun fnv1a32(s: String): Int {
        var h = 0x811c9dc5.toInt()
        for (i in s.indices) {
            h = h xor s[i].code
            h *= 0x01000193
        }
        return h
    }
}
