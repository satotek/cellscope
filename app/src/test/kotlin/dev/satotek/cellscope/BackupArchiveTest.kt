package dev.satotek.cellscope

import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupArchiveTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "cellscope-backup-test-${System.nanoTime()}").apply { mkdirs() }

    private fun sampleRow(
        t: Long,
        subId: Int? = 2,
        pci: Int = 100,
        passive: Boolean = false,
        withNeighbour: Boolean = false,
    ) = SampleRecord(
        t = t,
        subId = subId,
        slot = 0,
        simLabel = "povo",
        passive = passive,
        rat = Rat.LTE,
        overrideType = "NR_NSA",
        nrState = "CONNECTED",
        mcc = "440",
        mnc = "54",
        operator = "KDDI",
        cellId = 987654321L,
        siteId = 385802L,
        sectorId = 17,
        pci = pci,
        tac = 54321,
        arfcn = 1300,
        band = "B3",
        dlMhz = 1815.0,
        bwKhz = 20_000,
        rsrp = -87,
        rsrq = -10,
        sinr = 13,
        cqi = 12,
        ta = 5,
        level = 4,
        nrRsrp = -102,
        nrRsrq = -11,
        nrSinr = 4,
        nrPci = 220,
        ccLte = 2,
        ccNr = 1,
        rxBps = 8_000_000L,
        txBps = 2_000_000L,
        rttMs = 19.5,
        lat = 35.6812,
        lon = 139.7671,
        accM = 6.5f,
        neighbours = if (withNeighbour) listOf(NbSample(Rat.NR, "n77", 220, 647328, -102, -11, 4)) else emptyList(),
    )

    private fun zipEntries(bytes: ByteArray): Set<String> {
        val names = LinkedHashSet<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                names.add(e.name)
                zis.closeEntry()
            }
        }
        return names
    }

    @Test fun modeNoneWritesNoMeasurementEntries() = runBlocking {
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 10_000L })
        try {
            db.insertBatch(listOf(sampleRow(1_000L), sampleRow(2_000L)), emptyList())
            db.insertSession(1_000L, 2_000L, SessionKind.RECORD, "s1", null)

            val out = ByteArrayOutputStream()
            val exported = BackupArchive.exportMeasurementsZip(out, repo, MeasurementBackupMode.NONE)
            assertEquals(0, exported.sessions)
            assertEquals(0, exported.samples)
            assertTrue(zipEntries(out.toByteArray()).isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test fun sessionsOnlyExportsAndRestoresLosslesslyWithoutUnprotectedSamples() = runBlocking {
        val dir = tempDir()
        val srcDb = FakeMeasurementDb()
        val dstDb = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val srcRepo = MeasurementRepository(srcDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        val dstRepo = MeasurementRepository(dstDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        try {
            // 2 session samples + 1 unprotected sample outside the session.
            srcDb.insertBatch(
                listOf(
                    sampleRow(1_000L, pci = 10, withNeighbour = true),
                    sampleRow(2_000L, pci = 11),
                    sampleRow(9_000L, pci = 99),
                ),
                emptyList(),
            )
            srcDb.insertSession(1_000L, 2_000L, SessionKind.SAVED, "Morning drive", 2)

            val out = ByteArrayOutputStream()
            val exported = BackupArchive.exportMeasurementsZip(out, srcRepo, MeasurementBackupMode.SESSIONS_ONLY)
            val bytes = out.toByteArray()
            val entries = zipEntries(bytes)

            assertEquals(1, exported.sessions)
            assertEquals(0, exported.samples)
            assertTrue("measurements/sessions.json" in entries)
            assertTrue("measurements/session-0001.jsonl" in entries)
            assertFalse("measurements/unprotected.jsonl" in entries)

            val restored = BackupArchive.importMeasurementsZip(ByteArrayInputStream(bytes), dir, dstRepo, utc)
            assertEquals(1, restored.sessions)
            assertEquals(0, restored.samples)
            assertEquals(0, restored.skipped)
            assertEquals(1, dstDb.sessions.size)
            assertEquals(2, dstDb.samples.size)

            val restoredSession = dstDb.sessions.single()
            assertEquals("Morning drive", restoredSession.name)
            assertEquals(SessionKind.SAVED, restoredSession.kind)
            assertEquals(2, restoredSession.subId)
            val row0 = dstDb.samples.first { it.t == 1_000L }
            assertEquals(987654321L, row0.cellId)
            assertEquals(385802L, row0.siteId)
            assertEquals("KDDI", row0.operator)
            assertEquals(6.5f, row0.accM)
            assertEquals(1, row0.neighbours.size)
            assertEquals("n77", row0.neighbours[0].band)

            // Re-importing the same archive skips the existing session without duplicating rows.
            val repeat = BackupArchive.importMeasurementsZip(ByteArrayInputStream(bytes), dir, dstRepo, utc)
            assertEquals(0, repeat.sessions)
            assertEquals(1, repeat.skipped)
            assertEquals(1, dstDb.sessions.size)
            assertEquals(2, dstDb.samples.size)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun modeAllExportsAndRestoresSessionsAndUnprotectedSamplesWithoutDuplicates() = runBlocking {
        val dir = tempDir()
        val srcDb = FakeMeasurementDb()
        val dstDb = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val srcRepo = MeasurementRepository(srcDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        val dstRepo = MeasurementRepository(dstDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        try {
            srcDb.insertBatch(
                listOf(
                    sampleRow(1_000L, subId = 1, pci = 10),
                    sampleRow(2_000L, subId = 1, pci = 11),
                    sampleRow(2_000L, subId = 2, pci = 22),
                    sampleRow(5_000L, subId = 1, pci = 33),
                ),
                emptyList(),
            )
            // Overlapping sessions + different subId on same range verify exact (start, end, kind, sub_id) matching.
            srcDb.insertSession(1_000L, 2_000L, SessionKind.RECORD, "sim1", 1)
            srcDb.insertSession(1_000L, 2_000L, SessionKind.RECORD, "sim2", 2)
            srcDb.insertSession(1_000L, 2_000L, SessionKind.SAVED, "saved-all", null)

            val out = ByteArrayOutputStream()
            val exported = BackupArchive.exportMeasurementsZip(out, srcRepo, MeasurementBackupMode.ALL)
            val bytes = out.toByteArray()
            val entries = zipEntries(bytes)

            assertEquals(3, exported.sessions)
            assertEquals(1, exported.samples)
            assertTrue("measurements/unprotected.jsonl" in entries)

            val restored = BackupArchive.importMeasurementsZip(ByteArrayInputStream(bytes), dir, dstRepo, utc)
            assertEquals(3, restored.sessions)
            assertEquals(1, restored.samples)
            assertEquals(0, restored.skipped)
            assertEquals(3, dstDb.sessions.size)
            // Overlapping sessions must not duplicate samples at t=1_000 / t=2_000.
            assertEquals(4, dstDb.samples.size)

            // Second import skips all 3 sessions and inserts 0 unprotected samples.
            val repeat = BackupArchive.importMeasurementsZip(ByteArrayInputStream(bytes), dir, dstRepo, utc)
            assertEquals(0, repeat.sessions)
            assertEquals(0, repeat.samples)
            assertEquals(3, repeat.skipped)
            assertEquals(3, dstDb.sessions.size)
            assertEquals(4, dstDb.samples.size)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun oldFormat1BackupsWithoutMeasurementsStillRestore() = runBlocking {
        val dir = tempDir()
        val dstDb = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val dstRepo = MeasurementRepository(dstDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        try {
            // 1) Old archive with neither measurements/ nor logs/ (only manifest + visits).
            val emptyLegacyZip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write("""{"format":1,"logs":0,"snapshots":0,"visits":1}""".toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("visits/cells.json"))
                    zip.write("{}".toByteArray())
                    zip.closeEntry()
                }
            }.toByteArray()
            val c1 = BackupArchive.importMeasurementsZip(ByteArrayInputStream(emptyLegacyZip), dir, dstRepo, utc)
            assertEquals(0, c1.sessions)
            assertEquals(0, c1.samples)
            assertEquals(0, c1.skipped)
            assertTrue(dstDb.sessions.isEmpty())

            // 2) Old archive with legacy logs/ pair (csv + jsonl) imports as a DB session preferring JSONL.
            val rows = listOf(sampleRow(1_767_268_800_000L, pci = 77, withNeighbour = true))
            val withLegacyLogsZip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write("""{"format":1,"logs":1,"snapshots":0,"visits":0}""".toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("logs/cellscope-20260101-120000.csv"))
                    zip.write(SessionExporter.buildCsv(rows, utc).toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("logs/cellscope-20260101-120000.jsonl"))
                    zip.write(SessionExporter.buildJsonl(rows).toByteArray())
                    zip.closeEntry()
                }
            }.toByteArray()

            val c2 = BackupArchive.importMeasurementsZip(ByteArrayInputStream(withLegacyLogsZip), dir, dstRepo, utc)
            assertEquals(1, c2.sessions)
            assertEquals(0, c2.skipped)
            assertEquals(1, dstDb.sessions.size)
            assertEquals("2026-01-01 12:00:00", dstDb.sessions.single().name)
            assertEquals(1, dstDb.samples.single().neighbours.size)

            // Re-importing the same old backup skips the session rather than duplicating it.
            val c3 = BackupArchive.importMeasurementsZip(ByteArrayInputStream(withLegacyLogsZip), dir, dstRepo, utc)
            assertEquals(0, c3.sessions)
            assertEquals(1, c3.skipped)
            assertEquals(1, dstDb.sessions.size)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
