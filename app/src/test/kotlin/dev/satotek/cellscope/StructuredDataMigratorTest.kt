package dev.satotek.cellscope

import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StructuredDataCodecs
import dev.satotek.cellscope.data.storage.VisitMergeResult
import dev.satotek.cellscope.data.storage.migration.FileMigrationRecord
import dev.satotek.cellscope.data.storage.migration.LegacySpeedPrefsSource
import dev.satotek.cellscope.data.storage.migration.MigrationStateStore
import dev.satotek.cellscope.data.storage.migration.StructuredDataMigrator
import dev.satotek.cellscope.data.visits.TaSample
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

class StructuredDataMigratorTest {

    private class InMemoryStateStore : MigrationStateStore {
        private val map = LinkedHashMap<String, FileMigrationRecord>()
        override fun get(key: String): FileMigrationRecord? = map[key]
        override fun put(key: String, record: FileMigrationRecord) {
            map[key] = record
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private class InMemorySpeedPrefs(var raw: String? = null) : LegacySpeedPrefsSource {
        override fun readRaw(): String? = raw
        override fun clear() {
            raw = null
        }
    }

    private val utc = TimeZone.getTimeZone("UTC")

    private fun tempRoot(): File =
        File(System.getProperty("java.io.tmpdir"), "cellscope-s35-migrate-${System.nanoTime()}").apply { mkdirs() }

    private fun visitsJson(cells: List<VisitedCell>, sites: List<VisitedSite>): String = buildString {
        append("""{"format":1,"cells":[""")
        cells.forEachIndexed { i, c ->
            if (i > 0) append(',')
            append(StructuredDataCodecs.encodeVisitedCellJson(c))
        }
        append("""],"sites":[""")
        sites.forEachIndexed { i, s ->
            if (i > 0) append(',')
            append(StructuredDataCodecs.encodeVisitedSiteJson(s))
        }
        append("]}")
    }

    private fun sampleCell(key: String, cellId: Long, visits: Int = 2) = VisitedCell(
        key = key,
        plmn = "440-54",
        rat = "LTE",
        cellId = cellId,
        band = "B3",
        pci = 179,
        arfcn = 1300,
        firstSeen = 1_000L,
        lastSeen = 5_000L,
        bestRsrp = -85,
        visits = visits,
        simLabels = setOf("povo"),
        note = "station",
        modifiedAt = 5_000L,
        gnbOrEnb = 400L,
        sectorId = 1,
    )

    private fun sampleSite(key: String, siteId: Long) = VisitedSite(
        key = key,
        plmn = "440-54",
        rat = "LTE",
        siteId = siteId,
        count = 5,
        sumW = 2.0,
        sumWLat = 71.36,
        sumWLon = 279.53,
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

    // ---- Speed tests migration ------------------------------------------------------------

    @Test fun speedPrefsAndCsvMigrateVerifyAndDeleteOriginalsIdempotently() = runBlocking {
        val root = tempRoot()
        val logsDir = File(root, "logs").apply { mkdirs() }
        val visitsDir = File(root, "visits")
        val snapsDir = File(root, "snapshots")
        val db = FakeMeasurementDb()
        val stateStore = InMemoryStateStore()
        try {
            val r1 = SpeedResult(1_767_268_800_000L, 120.5, 25.0, 18.0, "mlab-1", "NR", "n77", 220, -88, true, 1, "povo")
            val r2 = SpeedResult(1_767_268_900_000L, 80.0, 15.0, 22.0, "mlab-2", "LTE", "B3", 179, -92, true, 2, "docomo")
            val prefs = InMemorySpeedPrefs(
                "[${StructuredDataCodecs.encodeSpeedJson(r1)},${StructuredDataCodecs.encodeSpeedJson(r2)}]",
            )
            val r3 = SpeedResult(1_767_269_000_000L, 55.5, 12.2, 30.0, "mlab-3", "LTE", "B1", 100, -95, true, 1, "povo")
            // Include duplicate of r1 in speed.csv to confirm dedup across both sources.
            val csvFile = File(logsDir, "speed.csv").apply {
                writeText(StructuredDataCodecs.formatSpeedCsv(listOf(r1, r3), utc))
            }

            val migrator = StructuredDataMigrator(db, logsDir, visitsDir, snapsDir, prefs, stateStore, Dispatchers.Unconfined, utc)
            val first = migrator.migrate()

            assertFalse(first.running)
            assertEquals(2, first.total)
            assertEquals(2, first.completed)
            assertTrue(first.failedFiles.isEmpty())
            assertNull(prefs.raw)
            assertFalse(csvFile.exists())
            assertEquals(3, db.listSpeedTests().size)

            // Re-run is a no-op.
            val second = migrator.migrate()
            assertEquals(0, second.total)
            assertEquals(3, db.listSpeedTests().size)

            // Even if the exact same CSV reappears with a fresh state store, dedup keeps it idempotent.
            csvFile.writeText(StructuredDataCodecs.formatSpeedCsv(listOf(r1, r3), utc))
            val third = StructuredDataMigrator(db, logsDir, visitsDir, snapsDir, prefs, InMemoryStateStore(), Dispatchers.Unconfined, utc).migrate()
            assertTrue(third.failedFiles.isEmpty())
            assertFalse(csvFile.exists())
            assertEquals(3, db.listSpeedTests().size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun corruptSpeedSourcesStayIntactAndSurfaceInUiUntilFixed() = runBlocking {
        val root = tempRoot()
        val logsDir = File(root, "logs").apply { mkdirs() }
        val db = FakeMeasurementDb()
        val stateStore = InMemoryStateStore()
        try {
            val prefs = InMemorySpeedPrefs("[{\"t\":1000,\"dlMbps\":")
            val csvFile = File(logsDir, "speed.csv").apply {
                writeText("time,dl_mbps,ul_mbps,min_rtt_ms,server,rat,band,pci,rsrp,via_cellular,sub,sim_label\nbad-date,abc,def,,,,,,,,,\n")
            }

            val migrator = StructuredDataMigrator(db, logsDir, File(root, "visits"), File(root, "snapshots"), prefs, stateStore, Dispatchers.Unconfined, utc)
            val first = migrator.migrate()

            assertEquals(2, first.failedSpeed.size)
            assertTrue("settings:speed_results" in first.failedSpeed)
            assertTrue("logs/speed.csv" in first.failedSpeed)
            assertNotNull(prefs.raw)
            assertTrue(csvFile.exists())
            assertTrue(db.listSpeedTests().isEmpty())

            // Unchanged re-run skips re-processing while keeping warnings visible.
            val second = migrator.migrate()
            assertEquals(0, second.total)
            assertEquals(2, second.failedSpeed.size)

            // Fixing both sources triggers retry, verification, and cleanup.
            val valid = SpeedResult(1_767_268_800_000L, 100.0, 20.0, 15.0, "s", "LTE", "B3", 10, -90)
            prefs.raw = "[${StructuredDataCodecs.encodeSpeedJson(valid)}]"
            csvFile.writeText(StructuredDataCodecs.formatSpeedCsv(listOf(valid), utc))
            csvFile.setLastModified(csvFile.lastModified() + 5_000L)

            val third = migrator.migrate()
            assertEquals(2, third.total)
            assertTrue(third.failedSpeed.isEmpty())
            assertNull(prefs.raw)
            assertFalse(csvFile.exists())
            assertEquals(1, db.listSpeedTests().size)
        } finally {
            root.deleteRecursively()
        }
    }

    // ---- Visited cells & sites migration --------------------------------------------------

    @Test fun visitsJsonMigratesVerifiesDeletesAndIsIdempotent() = runBlocking {
        val root = tempRoot()
        val visitsDir = File(root, "visits").apply { mkdirs() }
        val db = FakeMeasurementDb()
        val stateStore = InMemoryStateStore()
        try {
            val c1 = sampleCell("440-54:LTE:1001", 1001L, visits = 3)
            val c2 = sampleCell("440-54:LTE:1002", 1002L, visits = 1)
            val s1 = sampleSite("440-54:LTE:400", 400L)
            val primary = File(visitsDir, "visited-cells.json").apply {
                writeText(visitsJson(listOf(c1), listOf(s1)))
            }
            val extra = File(visitsDir, "visited-cells-1.json").apply {
                writeText(visitsJson(listOf(c1.copy(visits = 5), c2), listOf(s1)))
            }

            val migrator = StructuredDataMigrator(db, File(root, "logs"), visitsDir, File(root, "snapshots"), InMemorySpeedPrefs(), stateStore, Dispatchers.Unconfined, utc)
            val first = migrator.migrate()

            assertTrue(first.failedVisits.isEmpty())
            assertFalse(primary.exists())
            assertFalse(extra.exists())
            assertEquals(2, db.listVisitedCells().size)
            assertEquals(5, db.getVisitedCell("440-54:LTE:1001")?.visits)
            assertEquals(1, db.listVisitedSites().size)

            // Re-run is a no-op; re-appearing file with fresh state merges idempotently.
            assertEquals(0, migrator.migrate().total)
            primary.writeText(visitsJson(listOf(c1), listOf(s1)))
            val third = StructuredDataMigrator(db, File(root, "logs"), visitsDir, File(root, "snapshots"), InMemorySpeedPrefs(), InMemoryStateStore(), Dispatchers.Unconfined, utc).migrate()
            assertTrue(third.failedVisits.isEmpty())
            assertFalse(primary.exists())
            assertEquals(2, db.listVisitedCells().size)
            assertEquals(5, db.getVisitedCell("440-54:LTE:1001")?.visits)
            assertEquals(1, db.listVisitedSites().size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun corruptVisitsJsonStaysInPlaceAndVerificationFailureKeepsFile() = runBlocking {
        val root = tempRoot()
        val visitsDir = File(root, "visits").apply { mkdirs() }
        val backing = FakeMeasurementDb()
        try {
            val corrupt = File(visitsDir, "visited-cells.json").apply {
                writeText("""{"format":1,"cells":[{"key":"broken"}]}""")
            }
            val migrator = StructuredDataMigrator(backing, File(root, "logs"), visitsDir, File(root, "snapshots"), InMemorySpeedPrefs(), InMemoryStateStore(), Dispatchers.Unconfined, utc)
            val res = migrator.migrate()
            assertEquals(listOf("visits/visited-cells.json"), res.failedVisits)
            assertTrue(corrupt.exists())
            assertTrue(backing.listVisitedCells().isEmpty())

            // Simulate DB verification failure on a valid visits file.
            corrupt.writeText(visitsJson(listOf(sampleCell("440-54:LTE:1", 1L)), emptyList()))
            val droppingDb = object : MeasurementDb by backing {
                override fun mergeVisitedData(cells: List<VisitedCell>, sites: List<VisitedSite>): VisitMergeResult =
                    VisitMergeResult()
            }
            val verifyFail = StructuredDataMigrator(droppingDb, File(root, "logs"), visitsDir, File(root, "snapshots"), InMemorySpeedPrefs(), InMemoryStateStore(), Dispatchers.Unconfined, utc).migrate()
            assertEquals(listOf("visits/visited-cells.json"), verifyFail.failedVisits)
            assertTrue(corrupt.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    // ---- Snapshot sidecars migration ------------------------------------------------------

    @Test fun snapshotSidecarMigratesVerifiesDeletesOnlyJsonAndCataloguesOrphanPng() = runBlocking {
        val root = tempRoot()
        val snapsDir = File(root, "snapshots").apply { mkdirs() }
        val db = FakeMeasurementDb()
        val stateStore = InMemoryStateStore()
        try {
            val png1 = File(snapsDir, "cellscope-20260101-120000.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val json1 = File(snapsDir, "cellscope-20260101-120000.json").apply {
                writeText(
                    """
                    {
                      "takenAt": 1767268800000,
                      "sim": { "subId": 2, "label": "povo" },
                      "serving": { "rat": "NR", "bands": [77], "pci": 220, "cellId": 987654, "rsrp": -86, "sinr": 14 },
                      "location": { "lat": 35.6812, "lon": 139.7671 }
                    }
                    """.trimIndent(),
                )
            }
            val orphanPng = File(snapsDir, "cellscope-20260102-083000.png").apply { writeBytes(byteArrayOf(5, 6)) }

            val migrator = StructuredDataMigrator(db, File(root, "logs"), File(root, "visits"), snapsDir, InMemorySpeedPrefs(), stateStore, Dispatchers.Unconfined, utc)
            val first = migrator.migrate()

            assertTrue(first.failedSnapshots.isEmpty())
            assertTrue(png1.exists())
            assertFalse(json1.exists())
            assertTrue(orphanPng.exists())
            assertEquals(2, db.listSnapshots().size)

            val rec1 = db.getSnapshotByPath("snapshots/cellscope-20260101-120000.png")!!
            assertEquals(1_767_268_800_000L, rec1.t)
            assertEquals(2, rec1.subId)
            assertEquals("povo", rec1.simLabel)
            assertEquals("NR n77 · PCI 220", rec1.servingSummary)
            assertEquals(35.6812, rec1.lat!!, 1e-6)
            assertEquals(139.7671, rec1.lon!!, 1e-6)
            assertEquals(987654L, rec1.cellId)
            assertEquals(-86, rec1.rsrp)
            assertEquals(14, rec1.sinr)
            assertTrue(rec1.detailJson!!.contains("\"takenAt\": 1767268800000"))

            val rec2 = db.getSnapshotByPath("snapshots/cellscope-20260102-083000.png")!!
            assertEquals("cellscope-20260102-083000.png", rec2.servingSummary)

            // Idempotent re-run leaves exactly 2 rows and both PNGs intact.
            val second = migrator.migrate()
            assertEquals(0, second.total)
            assertEquals(2, db.listSnapshots().size)
            assertTrue(png1.exists())
            assertTrue(orphanPng.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun corruptSnapshotSidecarAndVerificationFailureKeepJsonUntouched() = runBlocking {
        val root = tempRoot()
        val snapsDir = File(root, "snapshots").apply { mkdirs() }
        val backing = FakeMeasurementDb()
        val stateStore = InMemoryStateStore()
        try {
            val png = File(snapsDir, "cellscope-20260103-090000.png").apply { writeBytes(byteArrayOf(9, 9)) }
            val corruptJson = File(snapsDir, "cellscope-20260103-090000.json").apply {
                writeText("{not valid json")
            }

            val migrator = StructuredDataMigrator(backing, File(root, "logs"), File(root, "visits"), snapsDir, InMemorySpeedPrefs(), stateStore, Dispatchers.Unconfined, utc)
            val first = migrator.migrate()
            assertEquals(listOf("snapshots/cellscope-20260103-090000.json"), first.failedSnapshots)
            assertTrue(corruptJson.exists())
            assertTrue(png.exists())
            // Must not shadow a failed sidecar with an empty stub row.
            assertNull(backing.getSnapshotByPath("snapshots/cellscope-20260103-090000.png"))

            // Unchanged re-run skips re-parsing while preserving warning.
            val second = migrator.migrate()
            assertEquals(0, second.total)
            assertEquals(listOf("snapshots/cellscope-20260103-090000.json"), second.failedSnapshots)

            // Simulate DB verification mismatch on a valid sidecar.
            corruptJson.writeText("""{"takenAt":1767430800000}""")
            val droppingDb = object : MeasurementDb by backing {
                override fun insertSnapshotIfAbsent(snapshot: SnapshotRecord): Boolean = false
            }
            val third = StructuredDataMigrator(droppingDb, File(root, "logs"), File(root, "visits"), snapsDir, InMemorySpeedPrefs(), InMemoryStateStore(), Dispatchers.Unconfined, utc).migrate()
            assertEquals(listOf("snapshots/cellscope-20260103-090000.json"), third.failedSnapshots)
            assertTrue(corruptJson.exists())
            assertTrue(png.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
