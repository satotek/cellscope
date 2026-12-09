package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.monitor.MonitorFormatter
import dev.satotek.cellscope.monitor.MonitorLabels
import dev.satotek.cellscope.monitor.BadgeSpec
import dev.satotek.cellscope.monitor.MeterSpec
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalThresholds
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
        good = "Good",
        fair = "Fair",
        poor = "Poor",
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

        assertEquals("n78 · −95 dBm Fair", out.title)
        assertEquals("PCI 123 · SINR 15 dB", out.text)
        assertEquals("Recording", out.subText)
        assertEquals(BadgeSpec("5G", SignalQuality.FAIR), out.badge)
        assertEquals(MeterSpec(-95, SignalThresholds.STANDARD), out.meter)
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
        assertEquals("SINR 15 dB", ratRsrp.text)
        assertEquals("Monitoring", ratRsrp.subText)
        assertNull(ratRsrp.meter)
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

        assertEquals("n78 · −92 dBm Fair", out.title)
        assertEquals("PCI 10 · SINR 15 dB", out.text)
        assertEquals("HUD", out.subText)
        assertNull(out.shortCriticalText)
        assertNull(out.iconSpec)
        assertFalse(out.requestLiveUpdate)
        assertEquals(StopAction.CLOSE_HUD, out.stopAction)
    }

    @Test
    fun outOfServiceSaysSoInsteadOfWaiting() {
        val out = MonitorFormatter.format(
            snapshot = Snapshot(network = NetworkState(serviceState = "OUT_OF_SERVICE", operatorName = "Rakuten")),
            recording = false,
            recordingStartedAtMs = null,
            monitoring = true,
            metric = StatusBarMetric.RAT_RSRP,
            labels = labels,
        )

        assertEquals("Rakuten · Out of service", out.title)
        assertEquals("", out.text)
        assertEquals("No svc", out.shortCriticalText)
        assertTrue(out.metrics.isEmpty())
    }

    @Test
    fun aReportedCellWinsOverAnOutOfServiceState() {
        val out = MonitorFormatter.format(
            snapshot = Snapshot(
                cells = listOf(cell(Rat.LTE, listOf(3), -100, 7)),
                network = NetworkState(serviceState = "OUT_OF_SERVICE"),
            ),
            recording = true,
            recordingStartedAtMs = 0L,
            monitoring = false,
            metric = StatusBarMetric.RAT_RSRP,
            labels = labels,
        )

        assertEquals("4G −100", out.shortCriticalText)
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
        assertEquals("Waiting for signal", out.text)
        assertNull(out.badge)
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

    @Test
    fun titleCarriesOperatorAndBodyOnlyReportedValues() {
        val c = cell(Rat.NR, listOf(78), -85, 7).copy(sinr = 18)
        val snap = Snapshot(
            cells = listOf(c),
            network = dev.satotek.cellscope.data.model.NetworkState(operatorName = "docomo"),
            history = listOf(dev.satotek.cellscope.data.model.SignalSample(t = 0L, rat = Rat.NR, band = "n78", pci = 7, rsrp = -85, rsrq = null, sinr = 18, rxBps = 45_200_000L)),
        )
        val out = MonitorFormatter.format(snap, false, null, true, StatusBarMetric.RAT_RSRP, labels, SignalThresholds.STRICT)
        assertEquals("docomo · n78 · −85 dBm Fair", out.title)
        assertEquals("PCI 7 · SINR 18 dB · ↓ 45.2 Mbps", out.text)
        assertEquals(MeterSpec(-85, SignalThresholds.STRICT), out.meter)
    }

    @Test
    fun newChipMetricsFitSevenCharacters() {
        val c = cell(rat = Rat.LTE, bands = listOf(19), rsrp = -108, pci = 25)
        assertEquals("B19−108", MonitorFormatter.formatShortCriticalText(c, StatusBarMetric.BAND_RSRP))
        assertEquals("B1 −108", MonitorFormatter.formatShortCriticalText(cell(rat = Rat.LTE, bands = listOf(1), rsrp = -108), StatusBarMetric.BAND_RSRP))
        assertEquals("SINR 15", MonitorFormatter.formatShortCriticalText(c, StatusBarMetric.SINR))
        assertEquals("PCI 25", MonitorFormatter.formatShortCriticalText(c, StatusBarMetric.PCI))
        assertEquals("↓12.3M", MonitorFormatter.formatShortCriticalText(c, StatusBarMetric.DOWNLINK, 12_300_000L))
        assertEquals("↓0", MonitorFormatter.formatShortCriticalText(c, StatusBarMetric.DOWNLINK, null))
    }

    @Test
    fun compactRateStaysShort() {
        assertEquals("850k", MonitorFormatter.compactRate(850_000L))
        assertEquals("1.2M", MonitorFormatter.compactRate(1_234_000L))
        assertEquals("123M", MonitorFormatter.compactRate(123_400_000L))
    }

    @Test
    fun signalLevelSplitsFairInHalf() {
        val t = dev.satotek.cellscope.data.model.SignalThresholds.STANDARD
        assertEquals(0, MonitorFormatter.signalLevel(null, t))
        assertEquals(4, MonitorFormatter.signalLevel(-85, t))
        assertEquals(3, MonitorFormatter.signalLevel(-95, t))
        assertEquals(2, MonitorFormatter.signalLevel(-104, t))
        assertEquals(1, MonitorFormatter.signalLevel(-115, t))
    }

    @Test
    fun metricsCarryRsrpSinrAndBand() {
        val m = MonitorFormatter.formatMetrics(cell(rat = Rat.LTE, bands = listOf(19), rsrp = -108), labels)
        assertEquals(listOf("RSRP", "SINR", "Band"), m.map { it.label })
        assertEquals(-108, m[0].intValue)
        assertEquals("dBm", m[0].unit)
        assertEquals("B19", m[2].text)
        assertTrue(MonitorFormatter.formatMetrics(null, labels).isEmpty())
    }
}
