package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.monitor.QualityColors
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class StatusBarMetricTest {

    @Test fun metricKeysResolveAndFallBackToRatRsrp() {
        StatusBarMetric.entries.forEach { assertEquals(it, StatusBarMetric.fromKey(it.key)) }
        assertEquals(StatusBarMetric.RAT_RSRP, StatusBarMetric.fromKey(null))
        assertEquals(StatusBarMetric.RAT_RSRP, StatusBarMetric.fromKey("bogus"))
    }

    @Test fun styleKeysResolveAndFallBackToChip() {
        assertEquals(StatusBarStyle.CHIP, StatusBarStyle.fromKey("chip"))
        assertEquals(StatusBarStyle.ICON, StatusBarStyle.fromKey("icon"))
        assertEquals(StatusBarStyle.CHIP, StatusBarStyle.fromKey(null))
        assertEquals(StatusBarStyle.CHIP, StatusBarStyle.fromKey("bogus"))
    }

    @Test fun qualityColoursAreDistinctAndMapEveryQuality() {
        assertEquals(QualityColors.GOOD, QualityColors.of(SignalQuality.GOOD))
        assertEquals(QualityColors.FAIR, QualityColors.of(SignalQuality.FAIR))
        assertEquals(QualityColors.POOR, QualityColors.of(SignalQuality.POOR))
        assertEquals(QualityColors.UNKNOWN, QualityColors.of(null))
        assertEquals(
            4,
            setOf(QualityColors.GOOD, QualityColors.FAIR, QualityColors.POOR, QualityColors.UNKNOWN).size,
        )
        assertNotEquals(QualityColors.ON_BADGE, QualityColors.UNKNOWN)
    }
}
