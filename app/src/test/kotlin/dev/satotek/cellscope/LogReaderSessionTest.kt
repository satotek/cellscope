package dev.satotek.cellscope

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
        assertEquals("RAT", replay.events.first().kind)
        scope.cancel()
    }

    @Test fun listLegacyFilesPairsCsvWithJsonlAndIncludesStandaloneJsonl() {
        val dir = File(System.getProperty("java.io.tmpdir"), "cellscope-legacy-test-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val pairedCsv = File(dir, "cellscope-20260101-000001.csv").apply { writeText("a\n"); setLastModified(1_000L) }
            val pairedJsonl = File(dir, "cellscope-20260101-000001.jsonl").apply { writeText("{}\n"); setLastModified(1_000L) }
            val csvOnly = File(dir, "cellscope-20260101-000002.csv").apply { writeText("a\n"); setLastModified(2_000L) }
            val jsonlOnly = File(dir, "cellscope-20260101-000003.jsonl").apply { writeText("{}\n"); setLastModified(3_000L) }
            File(dir, "ignore.txt").writeText("ignored")

            val list = LogReader.listLegacyFiles(dir)
            assertEquals(3, list.size)

            assertEquals(jsonlOnly.name, list[0].primary.name)
            assertTrue(list[0].hasJsonl)
            assertEquals("application/x-ndjson", list[0].mime)

            assertEquals(csvOnly.name, list[1].primary.name)
            assertFalse(list[1].hasJsonl)
            assertEquals("text/csv", list[1].mime)

            assertEquals(pairedCsv.name, list[2].primary.name)
            assertEquals(pairedJsonl.name, list[2].companionJsonl?.name)
            assertTrue(list[2].hasJsonl)

            list[2].delete()
            assertFalse(pairedCsv.exists())
            assertFalse(pairedJsonl.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
