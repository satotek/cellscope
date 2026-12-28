package dev.satotek.cellscope

import com.google.gson.JsonParser
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.storage.CellScopeSchema
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.PortableSnapshotRecord
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StructuredDataCodecs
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import java.util.TimeZone

class SchemaAndStructuredStorageTest {

    private val utc = TimeZone.getTimeZone("UTC")

    @Test fun schemaUpgradeV1ToV2CreatesStructuredTablesWithoutTouchingV1() {
        val upgradeSql = CellScopeSchema.upgradeStatements(1, 2)
        assertTrue(upgradeSql.isNotEmpty())
        assertTrue(upgradeSql.none { it.contains("DROP TABLE", ignoreCase = true) })
        assertTrue(upgradeSql.any { it.contains("CREATE TABLE IF NOT EXISTS speed_tests") })
        assertTrue(upgradeSql.any { it.contains("CREATE TABLE IF NOT EXISTS visited_cells") })
        assertTrue(upgradeSql.any { it.contains("CREATE TABLE IF NOT EXISTS visited_sites") })
        assertTrue(upgradeSql.any { it.contains("CREATE TABLE IF NOT EXISTS snapshots") })
        assertTrue(upgradeSql.any { it.contains("REFERENCES sessions(id) ON DELETE SET NULL") })
        assertTrue(CellScopeSchema.upgradeStatements(2, 2).isEmpty())

        val createSql = CellScopeSchema.createStatements()
        assertEquals(
            CellScopeSchema.V1_STATEMENTS.size + CellScopeSchema.V2_STATEMENTS.size + CellScopeSchema.V3_STATEMENTS.size + CellScopeSchema.V4_STATEMENTS.size,
            createSql.size,
        )
    }

    @Test fun schemaUpgradeV2ToV3OnlyAddsTheSpeedDetailColumn() {
        assertEquals(listOf("ALTER TABLE speed_tests ADD COLUMN detail_json TEXT"), CellScopeSchema.upgradeStatements(2, 3))
        // A v1 install goes through both steps, creating speed_tests before altering it.
        val fromV1 = CellScopeSchema.upgradeStatements(1, 3)
        assertTrue(fromV1.indexOfFirst { it.contains("CREATE TABLE IF NOT EXISTS speed_tests") } < fromV1.indexOfFirst { it.contains("ADD COLUMN detail_json") })
    }

    @Test fun schemaUpgradeV3ToV4OnlyAddsTheLedgerTables() {
        assertEquals(4, CellScopeSchema.SCHEMA_VERSION)
        assertEquals(CellScopeSchema.V4_STATEMENTS, CellScopeSchema.upgradeStatements(3, 4))
        assertTrue(CellScopeSchema.V4_STATEMENTS.all { it.startsWith("CREATE TABLE IF NOT EXISTS") })
    }

    @Test fun codecsRoundTripSpeedVisitedAndSnapshotRecords() {
        val speed = SpeedResult(
            t = 1_767_268_800_000L,
            dlMbps = 142.5,
            ulMbps = 28.4,
            minRttMs = 19.2,
            server = "ndt-tokyo · Tokyo",
            rat = "NR",
            band = "n77",
            pci = 220,
            rsrp = -86,
            viaCellular = true,
            subId = 2,
            simLabel = "povo, \"main\"",
            cellId = 1234567890L,
            sinr = 16,
            lat = 35.6812,
            lon = 139.7671,
        )
        val speedJson = StructuredDataCodecs.encodeSpeedJson(speed)
        val decodedSpeed = StructuredDataCodecs.parseSpeedJsonObject(JsonParser.parseString(speedJson).asJsonObject)
        assertEquals(speed, decodedSpeed)

        val csv = StructuredDataCodecs.formatSpeedCsv(listOf(speed), utc)
        val parsedCsv = StructuredDataCodecs.parseSpeedCsv(StringReader(csv), utc)
        assertTrue(parsedCsv.verified)
        assertEquals(speed, parsedCsv.results.single())

        val cell = VisitedCell(
            key = "440-54:LTE:987654",
            plmn = "440-54",
            rat = "LTE",
            cellId = 987654L,
            band = "B3",
            pci = 179,
            arfcn = 1300,
            firstSeen = 1000L,
            lastSeen = 5000L,
            bestRsrp = -82,
            visits = 4,
            simLabels = setOf("povo", "docomo"),
            note = "station platform",
            modifiedAt = 5500L,
            gnbOrEnb = 3858L,
            sectorId = 6,
        )
        val cellJson = StructuredDataCodecs.encodeVisitedCellJson(cell)
        assertEquals(cell, StructuredDataCodecs.parseVisitedCellJson(JsonParser.parseString(cellJson).asJsonObject))

        val site = VisitedSite(
            key = "440-54:LTE:3858",
            plmn = "440-54",
            rat = "LTE",
            siteId = 3858L,
            count = 6,
            sumW = 3.5,
            sumWLat = 124.88,
            sumWLon = 489.18,
            m2Lat = 0.001,
            m2Lon = 0.002,
            minLat = 35.68,
            maxLat = 35.69,
            minLon = 139.76,
            maxLon = 139.77,
            bestRsrp = -80,
            bestRsrpLat = 35.681,
            bestRsrpLon = 139.767,
            firstObservedAt = 1000L,
            lastObservedAt = 5000L,
            lastObsLat = 35.682,
            lastObsLon = 139.768,
            taSamples = listOf(TaSample(35.681, 139.767, 156.24)),
        )
        val siteJson = StructuredDataCodecs.encodeVisitedSiteJson(site)
        assertEquals(site, StructuredDataCodecs.parseVisitedSiteJson(JsonParser.parseString(siteJson).asJsonObject))

        val portable = PortableSnapshotRecord(
            record = SnapshotRecord(
                t = 1_767_268_800_000L,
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
                detailJson = """{"takenAt":1767268800000}""",
            ),
            sessionStartT = 1_767_268_000_000L,
            sessionEndT = 1_767_269_000_000L,
            sessionKind = SessionKind.RECORD,
            sessionSubId = 2,
        )
        val snapJson = StructuredDataCodecs.encodePortableSnapshotJson(portable)
        val decodedSnap = StructuredDataCodecs.parsePortableSnapshotJson(JsonParser.parseString(snapJson).asJsonObject)
        assertEquals(portable, decodedSnap)
    }

    @Test fun retentionAndSizeCapNeverPruneStructuredTablesButCountTheirSize() = runBlocking {
        val db = FakeMeasurementDb(bytesPerSample = 100L, bytesPerStructuredRow = 50L)
        val day = 24 * 60 * 60_000L
        val now = 20 * day
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(
            db = db,
            ioDispatcher = Dispatchers.Unconfined,
            scope = scope,
            retentionMs = RetentionPolicy.retentionMsForDays(1),
            clock = { now },
            maxSizeBytes = 250L,
            sizePruneBatch = 1,
        )
        try {
            // Very old structured records (day 1) + old & recent measurement samples.
            db.insertSpeedTest(SpeedResult(1 * day, 100.0, 20.0, 15.0, "s", "LTE", "B3", 10, -90))
            db.upsertVisitObservation(
                cell = VisitedCell("440-54:LTE:1", "440-54", "LTE", 1L, "B3", 10, 1300, 1 * day, 1 * day, -90, 1, setOf("povo")),
                site = VisitedSite("440-54:LTE:1", "440-54", "LTE", 1L, 1, 1.0, 35.0, 139.0, 0.0, 0.0, 35.0, 35.0, 139.0, 139.0, -90, 35.0, 139.0, 1 * day, 1 * day, 35.0, 139.0),
            )
            val sessionId = db.insertSession(19 * day, 20 * day, SessionKind.SAVED, "recent", null)
            db.insertSnapshotIfAbsent(
                SnapshotRecord(t = 1 * day, filePath = "snapshots/old.png", servingSummary = "LTE B3 · PCI 10", sessionId = sessionId),
            )
            // 4 rows in structured tables = 200 bytes. Add 1 old unprotected sample + 2 recent unprotected samples.
            db.insertBatch(
                listOf(
                    SampleRecord(t = 1 * day, subId = 1, rat = Rat.LTE),
                    SampleRecord(t = 19 * day + 100L, subId = 1, rat = Rat.LTE),
                    SampleRecord(t = 20 * day - 100L, subId = 1, rat = Rat.LTE),
                ),
                emptyList(),
            )

            // Prune removes the old unprotected sample, then size-cap removes remaining unprotected samples,
            // while structured tables remain completely untouched.
            val pruned = repo.pruneNow()
            assertEquals(1, pruned)
            assertEquals(1, db.listSpeedTests().size)
            assertEquals(1, db.listVisitedCells().size)
            assertEquals(1, db.listVisitedSites().size)
            assertEquals(1, db.listSnapshots().size)
            // Usage reflects both structured rows (200 B) and surviving session-protected samples (200 B).
            assertEquals(400L, repo.storageUsage.value.totalBytes)

            // Clear unprotected history also leaves structured tables untouched.
            repo.clearUnprotectedHistory()
            assertEquals(1, db.listSpeedTests().size)
            assertEquals(1, db.listVisitedCells().size)
            assertEquals(1, db.listVisitedSites().size)
            assertEquals(1, db.listSnapshots().size)

            // Deleting the linked session clears sessionId on the snapshot without deleting it.
            repo.deleteSessions(listOf(sessionId))
            val snap = db.getSnapshotByPath("snapshots/old.png")
            assertNotNull(snap)
            assertNull(snap!!.sessionId)
            assertFalse(db.listSnapshots().isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
