package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEventKind
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.replay.LogReader
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class LogReaderSessionTest {

    @Test fun loadSessionBuildsReplaySamplesAndEventsFromDatabase() = runBlocking {
        val db = FakeMeasurementDb()
        val now = 20 * 60_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { now })

        val nb = NbSample(Rat.NR, "n77", 220, 647328, -108, -13, 2)
        repo.enqueue(SampleRecord(t = 19 * 60_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -90, neighbours = listOf(nb)))
        repo.enqueue(SampleRecord(t = 19 * 60_000L, subId = 2, passive = true, rat = Rat.LTE, band = "—", pci = null, rsrp = -102))
        repo.enqueue(SampleRecord(t = 19 * 60_000L + 1_000L, subId = 1, rat = Rat.NR, band = "n77", pci = 220, rsrp = -84))

        val saved = repo.saveRecent(minutes = 5)
        val replay = LogReader.loadSession(repo, saved.id)

        assertEquals(2, replay.samples.size)
        assertEquals(listOf(10, 220), replay.samples.map { it.pci })
        assertEquals(listOf(nb), replay.samples[0].neighbours)
        assertEquals(1, replay.events.size)
        assertEquals(CellEventKind.RAT, replay.events.first().kind)
        scope.cancel()
    }
}
