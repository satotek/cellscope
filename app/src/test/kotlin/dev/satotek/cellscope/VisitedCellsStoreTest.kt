package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.telephony.SimInfo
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
}
