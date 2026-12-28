package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSummary
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.VisitedCellsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VisitedCellsStoreTest {

    private fun sim(id: Int = 1, label: String = "povo") = SimInfo(id, id, 0, label, false, true, false)

    private fun servingCell(
        cellId: Long,
        gnbOrEnb: Long,
        rsrp: Int = -88,
        timestampNanos: Long = 10_000_000_000L,
    ) = CellEntry(
        rat = Rat.LTE,
        registered = true,
        isPrimary = true,
        isSecondary = false,
        mcc = "440",
        mnc = "54",
        operator = "KDDI",
        cellId = cellId,
        gnbOrEnb = gnbOrEnb,
        sectorId = (cellId and 0xFF).toInt(),
        pci = 179,
        tac = 12345,
        arfcn = 1300,
        bands = listOf(3),
        bandwidthKhz = 20_000,
        dlMhz = 1815.0,
        ulMhz = 1720.0,
        rssi = -75,
        rsrp = rsrp,
        rsrq = -10,
        sinr = 12,
        cqi = 11,
        ta = 3,
        csiRsrp = null,
        csiRsrq = null,
        csiSinr = null,
        level = 4,
        asuLevel = 50,
        timestampNanos = timestampNanos,
    )

    @Test fun observeUpsertsChangedRowsAndUpdatesSiteEstimate() = runBlocking {
        val db = FakeMeasurementDb()
        var nowMs = 1_000_000L
        var nowNanos = 15_000_000_000L
        val store = VisitedCellsStore(
            db = db,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
            elapsedRealtimeNanos = { nowNanos },
        )

        val snap1 = Snapshot(
            cells = listOf(servingCell(cellId = 1001L, gnbOrEnb = 40L, rsrp = -90, timestampNanos = 10_000_000_000L)),
            network = NetworkState(serviceState = "IN_SERVICE"),
            sim = sim(),
            location = 35.6812 to 139.7671,
            locationAccuracyM = 8f,
        )
        store.observe(snap1)
        assertFalse(store.failed.value)
        assertEquals(1, db.visitUpsertCount)
        assertEquals(1, store.entries.value.size)
        assertEquals(1, store.sites.value.size)
        assertEquals(1, db.listVisitedCells().single().visits)

        // Identical sample token is skipped without touching DB.
        store.observe(snap1)
        assertEquals(1, db.visitUpsertCount)

        // Second cell observation touches only that cell (and its site).
        nowMs += 10_000L
        nowNanos += 10_000_000_000L
        val snap2 = Snapshot(
            cells = listOf(servingCell(cellId = 2002L, gnbOrEnb = 50L, rsrp = -82, timestampNanos = 20_000_000_000L)),
            network = NetworkState(serviceState = "IN_SERVICE"),
            sim = sim(),
            location = 35.6900 to 139.7700,
            locationAccuracyM = 10f,
        )
        store.observe(snap2)
        assertEquals(2, db.visitUpsertCount)
        assertEquals(2, store.entries.value.size)
        assertEquals(2, store.sites.value.size)

        // Editing a note updates only that single cell row in SQLite.
        nowMs += 5_000L
        store.setNote("440-54:LTE:1001", "  near exit  ")
        assertEquals(1, db.noteUpdateCount)
        assertEquals("near exit", db.getVisitedCell("440-54:LTE:1001")?.note)
        assertEquals("near exit", store.entries.value.first { it.key == "440-54:LTE:1001" }.note)

        // A fresh store instance reloads persisted cells and sites from SQLite.
        val reloaded = VisitedCellsStore(db, Dispatchers.Unconfined, { nowMs }, { nowNanos })
        reloaded.reload()
        assertEquals(2, reloaded.entries.value.size)
        assertEquals(2, reloaded.sites.value.size)
        assertEquals("near exit", reloaded.entries.value.first { it.key == "440-54:LTE:1001" }.note)
    }

    private var nowMs = 1_800_000_000_000L
    private val db = FakeMeasurementDb()
    private val store = VisitedCellsStore(db, Dispatchers.Unconfined, { nowMs }, { 15_000_000_000L })

    /** povo is selected and in service; IIJ stands by on [standby]. */
    private fun dual(standby: CellEntry?, service: String = "IN_SERVICE") = Snapshot(
        cells = listOf(servingCell(cellId = 1001L, gnbOrEnb = 40L)),
        network = NetworkState(serviceState = "IN_SERVICE"),
        sim = sim(1, "povo"),
        sims = listOf(sim(1, "povo"), sim(2, "IIJ")),
        simSummaries = mapOf(2 to SimSummary(2, service = service, rsrp = -101, cell = standby)),
        location = 35.6812 to 139.7671,
        locationAccuracyM = 8f,
    )

    private fun docomo(cellId: Long, pci: Int? = 5, bands: List<Int> = listOf(1)) =
        servingCell(cellId, cellId shr 8, rsrp = -50, timestampNanos = 0L).copy(mnc = "10", pci = pci, bands = bands)

    @Test fun standbySimIsRecordedWithItsOwnSignalAndWrittenNowAndThen() = runBlocking {
        store.observe(dual(docomo(512L)))
        val cell = db.getVisitedCell("440-10:LTE:512")!!
        assertEquals(setOf("IIJ"), cell.simLabels)
        assertEquals(-101, cell.bestRsrp)
        assertEquals(1, cell.visits)
        assertEquals(2, db.visitUpsertCount)

        nowMs += 1_000
        store.observe(dual(docomo(512L)))
        assertEquals(2, db.visitUpsertCount)

        nowMs += 10_000
        store.observe(dual(docomo(512L, pci = null, bands = emptyList())))
        val later = db.getVisitedCell("440-10:LTE:512")!!
        assertEquals(nowMs, later.lastSeen)
        assertEquals("staying is one visit", 1, later.visits)
        assertEquals("a bare registration keeps the scanned PCI", 5, later.pci)
        assertEquals(cell.band, later.band)
    }

    @Test fun standbySimOutOfServiceIsNotRecordedAndReturningIsANewVisit() = runBlocking {
        store.observe(dual(docomo(512L)))
        nowMs += 1_000
        store.observe(dual(docomo(512L), service = "OUT_OF_SERVICE"))
        assertEquals(1, db.getVisitedCell("440-10:LTE:512")!!.visits)
        nowMs += 1_000
        store.observe(dual(docomo(512L)))
        assertEquals(2, db.getVisitedCell("440-10:LTE:512")!!.visits)
    }

    @Test fun deletedCellInUseComesBackAsAFirstVisit() = runBlocking {
        store.observe(dual(docomo(512L)))
        store.setSiteLabel("440-10:LTE:2", "Station", "")
        assertEquals("Station", store.labels.value["440-10:LTE:2"]?.name)
        store.delete(setOf("440-10:LTE:512"), "440-10:LTE:2")
        assertEquals(listOf("440-54:LTE:1001"), store.entries.value.map { it.key })
        assertEquals(emptyMap<String, Any>(), store.labels.value)
        assertEquals(emptyList<Any>(), store.days(listOf("440-10:LTE:512")))
        assertEquals(listOf(40L), store.sites.value.map { it.siteId })

        nowMs += 1_000
        store.observe(dual(docomo(512L)))
        val again = db.getVisitedCell("440-10:LTE:512")!!
        assertEquals(1, again.visits)
        assertEquals(nowMs, again.firstSeen)
    }

    @Test fun resettingAnEstimateKeepsTheCellsAndName() = runBlocking {
        store.observe(dual(null))
        store.setSiteLabel("440-54:LTE:40", "Home", "")
        store.resetEstimate("440-54:LTE:40")
        assertEquals(emptyList<Any>(), store.sites.value)
        assertEquals(1, store.entries.value.size)
        assertEquals("Home", store.labels.value["440-54:LTE:40"]?.name)
    }

    @Test fun daysAreFilledFromSamplesOnceEvenAfterTodayWasRecordedLive() = runBlocking {
        val day = 86_400_000L
        fun at(t: Long) = SampleRecord(t = t, subId = 1, rat = Rat.LTE, band = "B3", pci = 179, rsrp = -90, mcc = "440", mnc = "54", cellId = 1001L)
        db.samples += listOf(at(nowMs - 3 * day), at(nowMs - 3 * day + 1_000), at(nowMs - day), at(nowMs - 10))
        store.observe(dual(null))
        store.fillDays()
        val days = store.days(listOf("440-54:LTE:1001")).sortedBy { it.day }
        assertEquals(listOf(3L, 1L, 0L), days.map { CellDay.dayOf(nowMs) - it.day })
        assertEquals(nowMs - 3 * day + 1_000, days[0].lastT)
        assertEquals("live and stored readings of today are one day", nowMs - 10 to nowMs, days[2].firstT to days[2].lastT)

        val cell = store.entries.value.single()
        assertEquals("the ledger takes the earlier reading too", nowMs - 3 * day, cell.firstSeen)
        assertEquals(cell, db.getVisitedCell(cell.key))

        db.samples += at(nowMs - 2 * day)
        store.fillDays()
        assertEquals(3, db.cellDays.size)
        store.fillDays(force = true)
        assertEquals(4, db.cellDays.size)
    }
}
