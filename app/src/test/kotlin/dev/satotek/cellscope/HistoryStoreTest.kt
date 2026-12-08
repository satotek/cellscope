package dev.satotek.cellscope

import dev.satotek.cellscope.data.HistoryStore
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.ui.components.ChartWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryStoreTest {
    private fun sample(t: Long, pci: Int? = 1, passive: Boolean = false) =
        SignalSample(t, Rat.LTE, "B3", pci, -90, -10, 10, passive = passive)

    @After fun clear() {
        HistoryStore.attach(null)
        HistoryStore.clear()
    }

    @Test fun fastPollingStillKeepsTheFullHour() {
        // 500 ms is the shortest poll interval; a count cap of 3600 used to cut this to 30 minutes.
        for (i in 0..7200) HistoryStore.add(1, sample(i * 500L))
        val kept = HistoryStore.samples(1)
        assertEquals(HistoryStore.RETENTION_MS, kept.last().t - kept.first().t)
    }

    @Test fun samplesAndEventsOlderThanTheRetentionAreDropped() {
        HistoryStore.add(1, sample(0, pci = 1))
        HistoryStore.add(1, sample(1_000, pci = 2))
        HistoryStore.add(1, sample(1_000 + HistoryStore.RETENTION_MS + 1, pci = 2))
        assertEquals(1, HistoryStore.samples(1).size)
        assertEquals(0, HistoryStore.events(1).size)
    }

    @Test fun eachSimKeepsItsOwnSamplesAndEvents() {
        HistoryStore.add(1, sample(0, pci = 1))
        HistoryStore.add(2, sample(0, pci = 9))
        HistoryStore.add(1, sample(1_000, pci = 1))
        // Interleaving SIMs must not read as a cell change on either one.
        assertEquals(2, HistoryStore.samples(1).size)
        assertEquals(1, HistoryStore.samples(2).size)
        assertTrue(HistoryStore.events(1).isEmpty() && HistoryStore.events(2).isEmpty())
    }

    @Test fun passiveStretchesNeverProduceCellChanges() {
        HistoryStore.add(1, sample(0, pci = 1))
        HistoryStore.add(1, sample(1_000, pci = null, passive = true))
        HistoryStore.add(1, sample(2_000, pci = 1))
        assertTrue(HistoryStore.events(1).isEmpty())
    }

    @Test fun removedSimsLoseTheirHistory() {
        HistoryStore.add(1, sample(0))
        HistoryStore.add(2, sample(0))
        HistoryStore.retain(setOf(2))
        assertTrue(HistoryStore.samples(1).isEmpty())
        assertEquals(1, HistoryStore.samples(2).size)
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
        HistoryStore.add(1, SignalSample(now, Rat.LTE, "B1", 2, -88, -10, 10))
        HistoryStore.hydrate(repo, nowMs = now)

        val restored = HistoryStore.samples(1)
        assertEquals(listOf(now - 20_000L, now - 10_000L, now), restored.map { it.t })
        assertEquals(1, HistoryStore.events(1).size)
        assertEquals("BAND", HistoryStore.events(1).first().kind)
        scope.cancel()
    }

    @Test fun attachedSinkReceivesRecordsAndDetectedCellEvents() = runBlocking {
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 5_000L })
        HistoryStore.attach(repo::enqueue)

        HistoryStore.addRecord(1, SampleRecord(t = 1_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -92))
        HistoryStore.addRecord(1, SampleRecord(t = 2_000L, subId = 1, rat = Rat.NR, band = "n77", pci = 200, rsrp = -85))
        repo.flushNow()

        assertEquals(2, db.samples.size)
        assertEquals(1, db.events.size)
        assertEquals(EventRecord.KIND_RAT_CHANGE, db.events.first().kind)
        scope.cancel()
    }
}
