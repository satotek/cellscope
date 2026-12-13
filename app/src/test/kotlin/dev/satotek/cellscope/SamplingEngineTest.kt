package dev.satotek.cellscope

import dev.satotek.cellscope.data.location.LocationReading
import dev.satotek.cellscope.data.location.POOR_FIX_PROBE_EVERY_MS
import dev.satotek.cellscope.data.location.POOR_FIX_PROBE_MS
import dev.satotek.cellscope.data.location.POOR_FIX_WINDOW_MS
import dev.satotek.cellscope.data.location.STILL_WINDOW_MS
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.CellEventKind
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSummary
import dev.satotek.cellscope.engine.HistoryStore
import dev.satotek.cellscope.engine.LOCATION_BATCH_MS
import dev.satotek.cellscope.engine.MAX_PENDING_MS
import dev.satotek.cellscope.engine.SamplingEngine
import dev.satotek.cellscope.fakes.FakeLocationSource
import dev.satotek.cellscope.fakes.FakeMotionTrigger
import dev.satotek.cellscope.fakes.FakeSimSource
import dev.satotek.cellscope.fakes.FakeSimSummarySource
import dev.satotek.cellscope.fakes.FakeTelephonySource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The engine's loops run on the test scheduler: the injected clock is the scheduler's virtual time,
 * so a tick is exactly one poll interval and traffic deltas use the same clock as the delays.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SamplingEngineTest {
    private companion object {
        const val INTERVAL_MS = 1_000L

        // Keeps sample timestamps away from zero so history cutoffs stay negative.
        const val CLOCK_BASE = 1_000_000L
    }

    private class Harness(
        testScope: TestScope,
        sims: List<SimInfo>,
        summaries: Map<Int, SimSummary> = emptyMap(),
        pingEnabled: Boolean = false,
        pingProbe: suspend (String) -> Double? = { 20.0 },
        defaultDataSubId: Int = 1,
        mobileBytes: () -> Pair<Long, Long> = { 0L to 0L },
        gpsEnabled: Boolean = false,
        val motion: FakeMotionTrigger? = null,
    ) {
        var pauseWhenStill = true
        val simSource = FakeSimSource(sims)
        val summarySource = FakeSimSummarySource(summaries)
        val locationSource = FakeLocationSource()
        val history = HistoryStore()
        val db = FakeMeasurementDb()
        private val repos = LinkedHashMap<Int, FakeTelephonySource>()
        private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        private val storage = MeasurementRepository(
            db = db,
            ioDispatcher = Dispatchers.Unconfined,
            scope = repoScope,
            clock = { scheduler.currentTime + CLOCK_BASE },
        )
        private val scheduler = testScope.testScheduler

        val engine = SamplingEngine(
            simsRepo = simSource,
            summaryMonitor = summarySource,
            telephonyFactory = { subId -> repo(subId) },
            locationSource = locationSource,
            storage = storage,
            historyStore = history,
            defaultDataSubId = { defaultDataSubId },
            defaultDataSlot = { 0 },
            pollIntervalMs = { INTERVAL_MS },
            pingHost = { "127.0.0.1" },
            pingEnabled = { pingEnabled },
            gpsEnabled = { gpsEnabled },
            gpsPauseWhenStill = { pauseWhenStill },
            motionTrigger = motion,
            rootEnabled = { false },
            setRootEnabledPref = {},
            scope = testScope.backgroundScope,
            clock = { scheduler.currentTime + CLOCK_BASE },
            elapsedRealtime = { scheduler.currentTime },
            mobileBytes = mobileBytes,
            pingProbe = pingProbe,
        )

        fun repo(subId: Int): FakeTelephonySource =
            repos.getOrPut(subId) { FakeTelephonySource(subId) }

        fun start() {
            engine.ensureSampling()
            scheduler.runCurrent()
        }

        fun settle() = scheduler.runCurrent()

        fun tick() {
            scheduler.advanceTimeBy(INTERVAL_MS)
            scheduler.runCurrent()
        }

        fun close() = repoScope.cancel()
    }

    private fun sim(id: Int, dds: Boolean = false) =
        SimInfo(id, id - 1, 0, "SIM $id", false, dds, false)

    private fun servingCell(pci: Int, rsrp: Int = -90, cellId: Long = 987654321L) = CellEntry(
        rat = Rat.LTE,
        registered = true,
        isPrimary = true,
        isSecondary = false,
        mcc = "440",
        mnc = "54",
        operator = "KDDI",
        cellId = cellId,
        gnbOrEnb = 385802L,
        sectorId = 17,
        pci = pci,
        tac = 12345,
        arfcn = 1300,
        bands = listOf(3),
        bandwidthKhz = 20_000,
        dlMhz = 1815.0,
        ulMhz = 1720.0,
        rssi = -75,
        rsrp = rsrp,
        rsrq = -10,
        sinr = 15,
        cqi = 12,
        ta = 4,
        csiRsrp = null,
        csiRsrq = null,
        csiSinr = null,
        level = 4,
        asuLevel = 50,
        timestampNanos = 0L,
    )

    private fun fix(lat: Double = 35.0, lon: Double = 139.0) = LocationReading(lat to lon, accuracyM = 5f)

    private fun fixAt(elapsedMs: Long, lat: Double) = LocationReading(lat to 139.0, accuracyM = 5f, atElapsedMs = elapsedMs)

    @Test
    fun screenOffBatchesFixesAndGivesEachSampleTheFixOfItsMoment() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true)
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            assertEquals(0L, h.locationSource.maxDelayMs)

            h.engine.setScreenOn(false)
            assertEquals(LOCATION_BATCH_MS, h.locationSource.maxDelayMs)
            repeat(3) { h.tick() }
            assertTrue("samples wait for their fixes", h.engine.history.value.samples.isEmpty())

            listOf(1_000L to 35.1, 2_000L to 35.2, 3_000L to 35.3).forEach { (at, lat) -> h.locationSource.emit(fixAt(at, lat)) }
            assertEquals(listOf(35.1, 35.2, 35.3), h.engine.history.value.samples.map { it.lat })
            assertEquals(listOf(1_001_000L, 1_002_000L, 1_003_000L), h.engine.history.value.samples.map { it.t })

            h.engine.setScreenOn(true)
            assertEquals(0L, h.locationSource.maxDelayMs)
        } finally {
            h.close()
        }
    }

    @Test
    fun turningTheScreenOnStoresWaitingSamplesAtOnce() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true)
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.engine.setScreenOn(false)
            h.locationSource.emit(fixAt(0L, 35.0))
            repeat(2) { h.tick() }
            assertTrue(h.engine.history.value.samples.isEmpty())

            h.engine.setScreenOn(true)
            assertEquals("the latest fix stands in for the batch still on its way", listOf(35.0, 35.0), h.engine.history.value.samples.map { it.lat })
            h.tick()
            assertEquals(3, h.engine.history.value.samples.size)
        } finally {
            h.close()
        }
    }

    @Test
    fun aBatchThatNeverComesDoesNotHoldSamplesForever() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true)
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.engine.setScreenOn(false)
            repeat((MAX_PENDING_MS / INTERVAL_MS).toInt() + 2) { h.tick() }
            assertTrue(h.engine.history.value.samples.isNotEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun anOldFixIsNotStampedOnSamplesWithTheScreenOff() = runTest {
        // Seen on a Pixel: GPS paused at a hotel where neither SIM reported a cell, and sixteen
        // hours of samples, the morning train ride included, all took the last fix from the evening.
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger())
        try {
            h.start()
            h.engine.setScreenOn(false)
            h.locationSource.emit(fixAt(0L, 35.0))
            h.stayPut()
            assertFalse(h.locationSource.running)
            repeat((MAX_PENDING_MS / INTERVAL_MS).toInt() + 2) { h.tick() }

            val samples = h.engine.history.value.samples
            assertEquals("a sample next to the fix still gets it", 35.0, samples.first().lat!!, 1e-9)
            assertNull("no cell vouches for the spot: no position", samples.last().lat)
        } finally {
            h.close()
        }
    }

    @Test
    fun aFixThatStoppedComingIsDroppedUnlessTheCellStillMatches() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger())
        try {
            h.pauseWhenStill = false
            h.start()
            h.locationSource.emit(fix())
            repeat((MAX_PENDING_MS / INTERVAL_MS).toInt() + 2) { h.tick() }
            assertNull("GPS on but silent, and no cell seen here", h.engine.history.value.samples.last().lat)

            val withCell = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger())
            try {
                withCell.pauseWhenStill = false
                withCell.repo(1).cells.value = listOf(servingCell(pci = 42))
                withCell.start()
                withCell.locationSource.emit(fix())
                repeat((MAX_PENDING_MS / INTERVAL_MS).toInt() + 2) { withCell.tick() }
                assertEquals("still on the cell seen at the fix", 35.0, withCell.engine.history.value.samples.last().lat!!, 1e-9)
            } finally {
                withCell.close()
            }
        } finally {
            h.close()
        }
    }

    private fun Harness.stayPut() = repeat((STILL_WINDOW_MS / INTERVAL_MS).toInt()) { tick() }

    @Test
    fun gpsPausesWhenStillAndResumesOnMotion() = runTest {
        val motion = FakeMotionTrigger()
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = motion)
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.locationSource.emit(fix())
            h.stayPut()

            assertFalse(h.locationSource.running)
            assertTrue(motion.armed)
            h.tick()
            assertEquals("samples keep the last fix while paused", 35.0 to 139.0, h.engine.history.value.samples.last().let { it.lat to it.lon })

            motion.fire()
            h.settle()
            assertTrue(h.locationSource.running)
            assertFalse(motion.armed)
        } finally {
            h.close()
        }
    }

    @Test
    fun onlyAnUnfamiliarCellWakesPausedGps() = runTest {
        val motion = FakeMotionTrigger()
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = motion)
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42, cellId = 1L))
            h.start()
            h.locationSource.emit(fix())
            h.stayPut()
            assertFalse(h.locationSource.running)

            h.repo(1).cells.value = listOf(servingCell(pci = 43, cellId = 2L))
            h.tick()
            assertTrue("a new cell suggests travel", h.locationSource.running)

            h.locationSource.emit(fix(lat = 35.00001))
            h.stayPut()
            assertFalse("same spot: paused again after one window", h.locationSource.running)

            h.repo(1).cells.value = listOf(servingCell(pci = 42, cellId = 1L))
            h.tick()
            assertFalse("both cells are known here now", h.locationSource.running)
        } finally {
            h.close()
        }
    }

    @Test
    fun theOtherSimsCellWakesGpsAndAnUnconfirmedHeldPositionIsNotStored() = runTest {
        val motion = FakeMotionTrigger()
        val home = servingCell(pci = 7, cellId = 100L)
        val h = Harness(
            this,
            listOf(sim(1, dds = true), sim(2)),
            summaries = mapOf(2 to SimSummary(2, service = "IN_SERVICE", cell = home)),
            gpsEnabled = true,
            motion = motion,
        )
        try {
            // The shown SIM has no service at all; only the other one sees cells.
            h.start()
            h.locationSource.emit(fix())
            h.stayPut()
            assertFalse(h.locationSource.running)
            h.tick()
            assertEquals("the other SIM vouches for the spot", 35.0 to 139.0, h.engine.history.value.samples.last().let { it.lat to it.lon })

            h.summarySource.summaries.value = mapOf(2 to SimSummary(2, service = "IN_SERVICE", cell = servingCell(pci = 8, cellId = 101L)))
            h.tick()
            assertTrue("the other SIM's new cell means travel", h.locationSource.running)
            h.tick()
            assertNull("no fix since leaving: no position", h.engine.history.value.samples.last().lat)

            h.locationSource.emit(fix(lat = 35.1))
            h.tick()
            assertEquals(35.1, h.engine.history.value.samples.last().lat!!, 1e-9)
        } finally {
            h.close()
        }
    }

    @Test
    fun gpsStaysOnWhenPausingIsOffOrUnsupported() = runTest {
        val always = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger()).apply { pauseWhenStill = false }
        val noSensor = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger(available = false))
        try {
            for (h in listOf(always, noSensor)) {
                h.start()
                h.stayPut()
                assertTrue(h.locationSource.running)
            }
        } finally {
            always.close()
            noSensor.close()
        }
    }

    @Test
    fun anOpenMapKeepsGpsOnAndWakesItFromAPause() = runTest {
        val motion = FakeMotionTrigger()
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = motion)
        try {
            h.start()
            h.stayPut()
            assertFalse(h.locationSource.running)

            h.engine.setMapVisible(true)
            h.tick()
            assertTrue("opening the map resumes GPS", h.locationSource.running)
            h.stayPut()
            assertTrue("and keeps it on while shown", h.locationSource.running)

            h.engine.setMapVisible(false)
            h.tick()
            assertFalse("still past the window once the map is closed", h.locationSource.running)
        } finally {
            h.close()
        }
    }

    @Test
    fun turningPausingOffResumesGps() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger())
        try {
            h.start()
            h.stayPut()
            assertFalse("no fix for a whole window also pauses", h.locationSource.running)
            h.pauseWhenStill = false
            h.tick()
            assertTrue(h.locationSource.running)
        } finally {
            h.close()
        }
    }

    @Test
    fun gpsDropsToLowPowerWhileOnlyVagueFixesComeAndProbesAgain() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger())
        try {
            h.start()
            // Walking a hall: every fix moves beyond its own error, so stillness never pauses.
            var lat = 35.0
            fun walk(ms: Long, accuracyM: Float = 100f) = repeat((ms / INTERVAL_MS).toInt()) {
                lat += 0.002
                h.locationSource.emit(LocationReading(lat to 139.0, accuracyM))
                h.tick()
            }
            walk(POOR_FIX_WINDOW_MS)
            assertTrue(h.locationSource.running)
            assertTrue(h.locationSource.lowPower)

            walk(POOR_FIX_PROBE_EVERY_MS)
            assertFalse("probing with GNSS again", h.locationSource.lowPower)
            walk(POOR_FIX_PROBE_MS)
            assertTrue("nothing usable: back to low power", h.locationSource.lowPower)

            walk(POOR_FIX_PROBE_EVERY_MS)
            walk(5_000, accuracyM = 8f)
            walk(POOR_FIX_PROBE_MS)
            assertFalse("outside again: stays on GNSS", h.locationSource.lowPower)
        } finally {
            h.close()
        }
    }

    @Test
    fun vagueFixesKeepGnssWhenAlwaysOnOrTheMapIsOpen() = runTest {
        val always = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger()).apply { pauseWhenStill = false }
        val map = Harness(this, listOf(sim(1, dds = true)), gpsEnabled = true, motion = FakeMotionTrigger())
        try {
            map.engine.setMapVisible(true)
            for (h in listOf(always, map)) {
                h.start()
                repeat((POOR_FIX_WINDOW_MS / INTERVAL_MS).toInt() + 1) {
                    h.locationSource.emit(LocationReading(35.0 + it * 0.002 to 139.0, 100f))
                    h.tick()
                }
                assertTrue(h.locationSource.running)
                assertFalse(h.locationSource.lowPower)
            }
            map.engine.setMapVisible(false)
            map.tick()
            assertTrue("closing the map lets it drop", map.locationSource.lowPower)
        } finally {
            always.close()
            map.close()
        }
    }

    @Test
    fun pollingRecordsOneSamplePerInterval() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)))
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()

            val versions = ArrayList<Long>()
            repeat(3) {
                h.tick()
                versions += h.engine.history.value.version
            }

            val samples = h.engine.history.value.samples
            assertEquals(3, samples.size)
            assertEquals(listOf(1_001_000L, 1_002_000L, 1_003_000L), samples.map { it.t })
            samples.forEach {
                assertEquals(Rat.LTE, it.rat)
                assertEquals("B3", it.band)
                assertEquals(42, it.pci)
                assertEquals(-90, it.rsrp)
            }
            assertTrue(versions[0] < versions[1] && versions[1] < versions[2])
        } finally {
            h.close()
        }
    }

    @Test
    fun trafficDeltaBecomesBitsPerSecond() = runTest {
        var bytes = 0L to 0L
        val h = Harness(this, listOf(sim(1, dds = true)), mobileBytes = { bytes })
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()

            h.tick()
            assertNull(h.engine.history.value.lastSample?.rxBps)

            bytes = 1_000_000L to 250_000L
            h.tick()
            val sample = h.engine.history.value.lastSample!!
            assertEquals(8_000_000L, sample.rxBps)
            assertEquals(2_000_000L, sample.txBps)
        } finally {
            h.close()
        }
    }

    @Test
    fun pingRttAppearsWhenEnabled() = runTest {
        val h = Harness(
            this,
            listOf(sim(1, dds = true)),
            pingEnabled = true,
            pingProbe = { 23.5 },
        )
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.tick()

            assertEquals(23.5, h.engine.history.value.lastSample?.rttMs)
        } finally {
            h.close()
        }
    }

    @Test
    fun rttStaysEmptyWhenPingIsDisabled() = runTest {
        val h = Harness(
            this,
            listOf(sim(1, dds = true)),
            pingEnabled = false,
            pingProbe = { 23.5 },
        )
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.tick()

            assertNull(h.engine.history.value.lastSample?.rttMs)
        } finally {
            h.close()
        }
    }

    @Test
    fun selectedSubFollowsTheDataSimChange() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true), sim(2)))
        try {
            h.start()
            assertEquals(1, h.engine.selectedSub.value)

            h.simSource.update(listOf(sim(1), sim(2, dds = true)))
            h.settle()

            assertEquals(2, h.engine.selectedSub.value)
            assertEquals(2, h.engine.state.value.sim?.subId)
        } finally {
            h.close()
        }
    }

    @Test
    fun userPickedSubOutranksTheDataSimChange() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true), sim(2), sim(3)))
        try {
            h.start()
            h.engine.setSelectedSub(2)
            h.settle()

            h.simSource.update(listOf(sim(1), sim(2), sim(3, dds = true)))
            h.settle()

            assertEquals(2, h.engine.selectedSub.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun selectedSimFallsBackToDataSimWhenItDisappears() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true), sim(2)))
        try {
            h.start()
            h.engine.setSelectedSub(2)
            h.settle()
            assertEquals(2, h.engine.selectedSub.value)

            h.simSource.update(listOf(sim(1, dds = true)))
            h.settle()

            assertEquals(1, h.engine.selectedSub.value)
            assertEquals(1, h.engine.state.value.sim?.subId)
        } finally {
            h.close()
        }
    }

    @Test
    fun eachSimKeepsItsOwnHistoryAcrossSwitches() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true), sim(2)))
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.repo(2).cells.value = listOf(servingCell(pci = 77, rsrp = -110))
            h.start()

            h.tick()
            assertEquals(listOf(42), h.engine.history.value.samples.map { it.pci })

            h.engine.setSelectedSub(2)
            h.settle()
            h.tick()
            assertEquals(listOf(77), h.engine.history.value.samples.map { it.pci })

            h.engine.setSelectedSub(1)
            h.settle()
            assertEquals(listOf(42), h.engine.history.value.samples.map { it.pci })
        } finally {
            h.close()
        }
    }

    @Test
    fun standbySimsGetPassiveSamplesFromSummaries() = runTest {
        val h = Harness(
            this,
            sims = listOf(sim(1, dds = true), sim(2)),
            summaries = mapOf(2 to SimSummary(subId = 2, rat = "LTE", rsrp = -105, rsrq = -12, sinr = 3)),
        )
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.tick()

            val passive = h.history.window(2).samples.single()
            assertTrue(passive.passive)
            assertNull(passive.pci)
            assertEquals(Rat.LTE, passive.rat)
            assertEquals(-105, passive.rsrp)
            assertEquals(1, h.engine.history.value.samples.size)
            assertTrue(h.history.window(2).events.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun standbySampleCarriesTheRegisteredCell() = runTest {
        val camped = servingCell(pci = 352, cellId = 161439556L)
        val h = Harness(
            this,
            sims = listOf(sim(1, dds = true), sim(2)),
            summaries = mapOf(2 to SimSummary(subId = 2, rat = "LTE", rsrp = -105, cell = camped)),
        )
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.tick()

            val passive = h.history.window(2).samples.single()
            assertEquals(352, passive.pci)
            assertEquals(camped.bandLabel, passive.band)
            val record = SampleRecord.fromPassive(passive, subId = 2, slot = 1, simLabel = "B", cell = camped)
            assertEquals(161439556L, record.cellId)
            assertEquals(camped.gnbOrEnb, record.siteId)
            assertEquals(camped.tac, record.tac)
        } finally {
            h.close()
        }
    }

    @Test
    fun standbySimsAreRescannedLessOftenThanTheSelectedOne() = runTest {
        val neighbour = servingCell(pci = 77, rsrp = -112).copy(registered = false, isPrimary = false)
        val h = Harness(
            this,
            sims = listOf(sim(1, dds = true), sim(2)),
            summaries = mapOf(2 to SimSummary(subId = 2, rat = "LTE", rsrp = -105, neighbours = listOf(neighbour))),
        )
        try {
            h.start()
            repeat(6) { h.tick() }

            // The first poll and the one five seconds later, each leaving the selected SIM to its repository.
            assertEquals(listOf(1, 1), h.summarySource.refreshedExcept)
            assertEquals(77, h.history.window(2).samples.last().neighbours.single().pci)
        } finally {
            h.close()
        }
    }

    @Test
    fun aSingleSimIsNeverRescannedAsStandby() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)))
        try {
            h.start()
            repeat(6) { h.tick() }
            assertTrue(h.summarySource.refreshedExcept.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun pciChangeIsRecordedAsCellEvent() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)))
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.tick()

            h.repo(1).cells.value = listOf(servingCell(pci = 43))
            h.settle()
            h.tick()

            val event = h.engine.history.value.events.single()
            assertEquals(CellEventKind.HANDOVER, event.kind)
            assertEquals(42, event.from.pci)
            assertEquals(43, event.to.pci)
        } finally {
            h.close()
        }
    }

    @Test
    fun clearHistoryEmptiesTheWindow() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)))
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.tick()
            h.tick()
            assertTrue(h.engine.history.value.samples.isNotEmpty())

            h.engine.clearHistory()

            assertTrue(h.engine.history.value.samples.isEmpty())
            assertTrue(h.engine.history.value.events.isEmpty())
            assertTrue(h.history.window(1).samples.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun shutdownStopsPolling() = runTest {
        val h = Harness(this, listOf(sim(1, dds = true)))
        try {
            h.repo(1).cells.value = listOf(servingCell(pci = 42))
            h.start()
            h.tick()
            h.tick()
            val before = h.engine.history.value.samples.size

            h.engine.shutdown()
            repeat(3) { h.tick() }

            assertEquals(before, h.engine.history.value.samples.size)
        } finally {
            h.close()
        }
    }
}
