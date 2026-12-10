package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.ThresholdMetric
import dev.satotek.cellscope.data.stats.StatsAggregator
import org.junit.Assert.assertEquals
import org.junit.Test

class SignalThresholdsTest {
    @Test fun standardThresholdsMatchDriveTestConvention() {
        val t = SignalThresholds.STANDARD
        assertEquals(SignalQuality.GOOD, t.rsrpQuality(-90))
        assertEquals(SignalQuality.FAIR, t.rsrpQuality(-91))
        assertEquals(SignalQuality.FAIR, t.rsrpQuality(-105))
        assertEquals(SignalQuality.POOR, t.rsrpQuality(-106))

        assertEquals(SignalQuality.GOOD, t.rsrqQuality(-10))
        assertEquals(SignalQuality.FAIR, t.rsrqQuality(-15))
        assertEquals(SignalQuality.POOR, t.rsrqQuality(-16))

        assertEquals(SignalQuality.GOOD, t.sinrQuality(13))
        assertEquals(SignalQuality.FAIR, t.sinrQuality(0))
        assertEquals(SignalQuality.POOR, t.sinrQuality(-1))
    }

    @Test fun strictAndLenientShiftQualityBoundaries() {
        assertEquals(SignalQuality.FAIR, SignalThresholds.STRICT.rsrpQuality(-85))
        assertEquals(SignalQuality.GOOD, SignalThresholds.STRICT.rsrpQuality(-80))
        assertEquals(SignalQuality.POOR, SignalThresholds.STRICT.rsrpQuality(-96))

        assertEquals(SignalQuality.GOOD, SignalThresholds.LENIENT.rsrpQuality(-95))
        assertEquals(SignalQuality.FAIR, SignalThresholds.LENIENT.rsrpQuality(-115))
        assertEquals(SignalQuality.POOR, SignalThresholds.LENIENT.rsrpQuality(-116))
    }

    @Test fun rttThresholdsStayFixed() {
        assertEquals(SignalQuality.POOR, SignalThresholds.rttQuality(-1.0))
        assertEquals(SignalQuality.GOOD, SignalThresholds.rttQuality(49.9))
        assertEquals(SignalQuality.FAIR, SignalThresholds.rttQuality(50.0))
        assertEquals(SignalQuality.FAIR, SignalThresholds.rttQuality(119.9))
        assertEquals(SignalQuality.POOR, SignalThresholds.rttQuality(120.0))
    }

    @Test fun statsAggregatorUsesSuppliedThresholds() {
        val samples = listOf(
            SignalSample(t = 0L, rat = Rat.NR, band = "n77", pci = 1, rsrp = -85, rsrq = -9, sinr = 15),
            SignalSample(t = 1000L, rat = Rat.NR, band = "n77", pci = 1, rsrp = -85, rsrq = -9, sinr = 15),
        )
        val std = StatsAggregator.aggregate(samples, emptyList(), 0L..1000L, SignalThresholds.STANDARD)
        val strict = StatsAggregator.aggregate(samples, emptyList(), 0L..1000L, SignalThresholds.STRICT)
        assertEquals(1000L, std.rsrpQuality.goodMs)
        assertEquals(1000L, strict.rsrpQuality.fairMs)
        assertEquals(1000L, std.sinrQuality.goodMs)
        assertEquals(1000L, strict.sinrQuality.fairMs)
    }

    @Test fun unknownKeyFallsBackToStandard() {
        assertEquals(SignalThresholds.STANDARD, SignalThresholds.fromKey(null))
        assertEquals(SignalThresholds.STANDARD, SignalThresholds.fromKey("bogus"))
        assertEquals(SignalThresholds.STRICT, SignalThresholds.fromKey("strict"))
        assertEquals(SignalThresholds.LENIENT, SignalThresholds.fromKey("lenient"))
    }

    @Test fun customBoundsRoundTripAndSurvivePresetSwitches() {
        val custom = SignalThresholds.STANDARD.with(ThresholdMetric.RSRP, good = -85, fair = -100)
        assertEquals(SignalThresholds.CUSTOM_KEY, custom.key)
        assertEquals(custom, SignalThresholds.read("custom", custom.encodeBounds()))
        // A preset key ignores the stored custom bounds.
        assertEquals(SignalThresholds.STRICT, SignalThresholds.read("strict", custom.encodeBounds()))
        assertEquals(SignalQuality.GOOD, custom.rsrpQuality(-85))
        assertEquals(SignalQuality.FAIR, custom.rsrpQuality(-86))
    }

    @Test fun customBoundsStayOrderedAndInRange() {
        val t = SignalThresholds.STANDARD.with(ThresholdMetric.SINR, good = -50, fair = 100)
        assertEquals(30 to 29, t.sinrGood to t.sinrFair)
    }

    @Test fun brokenCustomBoundsFallBack() {
        assertEquals(SignalThresholds.STANDARD.copy(key = "custom"), SignalThresholds.read("custom", "1,2,x"))
        // Reversed pairs are repaired rather than rejected.
        val fixed = SignalThresholds.read("custom", "-110,-90,-10,-15,13,0")
        assertEquals(true, fixed.rsrpGood > fixed.rsrpFair)
    }
}
