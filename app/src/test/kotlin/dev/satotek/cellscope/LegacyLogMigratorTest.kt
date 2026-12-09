package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.migration.FileMigrationRecord
import dev.satotek.cellscope.data.storage.migration.LegacyLogMigrator
import dev.satotek.cellscope.data.storage.migration.MigrationStateStore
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
import java.io.File
import java.util.TimeZone

class LegacyLogMigratorTest {

    private class InMemoryMigrationStateStore : MigrationStateStore {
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

    private val utc = TimeZone.getTimeZone("UTC")

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "cellscope-migrate-test-${System.nanoTime()}").apply { mkdirs() }

    private fun sampleRow(t: Long, pci: Int, withNeighbour: Boolean = false) = SampleRecord(
        t = t,
        subId = 2,
        slot = 0,
        simLabel = "KDDI, \"povo\"",
        rat = Rat.LTE,
        overrideType = "NR_NSA",
        nrState = "CONNECTED",
        mcc = "440",
        mnc = "54",
        cellId = 123456L,
        siteId = 482L,
        sectorId = 1,
        pci = pci,
        tac = 1234,
        arfcn = 1300,
        band = "B3",
        dlMhz = 1815.0,
        bwKhz = 20_000,
        rsrp = -88,
        rsrq = -10,
        sinr = 12,
        cqi = 11,
        ta = 4,
        level = 4,
        nrRsrp = -104,
        nrPci = 220,
        ccLte = 2,
        ccNr = 1,
        rxBps = 5_000_000L,
        txBps = 1_000_000L,
        rttMs = 21.5,
        lat = 35.6812,
        lon = 139.7671,
        neighbours = if (withNeighbour) listOf(NbSample(Rat.NR, "n77", 220, 647328, -104, -12, 3)) else emptyList(),
    )

    @Test fun goodJsonlAndCsvImportVerifyAndDeleteOriginals() = runBlocking {
        val dir = tempDir()
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 2_000_000_000_000L })
        val store = InMemoryMigrationStateStore()
        try {
            val jsonl = File(dir, "cellscope-20260101-120000.jsonl")
            jsonl.writeText(
                SessionExporter.buildJsonl(
                    listOf(
                        sampleRow(1_767_268_800_000L, pci = 10, withNeighbour = true),
                        sampleRow(1_767_268_801_000L, pci = 11, withNeighbour = false),
                    ),
                ),
            )
            val csv = File(dir, "cellscope-20260102-083015.csv")
            csv.writeText(
                SessionExporter.buildCsv(
                    listOf(
                        sampleRow(1_767_342_615_000L, pci = 20),
                        sampleRow(1_767_342_616_000L, pci = 21),
                    ),
                    utc,
                ),
            )
            // Legacy speed.csv must be ignored rather than flagged as a failed log.
            val speed = File(dir, "speed.csv").apply { writeText("time,dl_mbps\n2026-01-01T00:00:00,100\n") }

            val migrator = LegacyLogMigrator(dir, repo, store, Dispatchers.Unconfined, utc)
            val result = migrator.migrate()

            assertFalse(result.running)
            assertEquals(2, result.total)
            assertEquals(2, result.completed)
            assertTrue(result.failedFiles.isEmpty())
            assertFalse(jsonl.exists())
            assertFalse(csv.exists())
            assertTrue(speed.exists())

            val sessions = db.listSessions()
            assertEquals(2, sessions.size)
            val csvSession = sessions.first { it.name == "2026-01-02 08:30:15" }
            val jsonlSession = sessions.first { it.name == "2026-01-01 12:00:00" }
            assertEquals(SessionKind.RECORD, csvSession.kind)
            assertEquals(SessionKind.RECORD, jsonlSession.kind)
            assertEquals(2, csvSession.sampleCount)
            assertEquals(2, jsonlSession.sampleCount)

            val (_, jsonlRows) = repo.loadSessionSamples(jsonlSession.id)
            assertEquals(1, jsonlRows[0].neighbours.size)
            assertEquals("n77", jsonlRows[0].neighbours[0].band)

            val (_, csvRows) = repo.loadSessionSamples(csvSession.id)
            assertEquals("KDDI, \"povo\"", csvRows[0].simLabel)
            assertEquals(123456L, csvRows[0].cellId)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun truncatedFileStaysInPlaceAndIsSkippedUntilChanged() = runBlocking {
        val dir = tempDir()
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 2_000_000_000_000L })
        val store = InMemoryMigrationStateStore()
        try {
            val truncated = File(dir, "cellscope-20260103-090000.jsonl")
            val validLine = SessionExporter.buildJsonl(listOf(sampleRow(1_767_430_800_000L, pci = 10))).trim()
            truncated.writeText("$validLine\n{\"t\":1767430801000,\"rat\":\"LTE\",\"rsrp\":\n")

            val migrator = LegacyLogMigrator(dir, repo, store, Dispatchers.Unconfined, utc)
            val first = migrator.migrate()

            assertEquals(listOf(truncated.name), first.failedFiles)
            assertTrue(truncated.exists())
            assertTrue(db.sessions.isEmpty())
            assertTrue(db.samples.isEmpty())

            // Second launch with unchanged file skips re-processing while keeping the notice.
            val second = migrator.migrate()
            assertEquals(0, second.total)
            assertEquals(listOf(truncated.name), second.failedFiles)
            assertTrue(truncated.exists())

            // Replacing the truncated file with a valid one causes a retry that succeeds and deletes it.
            truncated.writeText("$validLine\n")
            truncated.setLastModified(truncated.lastModified() + 5_000L)
            val third = migrator.migrate()
            assertEquals(1, third.total)
            assertTrue(third.failedFiles.isEmpty())
            assertFalse(truncated.exists())
            assertEquals(1, db.sessions.size)
            assertEquals(1, db.samples.size)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun csvJsonlPairPrefersJsonlWithNeighboursAndDeletesBoth() = runBlocking {
        val dir = tempDir()
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 2_000_000_000_000L })
        val store = InMemoryMigrationStateStore()
        try {
            val rows = listOf(
                sampleRow(1_767_500_000_000L, pci = 30, withNeighbour = true),
                sampleRow(1_767_500_001_000L, pci = 31, withNeighbour = true),
            )
            val csv = File(dir, "cellscope-20260104-041320.csv").apply {
                writeText(SessionExporter.buildCsv(rows, utc))
            }
            val jsonl = File(dir, "cellscope-20260104-041320.jsonl").apply {
                writeText(SessionExporter.buildJsonl(rows))
            }

            val migrator = LegacyLogMigrator(dir, repo, store, Dispatchers.Unconfined, utc)
            val res = migrator.migrate()

            assertEquals(1, res.total)
            assertTrue(res.failedFiles.isEmpty())
            assertFalse(csv.exists())
            assertFalse(jsonl.exists())
            assertEquals(1, db.sessions.size)
            val (_, loaded) = repo.loadSessionSamples(db.sessions.single().id)
            assertEquals(2, loaded.size)
            assertEquals(1, loaded[0].neighbours.size)
            assertEquals(220, loaded[0].neighbours[0].pci)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun duplicateMigrationRunIsIdempotent() = runBlocking {
        val dir = tempDir()
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 2_000_000_000_000L })
        val store = InMemoryMigrationStateStore()
        try {
            val content = SessionExporter.buildJsonl(
                listOf(
                    sampleRow(1_767_600_000_000L, pci = 40),
                    sampleRow(1_767_600_001_000L, pci = 41),
                ),
            )
            val file = File(dir, "cellscope-20260105-080000.jsonl").apply { writeText(content) }

            val migrator = LegacyLogMigrator(dir, repo, store, Dispatchers.Unconfined, utc)
            migrator.migrate()
            assertEquals(1, db.sessions.size)
            assertEquals(2, db.samples.size)

            // Re-running after deletion is a no-op.
            val second = migrator.migrate()
            assertEquals(0, second.total)
            assertEquals(1, db.sessions.size)
            assertEquals(2, db.samples.size)

            // Even if the exact same file reappears with a fresh state store, DB dedup keeps it idempotent.
            file.writeText(content)
            val freshMigrator = LegacyLogMigrator(dir, repo, InMemoryMigrationStateStore(), Dispatchers.Unconfined, utc)
            val third = freshMigrator.migrate()
            assertTrue(third.failedFiles.isEmpty())
            assertFalse(file.exists())
            assertEquals(1, db.sessions.size)
            assertEquals(2, db.samples.size)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun verificationMismatchKeepsOriginalFileAndRollsBackSession() = runBlocking {
        val dir = tempDir()
        val backing = FakeMeasurementDb()
        val droppingDb = object : MeasurementDb by backing {
            override fun insertBatch(samples: List<SampleRecord>, events: List<EventRecord>) {
                // Drop one sample to simulate a partial/corrupted DB write.
                backing.insertBatch(samples.dropLast(1), events)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(droppingDb, Dispatchers.Unconfined, scope, clock = { 2_000_000_000_000L })
        val store = InMemoryMigrationStateStore()
        try {
            val file = File(dir, "cellscope-20260106-100000.jsonl").apply {
                writeText(
                    SessionExporter.buildJsonl(
                        listOf(sampleRow(1_767_693_600_000L, pci = 50), sampleRow(1_767_693_601_000L, pci = 51)),
                    ),
                )
            }
            val migrator = LegacyLogMigrator(dir, repo, store, Dispatchers.Unconfined, utc)
            val result = migrator.migrate()

            assertEquals(listOf(file.name), result.failedFiles)
            assertTrue(file.exists())
            assertTrue(backing.sessions.isEmpty())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun importStreamsCreatesSessionsAndDeduplicatesPairedPick() = runBlocking {
        val dir = tempDir()
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 2_000_000_000_000L })
        val migrator = LegacyLogMigrator(dir, repo, InMemoryMigrationStateStore(), Dispatchers.Unconfined, utc)
        try {
            val rows = listOf(sampleRow(1_767_700_000_000L, pci = 60, withNeighbour = true))
            val csvBytes = SessionExporter.buildCsv(rows, utc).toByteArray()
            val jsonlBytes = SessionExporter.buildJsonl(rows).toByteArray()

            val summary = migrator.importStreams(
                listOf(
                    "cellscope-20260106-114640.csv" to { ByteArrayInputStream(csvBytes) },
                    "cellscope-20260106-114640.jsonl" to { ByteArrayInputStream(jsonlBytes) },
                ),
            )
            assertEquals(1, summary.imported)
            assertEquals(0, summary.failed)
            assertEquals(1, db.sessions.size)
            assertEquals(1, repo.loadSessionSamples(db.sessions.single().id).second[0].neighbours.size)

            // Re-importing the same file reports skipped instead of creating a duplicate session.
            val repeat = migrator.importStreams(
                listOf("cellscope-20260106-114640.jsonl" to { ByteArrayInputStream(jsonlBytes) }),
            )
            assertEquals(0, repeat.imported)
            assertEquals(1, repeat.skipped)
            assertEquals(1, db.sessions.size)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
