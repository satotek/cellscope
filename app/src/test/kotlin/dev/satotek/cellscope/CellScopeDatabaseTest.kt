package dev.satotek.cellscope

import dev.satotek.cellscope.data.map.TrackGeoJson
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.storage.CellScopeDatabase
import dev.satotek.cellscope.data.storage.RangePreview
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLabel
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.engine.HistoryStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.random.Random

/** The SQL that [FakeMeasurementDb] can only imitate, against a real SQLite. */
@RunWith(RobolectricTestRunner::class)
class CellScopeDatabaseTest {
    private val db = CellScopeDatabase(RuntimeEnvironment.getApplication(), "test.db")

    @After fun close() = db.close()

    private fun sample(t: Long, subId: Int = 1, pci: Int? = 1, rsrp: Int? = -90, passive: Boolean = false) =
        SampleRecord(t = t, subId = subId, rat = Rat.LTE, band = "B3", pci = pci, rsrp = rsrp, passive = passive)

    @Test fun rangePreviewMatchesTheOneBuiltFromLoadedSamples() {
        val rnd = Random(7)
        val rows = List(2_000) { i ->
            SampleRecord(
                // Repeated timestamps check that ties keep insertion order.
                t = 1_000L + (i / 2) * 1_337L,
                subId = 1 + rnd.nextInt(2),
                rat = if (rnd.nextInt(10) == 0) Rat.NR else Rat.LTE,
                band = if (rnd.nextInt(10) == 0) "B1" else "B3",
                pci = rnd.nextInt(4).takeIf { it != 0 },
                rsrp = if (rnd.nextInt(5) == 0) null else -70 - rnd.nextInt(50),
                nrRsrp = if (rnd.nextInt(2) == 0) null else -80,
            )
        }
        db.insertBatch(rows, emptyList())
        val from = 50_000L
        val to = 900_000L
        val expected = RangePreview.of(from, to, db.querySamples(from, to, subId = 1).map { it.toSignalSample() })
        val actual = db.rangePreview(from, to, subId = 1)
        assertTrue(expected.cellChanges > 100)
        assertEquals(expected, actual)
    }

    @Test fun pagesTogetherAreTheWholeRange() {
        val nb = NbSample(Rat.LTE, "B1", 7, 100, -100, -12, 3)
        val rows = List(1_300) { i ->
            // Three samples share each timestamp, so pages end between equal ones.
            sample(1_000L + i / 3, subId = 1 + i % 2, passive = i % 5 == 0).copy(neighbours = if (i % 4 == 0) listOf(nb) else emptyList())
        }
        db.insertBatch(rows, emptyList())
        db.insertSession(1_000L, 1_100L, SessionKind.SAVED, "s", null)

        fun all(query: (SampleRecord?) -> List<SampleRecord>) = buildList<SampleRecord> {
            while (true) addAll(query(lastOrNull()).ifEmpty { break })
        }
        for (sub in listOf(null, 1)) {
            for (passive in listOf(true, false)) {
                assertEquals(
                    db.querySamples(1_050L, 1_400L, sub, passive),
                    all { db.querySamplePage(1_050L, 1_400L, sub, passive, it, limit = 100, withNeighbours = true) },
                )
            }
        }
        val every = db.querySamples(0L, Long.MAX_VALUE)
        assertEquals(every.filter { it.t > 1_100L }, all { db.queryUnprotectedPage(it, limit = 100) })
        val bare = db.querySamplePage(0L, Long.MAX_VALUE, null, true, null, limit = 2_000, withNeighbours = false)
        assertTrue(bare.all { it.neighbours.isEmpty() })
        val found = db.neighboursOf(bare.map { it.id })
        assertEquals(every, bare.map { it.copy(neighbours = found[it.id].orEmpty()) })
    }

    @Test fun rangePreviewOfAnEmptyRangeHasNoReadings() {
        assertNull(db.sampleTimeSpan(0, 1_000, subId = 1))
        val p = db.rangePreview(0, 1_000, subId = 1)
        assertEquals(0, p.sampleCount)
        assertTrue(p.rsrp.all { it == null })
    }

    /** An hour parked, a drive with handovers, a pause in logging, then parked again. */
    private fun parkedAndDriven(): List<SampleRecord> {
        val nb = NbSample(Rat.LTE, "B1", 7, 100, -100, -12, 3)
        var t = 1_000_000L
        return List(8_000) { i ->
            t += if (i == 6_000) 300_000L else 1_000L
            val step = (i - 3_600).coerceIn(0, 600)
            sample(t, pci = step / 100, rsrp = -80 - i % 30).copy(
                lat = 35.0 + step * 1e-4,
                lon = if (i % 1_000 == 999) null else 139.0,
                accM = 10f,
                rttMs = 20.0,
                neighbours = listOf(nb),
            )
        }
    }

    @Test fun shortTracksAreReturnedWholeWithoutNeighbours() {
        val rows = parkedAndDriven()
        db.insertBatch(rows, emptyList())
        val track = db.queryTrackSamples(0, Long.MAX_VALUE, subId = null, includePassive = false, thinAbove = rows.size)
        assertEquals(rows.map { it.copy(neighbours = emptyList()).toSignalSample() }, track.samples)
        assertEquals(rows.count { it.lon != null }, track.locatedCount)
    }

    @Test fun thinningALongTrackKeepsItsShapeEventsAndPauses() {
        val rows = parkedAndDriven()
        db.insertBatch(rows, emptyList())
        val full = rows.map { it.copy(neighbours = emptyList()).toSignalSample() }
        val track = db.queryTrackSamples(0, Long.MAX_VALUE, subId = null, includePassive = false, thinAbove = 100)
        val thin = track.samples

        assertTrue("${thin.size} rows left", thin.size < 1_300)
        assertTrue(full.containsAll(thin))
        assertEquals(rows.count { it.lon != null }, track.locatedCount)
        assertEquals(HistoryStore.eventsFrom(full).map { it.t }, HistoryStore.eventsFrom(thin).map { it.t })
        assertEquals(full.map { it.lat to it.lon }.distinct(), thin.map { it.lat to it.lon }.distinct())
        assertEquals(1, thin.zipWithNext().count { (a, b) -> b.t - a.t > TrackGeoJson.GAP_MS })
    }

    @Test fun closedSessionCountsFollowLateInsertsAndOpenOnesGrow() {
        db.insertBatch(listOf(sample(1_000), sample(1_500, subId = 2, passive = true), sample(2_000)), emptyList())
        val all = db.insertSession(1_000, 2_000, SessionKind.SAVED, "all", null)
        val standby = db.insertSession(1_000, 2_000, SessionKind.SAVED, "sub", 2)
        val open = db.insertSession(1_800, null, SessionKind.RECORD, "open", null)
        fun counts() = db.listSessions().associate { it.id to it.sampleCount }
        assertEquals(mapOf(all to 2, standby to 1, open to 1), counts())

        db.insertBatch(listOf(sample(3_000)), emptyList())
        assertEquals(mapOf(all to 2, standby to 1, open to 2), counts())

        db.insertBatch(listOf(sample(1_200)), emptyList())
        assertEquals(mapOf(all to 3, standby to 1, open to 2), counts())

        db.closeSession(open, 2_500)
        assertEquals(1, db.getSession(open)!!.sampleCount)
    }

    @Test fun trackSamplesCarryTotalsAndCells() {
        val here = sample(1_000, rsrp = -80).copy(mcc = "440", mnc = "10", cellId = 5L)
        db.insertBatch(listOf(here, here.copy(t = 2_000, rsrp = null, nrRsrp = -90), sample(3_000, rsrp = null)), emptyList())
        val track = db.queryTrackSamples(0, 9_000, subId = null, includePassive = false, thinAbove = 1)
        assertEquals(3, track.totalCount)
        assertEquals(-85.0, track.meanRsrp!!, 1e-9)
        assertEquals(setOf("440-10:LTE:5"), track.cells)
    }

    @Test fun hasFixNeedsAPositionInsideTheRange() {
        db.insertBatch(listOf(sample(1_000), sample(5_000).copy(lat = 35.0, lon = 139.0)), emptyList())
        assertFalse(db.hasFix(0, 4_999))
        assertTrue(db.hasFix(5_000, 5_000))
    }

    @Test fun oldestUnprotectedTimeSkipsWhatSessionsKeep() {
        assertNull(db.oldestUnprotectedTime())
        db.insertBatch(listOf(sample(1_000), sample(2_000), sample(3_000)), emptyList())
        db.insertSession(1_000, 2_000, SessionKind.SAVED, "all", null)
        assertEquals(3_000L, db.oldestUnprotectedTime())
    }

    @Test fun hasUnprotectedSamplesSeesOnlyRowsOutsideSessions() {
        assertFalse(db.hasUnprotectedSamples())
        db.insertBatch(listOf(sample(1_000), sample(2_000)), emptyList())
        assertTrue(db.hasUnprotectedSamples())
        db.insertSession(1_000, 2_000, SessionKind.SAVED, "all", null)
        assertFalse(db.hasUnprotectedSamples())
    }

    private fun visited(cellId: Long) = VisitedCell("440-10:LTE:$cellId", "440-10", "LTE", cellId, "B3", 1, 1300, 1L, 2L, -90, 1, setOf("a"))

    @Test fun cellDaysWidenAndKeepAReadingAgainstAMissingOne() {
        db.mergeCellDays(listOf(CellDay("a", 5, 100, 200, null), CellDay("a", 5, 50, 150, -90), CellDay("a", 5, 120, 300, null), CellDay("a", 5, 120, 130, -80)))
        db.mergeCellDays(listOf(CellDay("b", 6, 1, 2, null)))
        assertEquals(listOf(CellDay("a", 5, 50, 300, -80)), db.listCellDays(listOf("a")))
        assertEquals(2, db.listCellDays().size)
        assertTrue(db.hasCellDaysBefore(6))
        assertFalse(db.hasCellDaysBefore(5))
    }

    @Test fun daysFromSamplesCoverOnlyCellsInTheLedger() {
        fun at(t: Long, cellId: Long?, rsrp: Int?) =
            SampleRecord(t = t, subId = 1, rat = Rat.LTE, band = "B3", pci = 1, rsrp = rsrp, mcc = "440", mnc = "10", cellId = cellId)
        db.insertBatch(listOf(at(10, 1, -90), at(20, 1, -85), at(30, 1, null), at(40, 2, -70), at(50, null, -60), at(99, 1, -50)), emptyList())
        db.upsertVisitObservation(visited(1), null)
        assertEquals(listOf(CellDay("440-10:LTE:1", 7, 10, 30, -85)), db.cellDaysFromSamples(7, 0, 60))
    }

    @Test fun deletingAVisitedSiteTakesItsCellsDaysAndLabel() {
        db.upsertVisitObservation(visited(1), null, CellDay("440-10:LTE:1", 1, 1, 2, -90))
        db.upsertVisitObservation(visited(2), null, CellDay("440-10:LTE:2", 1, 1, 2, -90))
        db.putSiteLabel(SiteLabel("s", "Home", "", 5))
        db.putSiteLabel(SiteLabel("t", "Work", "", 5))
        db.putSiteLabel(SiteLabel("t", " ", "", 6))
        assertEquals(listOf(SiteLabel("s", "Home", "", 5)), db.listSiteLabels())
        db.deleteVisited(listOf("440-10:LTE:1"), "s")
        assertEquals(listOf("440-10:LTE:2"), db.listVisitedCells().map { it.key })
        assertEquals(listOf("440-10:LTE:2"), db.listCellDays().map { it.cellKey })
        assertTrue(db.listSiteLabels().isEmpty())
    }
}
