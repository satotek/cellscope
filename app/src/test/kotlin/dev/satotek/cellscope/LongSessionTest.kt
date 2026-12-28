package dev.satotek.cellscope

import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.replay.LogReader
import dev.satotek.cellscope.data.replay.PingCounter
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.engine.HistoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Sessions too long to hold in memory: replay thins them, exports and backups go page by page. */
class LongSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val db = FakeMeasurementDb()
    private val repo = repository(db)

    private fun repository(db: FakeMeasurementDb) =
        MeasurementRepository(db, Dispatchers.Unconfined, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clock = { END })

    private val nb = listOf(NbSample(Rat.LTE, "B1", 7, 100, -100, -12, 3))

    /** Every second with one pause; a single drop, one lost probe and one burst among steady readings. */
    private val rows = List(COUNT) { i ->
        SampleRecord(
            t = START + i * 1_000L + if (i >= PAUSE_AT) 600_000L else 0L,
            subId = 1,
            rat = Rat.LTE,
            band = "B3",
            pci = i / 5_000,
            rsrp = if (i == 12_345) -131 else -80 - i % 5,
            rxBps = if (i == 7_777) 900_000_000L else 1_000L,
            rttMs = if (i == 3_333) -1.0 else 20.0 + i % 2,
            lat = 35.0 + i * 1e-5,
            lon = 139.0,
            neighbours = nb,
        )
    }

    private fun save(): SessionRecord {
        db.insertBatch(rows, emptyList())
        val id = db.insertSession(rows.first().t, rows.last().t, SessionKind.SAVED, "week", 1)
        return db.sessions.first { it.id == id }
    }

    @Test fun replayKeepsPeaksPausesChangesAndNeighbours() = runBlocking {
        val replay = LogReader.loadSession(repo, save().id)
        val thinned = replay.thinned!!

        assertTrue("${replay.samples.size}", replay.samples.size < 8_000)
        assertEquals(COUNT, replay.sampleCount)
        assertEquals(rows.first().t, replay.samples.first().t)
        assertEquals(rows.last().t, replay.samples.last().t)
        assertEquals(-131, replay.samples.minOf { it.rsrp!! })
        assertEquals(900_000_000L, replay.samples.maxOf { it.rxBps!! })
        assertEquals(HistoryStore.eventsFrom(rows.map { it.toSignalSample() }).map { it.t }, replay.events.map { it.t })
        assertEquals(listOf(rows[PAUSE_AT - 1].t..rows[PAUSE_AT].t), thinned.pauses)
        assertTrue(replay.samples.map { it.t }.containsAll(listOf(rows[PAUSE_AT - 1].t, rows[PAUSE_AT].t)))
        assertTrue(replay.samples.all { it.neighbours == nb })
        assertEquals(PingCounter().apply { rows.forEach { add(it.rttMs) } }.stats(), thinned.ping)
        assertEquals(1, thinned.ping.lost)
        assertTrue(replay.track.size > 1_000)
    }

    @Test fun aPartOfALongSessionIsComplete() = runBlocking {
        val id = save().id
        val part = LogReader.loadSession(repo, id, within = rows[1_000].t..rows[1_500].t)
        assertNull(part.thinned)
        assertEquals(rows.subList(1_000, 1_501).map { it.toSignalSample() }, part.samples)

        val merged = LogReader.loadSession(repo, id).samplesWith(part).map { it.t }
        assertEquals(merged.sorted().distinct(), merged)
        assertTrue(merged.containsAll(part.samples.map { it.t }))
    }

    @Test fun exportsInPagesWriteTheSameFileAsAllAtOnce() = runBlocking {
        val session = save()
        for (format in ExportFormat.entries) {
            val whole = SessionExporter.exportToFile(tmp.newFolder(), session, rows, format)
            val paged = SessionExporter.create(tmp.newFolder(), session, format).use { out ->
                repo.forEachSessionPage(session, consumer = out::write)
                out.file
            }
            assertEquals(whole.readText(), paged.readText())
        }
        assertTrue("${db.largestPage}", db.largestPage <= 2_000)
    }

    @Test fun backupsInPagesRestoreEverySample() = runBlocking {
        save()
        // Outside the session, over more than one page.
        db.insertBatch(List(4_500) { SampleRecord(t = END + it * 1_000L, subId = 1, rat = Rat.NR, band = "n78", rsrp = -90) }, emptyList())
        val out = ByteArrayOutputStream()
        val exported = BackupArchive.exportMeasurementsZip(out, repo, MeasurementBackupMode.ALL)
        assertEquals(1, exported.sessions)
        assertEquals(4_500, exported.samples)
        assertTrue("${db.largestPage}", db.largestPage <= 2_000)

        val target = FakeMeasurementDb()
        val restored = BackupArchive.importMeasurementsZip(ByteArrayInputStream(out.toByteArray()), tmp.newFolder(), repository(target))
        assertEquals(1, restored.sessions)
        assertEquals(4_500, restored.samples)
        fun FakeMeasurementDb.all() = samples.sortedBy { it.t }.map { it.copy(id = 0) }
        assertEquals(db.all(), target.all())
    }

    private companion object {
        const val START = 1_700_000_000_000L
        const val COUNT = 20_000
        const val PAUSE_AT = 9_000
        const val END = START + COUNT * 1_000L + 700_000L
    }
}
