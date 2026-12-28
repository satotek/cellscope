package dev.satotek.cellscope

import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StructuredDataCodecs
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLabel
import dev.satotek.cellscope.data.visits.TaSample
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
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

    @Test fun format3RoundTripExportsAndRestoresAllStructuredTablesAndDeduplicates() = runBlocking {
        val root = tempDir()
        val srcSnapsDir = File(root, "src-snaps").apply { mkdirs() }
        val dstSnapsDir = File(root, "dst-snaps").apply { mkdirs() }
        val spoolDir = File(root, "spool").apply { mkdirs() }
        val srcDb = FakeMeasurementDb()
        val dstDb = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val srcRepo = MeasurementRepository(srcDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        val dstRepo = MeasurementRepository(dstDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        try {
            // Seed source DB with session, unprotected sample, speed test, visited cell/site, and snapshot.
            srcDb.insertBatch(
                listOf(sampleRow(1_000L, pci = 10, withNeighbour = true), sampleRow(9_000L, pci = 99)),
                emptyList(),
            )
            val srcSessionId = srcDb.insertSession(1_000L, 2_000L, SessionKind.RECORD, "Drive 1", 2)
            val speed = SpeedResult(
                t = 1_767_268_800_000L,
                dlMbps = 180.4,
                ulMbps = 32.1,
                minRttMs = 17.5,
                server = "ndt-tokyo",
                rat = "NR",
                band = "n77",
                pci = 220,
                rsrp = -85,
                viaCellular = true,
                subId = 2,
                simLabel = "povo",
                cellId = 987654321L,
                sinr = 16,
                lat = 35.6812,
                lon = 139.7671,
            )
            srcDb.insertSpeedTest(speed)
            val cell = VisitedCell(
                key = "440-54:LTE:987654",
                plmn = "440-54",
                rat = "LTE",
                cellId = 987654L,
                band = "B3",
                pci = 179,
                arfcn = 1300,
                firstSeen = 1_000L,
                lastSeen = 5_000L,
                bestRsrp = -84,
                visits = 3,
                simLabels = setOf("povo"),
                note = "downtown",
                modifiedAt = 5_000L,
                gnbOrEnb = 3858L,
                sectorId = 6,
            )
            val site = VisitedSite(
                key = "440-54:LTE:3858",
                plmn = "440-54",
                rat = "LTE",
                siteId = 3858L,
                count = 6,
                sumW = 2.5,
                sumWLat = 89.2,
                sumWLon = 349.4,
                m2Lat = 0.0001,
                m2Lon = 0.0002,
                minLat = 35.68,
                maxLat = 35.69,
                minLon = 139.76,
                maxLon = 139.77,
                bestRsrp = -84,
                bestRsrpLat = 35.681,
                bestRsrpLon = 139.767,
                firstObservedAt = 1_000L,
                lastObservedAt = 5_000L,
                lastObsLat = 35.682,
                lastObsLon = 139.768,
                taSamples = listOf(TaSample(35.681, 139.767, 156.24)),
            )
            val cellDay = CellDay(cell.key, 20_000L, 1_000L, 5_000L, -84)
            val label = SiteLabel(site.key, "Station \"east\"", "roof\nof the mall", 9_000L)
            srcDb.upsertVisitObservation(cell, site, cellDay)
            srcDb.putSiteLabel(label)
            // Renamed here since the backup was made; the newer name stays.
            val kept = SiteLabel("440-10:LTE:1", "New", "", 50L)
            srcDb.putSiteLabel(kept.copy(name = "Old", modifiedAt = 10L))
            dstDb.putSiteLabel(kept)
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
            File(srcSnapsDir, "cellscope-20260101-120000.png").writeBytes(pngBytes)
            srcDb.insertSnapshotIfAbsent(
                SnapshotRecord(
                    t = 1_500L,
                    filePath = "snapshots/cellscope-20260101-120000.png",
                    lat = 35.6812,
                    lon = 139.7671,
                    subId = 2,
                    simLabel = "povo",
                    rat = "LTE",
                    band = "B3",
                    pci = 179,
                    cellId = 987654L,
                    rsrp = -87,
                    sinr = 12,
                    servingSummary = "LTE B3 · PCI 179",
                    sessionId = srcSessionId,
                    detailJson = """{"takenAt":1500}""",
                ),
            )

            val out = ByteArrayOutputStream()
            val exported = BackupArchive.exportArchiveZip(out, srcDb, srcRepo, srcSnapsDir, MeasurementBackupMode.ALL)
            val zipBytes = out.toByteArray()
            val entries = zipEntries(zipBytes)

            assertEquals(1, exported.sessions)
            assertEquals(1, exported.samples)
            assertEquals(1, exported.speedTests)
            assertEquals(1, exported.visits)
            assertEquals(1, exported.sites)
            assertEquals(1, exported.snapshots)
            assertTrue("manifest.json" in entries)
            assertTrue("speed_tests.jsonl" in entries)
            assertTrue("visits/cells.jsonl" in entries)
            assertTrue("visits/sites.jsonl" in entries)
            assertTrue("snapshots/catalogue.jsonl" in entries)
            assertTrue("snapshots/cellscope-20260101-120000.png" in entries)
            assertFalse(entries.any { it.endsWith(".db") })
            assertFalse("snapshots/cellscope-20260101-120000.json" in entries)

            // Pre-insert an unrelated session in dstDb so session IDs differ between srcDb and dstDb.
            dstDb.insertSession(10L, 20L, SessionKind.SAVED, "preexisting", null)

            val restored = BackupArchive.importArchiveZip(
                ByteArrayInputStream(zipBytes),
                spoolDir,
                dstSnapsDir,
                dstDb,
                dstRepo,
                utc,
            )
            assertEquals(1, restored.sessions)
            assertEquals(1, restored.samples)
            assertEquals(1, restored.speedTests)
            assertEquals(1, restored.visits)
            assertEquals(1, restored.sites)
            assertEquals(1, restored.snapshots)
            assertEquals(0, restored.skipped)

            assertEquals(speed, dstDb.listSpeedTests().single())
            assertEquals(cell, dstDb.listVisitedCells().single())
            assertEquals(listOf(cellDay), dstDb.listCellDays())
            assertEquals(setOf(label, kept), dstDb.listSiteLabels().toSet())
            assertEquals(site, dstDb.listVisitedSites().single())
            val dstSnap = dstDb.getSnapshotByPath("snapshots/cellscope-20260101-120000.png")!!
            val restoredSession = dstDb.findSession(1_000L, 2_000L, SessionKind.RECORD, 2)!!
            assertEquals(restoredSession.id, dstSnap.sessionId)
            assertEquals("LTE B3 · PCI 179", dstSnap.servingSummary)
            assertEquals("""{"takenAt":1500}""", dstSnap.detailJson)
            assertTrue(File(dstSnapsDir, "cellscope-20260101-120000.png").readBytes().contentEquals(pngBytes))
            assertFalse(File(dstSnapsDir, "cellscope-20260101-120000.json").exists())

            // Re-importing the exact same format-3 archive skips every item without duplicating anything.
            val repeat = BackupArchive.importArchiveZip(
                ByteArrayInputStream(zipBytes),
                spoolDir,
                dstSnapsDir,
                dstDb,
                dstRepo,
                utc,
            )
            assertEquals(0, repeat.sessions)
            assertEquals(0, repeat.samples)
            assertEquals(0, repeat.speedTests)
            assertEquals(0, repeat.visits)
            assertEquals(0, repeat.sites)
            assertEquals(0, repeat.snapshots)
            assertEquals(5, repeat.skipped) // 1 session + 1 speed + 1 cell + 1 site + 1 snapshot
            assertEquals(1, dstDb.listSpeedTests().size)
            assertEquals(1, dstDb.listVisitedCells().size)
            assertEquals(1, dstDb.listVisitedSites().size)
            assertEquals(1, dstDb.listSnapshots().size)
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test fun format2AndFormat1ArchivesImportVisitsSnapshotsAndSpeedIntoSqlTables() = runBlocking {
        val root = tempDir()
        val dstSnapsDir = File(root, "dst-snaps").apply { mkdirs() }
        val spoolDir = File(root, "spool").apply { mkdirs() }
        val dstDb = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val dstRepo = MeasurementRepository(dstDb, Dispatchers.Unconfined, scope, clock = { 20_000L })
        try {
            val cell = VisitedCell("440-54:LTE:555", "440-54", "LTE", 555L, "B3", 10, 1300, 1_000L, 2_000L, -88, 2, setOf("povo"))
            val site = VisitedSite("440-54:LTE:2", "440-54", "LTE", 2L, 5, 2.0, 71.36, 279.53, 0.0, 0.0, 35.68, 35.69, 139.76, 139.77, -88, 35.68, 139.76, 1_000L, 2_000L, 35.68, 139.76)
            val legacyVisitsJson = """{"format":1,"cells":[${StructuredDataCodecs.encodeVisitedCellJson(cell)}],"sites":[${StructuredDataCodecs.encodeVisitedSiteJson(site)}]}"""
            val legacySpeed = SpeedResult(1_767_268_800_000L, 95.0, 18.0, 21.0, "mlab", "LTE", "B3", 10, -88, true, 2, "povo")
            val speedArrayEscaped = dev.satotek.cellscope.data.storage.escapeJson("[${StructuredDataCodecs.encodeSpeedJson(legacySpeed)}]")
            val legacySettingsJson = """{"speed_results":{"t":"s","v":"$speedArrayEscaped"},"poll_ms":{"t":"l","v":1000}}"""
            val legacySnapJson = """{"takenAt":1767268800000,"sim":{"subId":2,"label":"povo"},"serving":{"rat":"LTE","bands":[3],"pci":10,"cellId":555,"rsrp":-88,"sinr":11},"location":{"lat":35.68,"lon":139.76}}"""
            val pngBytes = byteArrayOf(1, 2, 3, 4)

            val format2Zip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write("""{"format":2,"sessions":1,"snapshots":1,"visits":1}""".toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("settings.json"))
                    zip.write(legacySettingsJson.toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("visits/visited-cells.json"))
                    zip.write(legacyVisitsJson.toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("snapshots/cellscope-20260101-120000.png"))
                    zip.write(pngBytes)
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("snapshots/cellscope-20260101-120000.json"))
                    zip.write(legacySnapJson.toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("measurements/sessions.json"))
                    zip.write("""[{"file":"measurements/session-0001.jsonl","start_t":1000,"end_t":2000,"kind":"record","name":"Legacy F2","sub_id":2}]""".toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("measurements/session-0001.jsonl"))
                    zip.write(SessionExporter.buildJsonl(listOf(sampleRow(1_000L), sampleRow(2_000L))).toByteArray())
                    zip.closeEntry()
                }
            }.toByteArray()

            val res2 = BackupArchive.importArchiveZip(
                ByteArrayInputStream(format2Zip),
                spoolDir,
                dstSnapsDir,
                dstDb,
                dstRepo,
                utc,
            )
            assertEquals(1, res2.sessions)
            assertEquals(1, res2.speedTests)
            assertEquals(1, res2.visits)
            assertEquals(1, res2.sites)
            assertEquals(1, res2.snapshots)
            assertEquals(0, res2.skipped)
            assertEquals(legacySpeed, dstDb.listSpeedTests().single())
            assertEquals(cell, dstDb.listVisitedCells().single())
            assertEquals(site, dstDb.listVisitedSites().single())
            val snap = dstDb.getSnapshotByPath("snapshots/cellscope-20260101-120000.png")!!
            assertEquals("LTE B3 · PCI 10", snap.servingSummary)
            assertTrue(File(dstSnapsDir, "cellscope-20260101-120000.png").isFile)
            // Legacy JSON sidecar must NOT be written onto disk; metadata lives in SQLite.
            assertFalse(File(dstSnapsDir, "cellscope-20260101-120000.json").exists())

            // Re-importing the same format-2 archive deduplicates every table.
            val repeat2 = BackupArchive.importArchiveZip(
                ByteArrayInputStream(format2Zip),
                spoolDir,
                dstSnapsDir,
                dstDb,
                dstRepo,
                utc,
            )
            assertEquals(0, repeat2.sessions)
            assertEquals(0, repeat2.speedTests)
            assertEquals(0, repeat2.visits)
            assertEquals(0, repeat2.sites)
            assertEquals(0, repeat2.snapshots)
            assertEquals(5, repeat2.skipped)

            // Format-1 archive carrying legacy logs/speed.csv imports the additional speed test.
            val csvSpeed = SpeedResult(1_767_269_900_000L, 45.0, 9.5, 35.0, "mlab-old", "LTE", "B1", 20, -95, true, 1, "docomo")
            val format1Zip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write("""{"format":1}""".toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("logs/speed.csv"))
                    zip.write(StructuredDataCodecs.formatSpeedCsv(listOf(legacySpeed, csvSpeed), utc).toByteArray())
                    zip.closeEntry()
                }
            }.toByteArray()

            val res1 = BackupArchive.importArchiveZip(
                ByteArrayInputStream(format1Zip),
                spoolDir,
                dstSnapsDir,
                dstDb,
                dstRepo,
                utc,
            )
            assertEquals(1, res1.speedTests)
            assertEquals(1, res1.skipped) // legacySpeed already present
            assertEquals(2, dstDb.listSpeedTests().size)
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
