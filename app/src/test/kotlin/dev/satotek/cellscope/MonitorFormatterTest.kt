package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.monitor.MonitorFormatter
import dev.satotek.cellscope.monitor.MonitorLabels
import dev.satotek.cellscope.monitor.StatusBarIconSpec
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StopAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorFormatterTest {

    private val labels = MonitorLabels(
        appName = "CellScope",
        recording = "Recording",
        monitoring = "Monitoring",
        hud = "HUD",
        waiting = "Waiting for signal",
    )

    private fun cell(
        rat: Rat = Rat.NR,
        bands: List<Int> = listOf(78),
        rsrp: Int? = -95,
        pci: Int? = 123,
    ) = CellEntry(
        rat = rat,
        registered = true,
        isPrimary = true,
        isSecondary = false,
        mcc = "440",
        mnc = "10",
        operator = "Carrier",
        cellId = 123456L,
        gnbOrEnb = 100L,
        sectorId = 1,
        pci = pci,
        tac = 1,
        arfcn = 640000,
        bands = bands,
        bandwidthKhz = 100_000,
        dlMhz = 3600.0,
        ulMhz = null,
        rssi = null,
        rsrp = rsrp,
        rsrq = -10,
        sinr = 15,
        cqi = null,
        ta = null,
        csiRsrp = null,
        csiRsrq = null,
        csiSinr = null,
        level = 3,
        asuLevel = null,
        timestampNanos = 1L,
    )

    @Test
    fun statusBarMetricParsesKeysWithFallback() {
        assertEquals(StatusBarMetric.RAT_RSRP, StatusBarMetric.fromKey("rat_rsrp"))
        assertEquals(StatusBarMetric.RSRP, StatusBarMetric.fromKey("rsrp"))
        assertEquals(StatusBarMetric.BAND, StatusBarMetric.fromKey("band"))
        assertEquals(StatusBarMetric.RAT_RSRP, StatusBarMetric.fromKey(null))
        assertEquals(StatusBarMetric.RAT_RSRP, StatusBarMetric.fromKey("unknown"))
    }

    @Test
    fun recordingFormatsLiveValuesAndChronometer() {
        val snap = Snapshot(cells = listOf(cell(Rat.NR, listOf(78), -95, 123)))
        val out = MonitorFormatter.format(
            snapshot = snap,
            recording = true,
            recordingStartedAtMs = 1_700_000_000_000L,
            monitoring = false,
            metric = StatusBarMetric.RAT_RSRP,
            labels = labels,
        )

        assertEquals("5G NR n78 · −95 dBm", out.title)
        assertEquals("PCI 123 · Recording", out.text)
        assertEquals("5G −95", out.shortCriticalText)
        assertEquals(StatusBarIconSpec("5G", "−95"), out.iconSpec)
        assertEquals(1_700_000_000_000L, out.recordingStartedAtMs)
        assertEquals(StopAction.STOP_RECORDING, out.stopAction)
        assertTrue(out.requestLiveUpdate)
    }

    @Test
    fun shortCriticalTextStaysWithinSevenCharsForThreeDigitNegativeRsrp() {
        val snap = Snapshot(cells = listOf(cell(Rat.LTE, listOf(3), -115, 45)))
        val out = MonitorFormatter.format(
            snapshot = snap,
            recording = false,
            recordingStartedAtMs = null,
            monitoring = true,
            metric = StatusBarMetric.RAT_RSRP,
            labels = labels,
        )

        assertEquals("4G −115", out.shortCriticalText)
        assertTrue(out.shortCriticalText!!.length <= 7)
        assertEquals(StatusBarIconSpec("4G", "−115"), out.iconSpec)
        assertNull(out.recordingStartedAtMs)
        assertEquals(StopAction.STOP_MONITORING, out.stopAction)
        assertTrue(out.requestLiveUpdate)
    }

    @Test
    fun rsrpAndBandMetricsFormatAsExpected() {
        val multiBand = Snapshot(cells = listOf(cell(Rat.LTE, listOf(1, 3, 19), -88, 7)))

        val rsrpOut = MonitorFormatter.format(
            snapshot = multiBand,
            recording = false,
            recordingStartedAtMs = null,
            monitoring = true,
            metric = StatusBarMetric.RSRP,
            labels = labels,
        )
        assertEquals("−88", rsrpOut.shortCriticalText)
        assertEquals(StatusBarIconSpec("−88"), rsrpOut.iconSpec)

        val bandOut = MonitorFormatter.format(
            snapshot = multiBand,
            recording = false,
            recordingStartedAtMs = null,
            monitoring = true,
            metric = StatusBarMetric.BAND,
            labels = labels,
        )
        // "B1/B3/B19" exceeds 7 chars, so the chip trims to the primary band.
        assertEquals("B1", bandOut.shortCriticalText)
        assertEquals(StatusBarIconSpec("B1"), bandOut.iconSpec)
    }

    @Test
    fun missingBandAndRsrpFallBackToCompactRat() {
        val bare = Snapshot(cells = listOf(cell(Rat.WCDMA, emptyList(), rsrp = null, pci = null)))

        val ratRsrp = MonitorFormatter.format(bare, false, null, true, StatusBarMetric.RAT_RSRP, labels)
        assertEquals("WCDMA", ratRsrp.title)
        assertEquals("Monitoring", ratRsrp.text)
        assertEquals("3G", ratRsrp.shortCriticalText)
        assertEquals(StatusBarIconSpec("3G"), ratRsrp.iconSpec)

        val band = MonitorFormatter.format(bare, false, null, true, StatusBarMetric.BAND, labels)
        assertEquals("3G", band.shortCriticalText)
        assertEquals(StatusBarIconSpec("3G"), band.iconSpec)
    }

    @Test
    fun overlayOnlyDoesNotRequestLiveUpdateOrStatusBarReadout() {
        val snap = Snapshot(cells = listOf(cell(Rat.NR, listOf(78), -92, 10)))
        val out = MonitorFormatter.format(
            snapshot = snap,
            recording = false,
            recordingStartedAtMs = null,
            monitoring = false,
            metric = StatusBarMetric.RAT_RSRP,
            labels = labels,
        )

        assertEquals("5G NR n78 · −92 dBm", out.title)
        assertEquals("PCI 10 · HUD", out.text)
        assertNull(out.shortCriticalText)
        assertNull(out.iconSpec)
        assertFalse(out.requestLiveUpdate)
        assertEquals(StopAction.CLOSE_HUD, out.stopAction)
    }

    @Test
    fun waitingStateProducesNonEmptyTitleAndNullReadout() {
        val out = MonitorFormatter.format(
            snapshot = Snapshot(),
            recording = true,
            recordingStartedAtMs = 1000L,
            monitoring = false,
            metric = StatusBarMetric.RAT_RSRP,
            labels = labels,
        )

        assertEquals("CellScope", out.title)
        assertEquals("Recording · Waiting for signal", out.text)
        assertNull(out.shortCriticalText)
        assertNull(out.iconSpec)
        assertTrue(out.requestLiveUpdate)
    }

    @Test
    fun unchangedRadioMetricsProduceEqualContentForBatteryDedup() {
        val first = Snapshot(cells = listOf(cell(Rat.NR, listOf(78), -95, 123)), updateCount = 1L)
        val second = Snapshot(cells = listOf(cell(Rat.NR, listOf(78), -95, 123)), updateCount = 2L)

        val a = MonitorFormatter.format(first, true, 5000L, false, StatusBarMetric.RAT_RSRP, labels)
        val b = MonitorFormatter.format(second, true, 5000L, false, StatusBarMetric.RAT_RSRP, labels)
        assertEquals(a, b)
    }
}
