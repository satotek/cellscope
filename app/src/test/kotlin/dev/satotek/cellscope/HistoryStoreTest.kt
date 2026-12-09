package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEventKind
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.engine.HistoryStore
import dev.satotek.cellscope.ui.components.ChartWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryStoreTest {
    private val history = HistoryStore()

    private fun sample(t: Long, pci: Int? = 1, passive: Boolean = false) =
        SignalSample(t, Rat.LTE, "B3", pci, -90, -10, 10, passive = passive)

    @Test fun fastPollingStillKeepsTheFullHour() {
        // 500 ms is the shortest poll interval; a count cap of 3600 used to cut this to 30 minutes.
        for (i in 0..7200) history.add(1, sample(i * 500L))
        val kept = history.samples(1)
        assertEquals(HistoryStore.RETENTION_MS, kept.last().t - kept.first().t)
    }

    @Test fun samplesAndEventsOlderThanTheRetentionAreDropped() {
        history.add(1, sample(0, pci = 1))
        history.add(1, sample(1_000, pci = 2))
        history.add(1, sample(1_000 + HistoryStore.RETENTION_MS + 1, pci = 2))
        assertEquals(1, history.samples(1).size)
        assertEquals(0, history.events(1).size)
    }

    @Test fun eachSimKeepsItsOwnSamplesAndEvents() {
        history.add(1, sample(0, pci = 1))
        history.add(2, sample(0, pci = 9))
        history.add(1, sample(1_000, pci = 1))
        // Interleaving SIMs must not read as a cell change on either one.
        assertEquals(2, history.samples(1).size)
        assertEquals(1, history.samples(2).size)
        assertTrue(history.events(1).isEmpty() && history.events(2).isEmpty())
    }

    @Test fun passiveStretchesNeverProduceCellChanges() {
        history.add(1, sample(0, pci = 1))
        history.add(1, sample(1_000, pci = null, passive = true))
        history.add(1, sample(2_000, pci = 1))
        assertTrue(history.events(1).isEmpty())
    }

    @Test fun removedSimsLoseTheirHistory() {
        history.add(1, sample(0))
        history.add(2, sample(0))
        history.retain(setOf(2))
        assertTrue(history.samples(1).isEmpty())
        assertEquals(1, history.samples(2).size)
    }

    @Test fun longestChartRangeMatchesTheRetention() {
        assertEquals(HistoryStore.RETENTION_MS, ChartWindows.minutes.last() * 60_000L)
    }

    @Test fun hydrateRestoresDbHistoryAndMergesWithConcurrentLiveSamples() = runBlocking {
        val db = FakeMeasurementDb()
        val now = 2 * HistoryStore.RETENTION_MS
        db.insertBatch(
            listOf(
                // Older than 60 min -> excluded by hydration window.
                SampleRecord(t = now - HistoryStore.RETENTION_MS - 1_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 1, rsrp = -90),
                SampleRecord(t = now - 20_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 1, rsrp = -90),
                SampleRecord(t = now - 10_000L, subId = 1, rat = Rat.LTE, band = "B1", pci = 2, rsrp = -88),
            ),
            emptyList(),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { now })

        // Simulate one live sample arriving before hydration completes.
        history.add(1, SignalSample(now, Rat.LTE, "B1", 2, -88, -10, 10))
        history.hydrate(repo, nowMs = now)

        val restored = history.samples(1)
        assertEquals(listOf(now - 20_000L, now - 10_000L, now), restored.map { it.t })
        assertEquals(1, history.events(1).size)
        assertEquals(CellEventKind.BAND, history.events(1).first().kind)
        scope.cancel()
    }

    @Test fun attachedSinkReceivesRecordsAndDetectedCellEvents() = runBlocking {
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 5_000L })
        history.attach(repo::enqueue)

        history.addRecord(1, SampleRecord(t = 1_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -92))
        history.addRecord(1, SampleRecord(t = 2_000L, subId = 1, rat = Rat.NR, band = "n77", pci = 200, rsrp = -85))
        repo.flushNow()

        assertEquals(2, db.samples.size)
        assertEquals(1, db.events.size)
        assertEquals(EventRecord.KIND_RAT_CHANGE, db.events.first().kind)
        scope.cancel()
    }

    @Test fun alwaysRecordOffKeepsLiveHistoryAndFlushesMemoryOnSessionCreation() = runBlocking {
        val db = FakeMeasurementDb()
        var now = 30 * 60_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(
            db = db,
            ioDispatcher = Dispatchers.Unconfined,
            scope = scope,
            clock = { now },
            alwaysRecord = false,
        )
        history.attach(repo::enqueue)

        // Samples arrive while alwaysRecord is off -> kept in memory for charts, skipped in DB.
        history.addRecord(
            1,
            SampleRecord(t = 20 * 60_000L, subId = 1, cellId = 111L, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -90),
        )
        history.addRecord(
            1,
            SampleRecord(t = 26 * 60_000L, subId = 1, cellId = 222L, rat = Rat.NR, band = "n77", pci = 200, rsrp = -84),
        )
        history.addRecord(
            1,
            SampleRecord(t = 29 * 60_000L, subId = 1, cellId = 222L, rat = Rat.NR, band = "n77", pci = 200, rsrp = -82),
        )
        repo.flushNow()
        assertEquals(3, history.samples(1).size)
        assertEquals(0, db.samples.size)

        // Save recent 5 minutes (25m..30m) flushes only the two in-memory records in range, with full metadata.
        val (recentSamples, recentEvents) = history.takeUnpersistedInRange(25 * 60_000L, now)
        val saved = repo.saveRecent(
            minutes = 5,
            nowMs = now,
            backfillSamples = recentSamples,
            backfillEvents = recentEvents,
        )
        assertEquals(2, saved.sampleCount)
        assertEquals(listOf(222L, 222L), db.samples.map { it.cellId })
        assertEquals(1, db.events.size)

        // Retroactive start (15m -> 15m..30m) backfills only the still-unpersisted 20m sample, without duplicating 26m/29m.
        repo.setRecordingPending(true)
        val (retroSamples, retroEvents) = history.takeUnpersistedInRange(15 * 60_000L, now)
        assertEquals(listOf(20 * 60_000L), retroSamples.map { it.t })
        val started = repo.startRecording(
            retroactiveMinutes = 15,
            startAtMs = 15 * 60_000L,
            backfillSamples = retroSamples,
            backfillEvents = retroEvents,
        )
        assertEquals(3, started.sampleCount)

        // While recording is open, live ticks write through to the DB.
        now = 31 * 60_000L
        history.addRecord(1, SampleRecord(t = now, subId = 1, rat = Rat.NR, band = "n77", pci = 200, rsrp = -80))
        repo.setRecordingPending(false)
        val stopped = repo.stopRecording(endAtMs = now)!!
        assertEquals(4, stopped.sampleCount)

        // After recording stops, new ticks stay memory-only again.
        now = 32 * 60_000L
        history.addRecord(1, SampleRecord(t = now, subId = 1, rat = Rat.NR, band = "n77", pci = 200, rsrp = -79))
        repo.flushNow()
        assertEquals(4, db.samples.size)
        assertEquals(5, history.samples(1).size)
        scope.cancel()
    }

    @Test fun windowIncrementsVersionIsolatesSimsAndReusesUnchangedSnapshots() {
        assertSame(HistoryWindow.EMPTY, history.window(1))

        history.add(1, sample(1_000L, pci = 1))
        val w1 = history.window(1)
        assertTrue(w1.version > 0L)
        assertEquals(1, w1.samples.size)
        // Repeated reads with no mutation reuse the exact same HistoryWindow instance (no copy).
        assertSame(w1, history.window(1))

        // Writing to another SIM must not invalidate SIM 1's cached window.
        history.add(2, sample(1_000L, pci = 9))
        val wSim2 = history.window(2)
        assertSame(w1, history.window(1))
        assertNotEquals(w1.version, wSim2.version)
        assertNotEquals(w1, wSim2)

        // Appending a sample with no cell change bumps version but reuses the events list.
        history.add(1, sample(2_000L, pci = 1))
        val w2 = history.window(1)
        assertTrue(w2.version > w1.version)
        assertNotEquals(w1, w2)
        assertSame(w1.events, w2.events)

        // A handover rebuilds events and bumps version again.
        history.add(1, sample(3_000L, pci = 2))
        val w3 = history.window(1)
        assertTrue(w3.version > w2.version)
        assertNotSame(w2.events, w3.events)
        assertEquals(1, w3.events.size)

        // Clearing returns EMPTY and later writes keep strictly increasing versions.
        history.clear()
        assertSame(HistoryWindow.EMPTY, history.window(1))
        history.add(1, sample(4_000L, pci = 2))
        assertTrue(history.window(1).version > w3.version)
    }

    @Test fun publishedWindowRemainsImmutableAcrossChunkGrowthEvictionAndClear() {
        // Cross multiple 128-element chunks so both head eviction and tail growth are exercised.
        for (i in 0 until 300) history.add(1, sample(i * 1_000L, pci = 1))
        val snapshot = history.window(1)
        val expectedTimestamps = (0 until 300).map { it * 1_000L }

        // Append more samples into the active tail chunk, then trigger front eviction past RETENTION_MS.
        for (i in 300 until 450) history.add(1, sample(i * 1_000L, pci = 1))
        history.add(1, sample(HistoryStore.RETENTION_MS + 200_000L, pci = 2))
        history.clear()

        // The earlier snapshot must still read its original 300 samples untouched.
        assertEquals(300, snapshot.samples.size)
        assertEquals(expectedTimestamps, snapshot.samples.map { it.t })
    }
}
