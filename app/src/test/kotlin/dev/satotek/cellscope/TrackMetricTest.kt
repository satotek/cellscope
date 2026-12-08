package dev.satotek.cellscope

import dev.satotek.cellscope.data.map.MapStyle
import dev.satotek.cellscope.data.map.TrackColorMapper
import dev.satotek.cellscope.data.map.TrackGeoJson
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.map.TrackMetricPalette
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.replay.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.geojson.LineString

class TrackMetricTest {

    private val palette = TrackMetricPalette(
        good = 0xFF00AA00.toInt(),
        fair = 0xFFAAAA00.toInt(),
        poor = 0xFFAA0000.toInt(),
        none = 0xFF888888.toInt(),
        dark = true,
    )

    @Test fun numericMetricsRespectThresholdsAndMissingValues() {
        val thresholds = SignalThresholds.STANDARD
        val goodPt = TrackPoint(
            t = 1L, lat = 35.0, lon = 139.0,
            rsrp = -85, sinr = 18, rsrq = -8, rttMs = 25.0, rxBps = 35_000_000L, band = "n78", pci = 101,
        )
        val fairPt = TrackPoint(
            t = 2L, lat = 35.0, lon = 139.0,
            rsrp = -98, sinr = 5, rsrq = -12, rttMs = 80.0, rxBps = 10_000_000L, band = "B3", pci = 202,
        )
        val poorPt = TrackPoint(
            t = 3L, lat = 35.0, lon = 139.0,
            rsrp = -115, sinr = -4, rsrq = -18, rttMs = 200.0, rxBps = 1_000_000L, band = "B1", pci = 303,
        )
        val lostRttPt = TrackPoint(t = 4L, lat = 35.0, lon = 139.0, rsrp = null, rttMs = -1.0)
        val emptyPt = TrackPoint(t = 5L, lat = 35.0, lon = 139.0, rsrp = null)

        for (m in listOf(TrackMetric.RSRP, TrackMetric.SINR, TrackMetric.RSRQ, TrackMetric.RTT, TrackMetric.THROUGHPUT)) {
            assertEquals("good for $m", palette.good, TrackColorMapper.colorFor(goodPt, m, thresholds, palette))
            assertEquals("fair for $m", palette.fair, TrackColorMapper.colorFor(fairPt, m, thresholds, palette))
            assertEquals("poor for $m", palette.poor, TrackColorMapper.colorFor(poorPt, m, thresholds, palette))
            assertEquals("missing for $m", palette.none, TrackColorMapper.colorFor(emptyPt, m, thresholds, palette))
        }
        assertEquals(palette.poor, TrackColorMapper.colorFor(lostRttPt, TrackMetric.RTT, thresholds, palette))

        // Switching threshold presets changes RSRP/SINR/RSRQ classification.
        assertEquals(
            palette.fair,
            TrackColorMapper.colorFor(goodPt, TrackMetric.RSRP, SignalThresholds.STRICT, palette),
        )
        assertEquals(
            palette.good,
            TrackColorMapper.colorFor(fairPt.copy(rsrp = -95), TrackMetric.RSRP, SignalThresholds.LENIENT, palette),
        )
    }

    @Test fun throughputBandsMatchDocumentedBoundaries() {
        assertEquals(SignalQuality.GOOD, TrackMetric.throughputQuality(20_000_000L))
        assertEquals(SignalQuality.FAIR, TrackMetric.throughputQuality(19_999_999L))
        assertEquals(SignalQuality.FAIR, TrackMetric.throughputQuality(5_000_000L))
        assertEquals(SignalQuality.POOR, TrackMetric.throughputQuality(4_999_999L))
        assertEquals(SignalQuality.POOR, TrackMetric.throughputQuality(0L))
    }

    @Test fun categoricalPaletteIsStableAcrossCallsAndThemes() {
        val darkA1 = TrackColorMapper.bandColor("n78", dark = true)
        val darkA2 = TrackColorMapper.bandColor("n78", dark = true)
        assertEquals(darkA1, darkA2)
        assertTrue(darkA1 in TrackColorMapper.DARK_CATEGORICAL_PALETTE)

        val lightA = TrackColorMapper.bandColor("n78", dark = false)
        assertTrue(lightA in TrackColorMapper.LIGHT_CATEGORICAL_PALETTE)
        assertNotEquals(darkA1, lightA)

        // Same PCI always maps to the same palette slot.
        val pci1 = TrackColorMapper.pciColor(420, dark = true)
        val pci2 = TrackColorMapper.pciColor(420, dark = true)
        assertEquals(pci1, pci2)

        // Distinct values spread across multiple palette entries.
        val distinctColors = (0 until 50).map { TrackColorMapper.pciColor(it, dark = true) }.toSet()
        assertTrue("expected broad spread across palette, got ${distinctColors.size}", distinctColors.size >= 8)
    }

    @Test fun trackLinesCoalesceByResolvedColorAcrossMetrics() {
        val pts = listOf(
            // Both points have different raw rxBps, but both are >= 20 Mbps (GOOD) -> single feature.
            TrackPoint(0L, 35.680, 139.760, -85, rxBps = 25_000_000L, band = "n78", pci = 10),
            TrackPoint(1_000L, 35.681, 139.761, -85, rxBps = 30_000_000L, band = "n78", pci = 10),
            TrackPoint(2_000L, 35.682, 139.762, -85, rxBps = 45_000_000L, band = "n78", pci = 10),
            // Drops to FAIR (8 Mbps) and switches band -> new feature.
            TrackPoint(3_000L, 35.683, 139.763, -85, rxBps = 8_000_000L, band = "B3", pci = 20),
            // Gap > 60s breaks the track even if colour stays the same.
            TrackPoint(70_000L, 35.690, 139.770, -85, rxBps = 8_000_000L, band = "B3", pci = 20),
            TrackPoint(71_000L, 35.691, 139.771, -85, rxBps = 8_000_000L, band = "B3", pci = 20),
        )

        val throughputFc = TrackGeoJson.trackLines(pts, TrackMetric.THROUGHPUT, SignalThresholds.STANDARD, palette)
        val features = throughputFc.features().orEmpty()
        assertEquals(3, features.size)
        assertEquals(MapStyle.hex(palette.good), features[0].getStringProperty(TrackGeoJson.PROP_COLOR))
        assertEquals(3, (features[0].geometry() as LineString).coordinates().size)
        assertEquals(MapStyle.hex(palette.fair), features[1].getStringProperty(TrackGeoJson.PROP_COLOR))
        assertEquals(MapStyle.hex(palette.fair), features[2].getStringProperty(TrackGeoJson.PROP_COLOR))

        val bandFc = TrackGeoJson.trackLines(pts, TrackMetric.BAND, SignalThresholds.STANDARD, palette)
        val bandFeatures = bandFc.features().orEmpty()
        assertEquals(3, bandFeatures.size)
        assertEquals(
            MapStyle.hex(TrackColorMapper.bandColor("n78", dark = true)),
            bandFeatures[0].getStringProperty(TrackGeoJson.PROP_COLOR),
        )
        assertEquals(
            MapStyle.hex(TrackColorMapper.bandColor("B3", dark = true)),
            bandFeatures[1].getStringProperty(TrackGeoJson.PROP_COLOR),
        )
    }

    @Test fun categoricalLegendOrdersByFrequencyAndReportsOverflow() {
        val pts = listOf(
            TrackPoint(1L, 35.0, 139.0, -85, band = "B1", pci = 1),
            TrackPoint(2L, 35.0, 139.0, -85, band = "n78", pci = 2),
            TrackPoint(3L, 35.0, 139.0, -85, band = "n78", pci = 2),
            TrackPoint(4L, 35.0, 139.0, -85, band = "B3", pci = 3),
            TrackPoint(5L, 35.0, 139.0, -85, band = "B19", pci = 4),
        )
        val legend = TrackColorMapper.legend(pts, TrackMetric.BAND, SignalThresholds.STANDARD, palette, maxCategories = 2)
        assertEquals(listOf("n78", "B1"), legend.items.map { it.label })
        assertEquals(2, legend.overflowCount)
    }

    @Test fun metricKeyRoundTripAndFallback() {
        for (m in TrackMetric.entries) {
            assertEquals(m, TrackMetric.fromKey(m.key))
        }
        assertEquals(TrackMetric.RSRP, TrackMetric.fromKey("unknown"))
        assertEquals(TrackMetric.RSRP, TrackMetric.fromKey(null))
    }
}
