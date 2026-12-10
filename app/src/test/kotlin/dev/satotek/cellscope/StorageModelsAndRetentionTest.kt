package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageModelsAndRetentionTest {

    private fun servingCell() = CellEntry(
        rat = Rat.LTE,
        registered = true,
        isPrimary = true,
        isSecondary = false,
        mcc = "440",
        mnc = "54",
        operator = "KDDI",
        cellId = 123456789L,
        gnbOrEnb = 482253L,
        sectorId = 21,
        pci = 179,
        tac = 12345,
        arfcn = 1300,
        bands = listOf(3),
        bandwidthKhz = 20_000,
        dlMhz = 1815.0,
        ulMhz = 1720.0,
        rssi = -75,
        rsrp = -89,
        rsrq = -11,
        sinr = 9,
        cqi = 12,
        ta = 7,
        csiRsrp = null,
        csiRsrq = null,
        csiSinr = null,
        level = 3,
        asuLevel = 51,
        timestampNanos = 0L,
    )

    @Test fun sampleRecordCapturesServingAndRoundTripsSignalSample() {
        val nb = NbSample(Rat.NR, "n77", 220, 647328, -108, -13, 2)
        val signal = SignalSample(
            t = 1_700_000_000_000L,
            rat = Rat.LTE,
            band = "B3",
            pci = 179,
            rsrp = -89,
            rsrq = -11,
            sinr = 9,
            nrRsrp = -108,
            nrRsrq = -13,
            nrSinr = 2,
            nrPci = 220,
            rxBps = 12_000_000L,
            txBps = 1_500_000L,
            ccCount = 3,
            ccLte = 2,
            ccNr = 1,
            neighbours = listOf(nb),
            rttMs = 24.5,
            passive = false,
            lat = 35.6812,
            lon = 139.7671,
        )
        val snap = Snapshot(
            cells = listOf(servingCell()),
            network = NetworkState(overrideNetworkType = "NR_NSA", nrState = "CONNECTED", operatorName = "KDDI"),
            location = 35.6812 to 139.7671,
            locationAccuracyM = 8.5f,
        )

        val record = SampleRecord.fromSnapshot(snap, signal, subId = 2, slot = 0, simLabel = "povo")

        assertEquals(2, record.subId)
        assertEquals(0, record.slot)
        assertEquals("povo", record.simLabel)
        assertEquals("NR_NSA", record.overrideType)
        assertEquals("CONNECTED", record.nrState)
        assertEquals("440", record.mcc)
        assertEquals("54", record.mnc)
        assertEquals("KDDI", record.operator)
        assertEquals(123456789L, record.cellId)
        assertEquals(482253L, record.siteId)
        assertEquals(21, record.sectorId)
        assertEquals(12345, record.tac)
        assertEquals(1300, record.arfcn)
        assertEquals(1815.0, record.dlMhz!!, 1e-6)
        assertEquals(20_000, record.bwKhz)
        assertEquals(12, record.cqi)
        assertEquals(7, record.ta)
        assertEquals(3, record.level)
        assertEquals(8.5f, record.accM)
        // The fix's accuracy comes from the snapshot and travels back with the sample.
        assertEquals(signal.copy(accM = 8.5f), record.toSignalSample())
    }

    @Test fun nonFiniteFloatsAreNormalisedToNull() {
        val signal = SignalSample(
            t = 1000L,
            rat = Rat.LTE,
            band = "B3",
            pci = 1,
            rsrp = -90,
            rsrq = -10,
            sinr = 5,
            rttMs = Double.NaN,
            lat = Double.POSITIVE_INFINITY,
            lon = Double.NEGATIVE_INFINITY,
        )
        val record = SampleRecord.fromSignalSample(1, signal)
        assertNull(record.rttMs)
        assertNull(record.lat)
        assertNull(record.lon)
    }

    @Test fun cellEventMapsToEventRecordWithJsonDetail() {
        val a = SignalSample(1000L, Rat.LTE, "B3", 10, -95, -12, 3)
        val b = SignalSample(2000L, Rat.NR, "n77", 200, -88, -10, 14)
        val ratEvent = EventRecord.fromCellEvent(1, CellEvent(2000L, a, b))
        assertEquals(EventRecord.KIND_RAT_CHANGE, ratEvent.kind)
        assertEquals(1, ratEvent.subId)
        val detail = ratEvent.detail!!
        assertTrue(detail.contains("\"change\":\"RAT\""))
        assertTrue(detail.contains("\"pci\":200"))

        val c = SignalSample(3000L, Rat.NR, "n77", 201, -85, -9, 15)
        val hoEvent = EventRecord.fromCellEvent(1, CellEvent(3000L, b, c))
        assertEquals(EventRecord.KIND_CELL_CHANGE, hoEvent.kind)
        assertTrue(hoEvent.detail!!.contains("\"change\":\"HO\""))
    }

    @Test fun retentionPrunesOldUnprotectedRowsAndKeepsSessionRows() {
        val cutoff = 10_000L
        val closedSession = SessionRecord(1, startT = 2_000L, endT = 4_000L, kind = SessionKind.RECORD, name = "s1", subId = null)
        val simScopedSession = SessionRecord(2, startT = 5_000L, endT = 6_000L, kind = SessionKind.SAVED, name = "s2", subId = 2)
        val openSession = SessionRecord(3, startT = 9_000L, endT = null, kind = SessionKind.RECORD, name = "s3", subId = null)
        val sessions = listOf(closedSession, simScopedSession, openSession)

        // Older than cutoff and outside every session -> prune.
        assertTrue(RetentionPolicy.shouldPrune(1_999L, 1, cutoff, sessions))
        // Inside closed all-SIM session -> keep.
        assertFalse(RetentionPolicy.shouldPrune(2_000L, 1, cutoff, sessions))
        assertFalse(RetentionPolicy.shouldPrune(4_000L, 2, cutoff, sessions))
        // Gap between sessions -> prune.
        assertTrue(RetentionPolicy.shouldPrune(4_001L, 1, cutoff, sessions))
        // Inside SIM-2-only session -> protect SIM 2, prune SIM 1.
        assertFalse(RetentionPolicy.shouldPrune(5_500L, 2, cutoff, sessions))
        assertTrue(RetentionPolicy.shouldPrune(5_500L, 1, cutoff, sessions))
        // Inside open session -> protect even before cutoff.
        assertFalse(RetentionPolicy.shouldPrune(9_500L, 1, cutoff, sessions))
        // Newer than cutoff -> never prune.
        assertFalse(RetentionPolicy.shouldPrune(10_000L, 1, cutoff, sessions))
    }

    @Test fun sessionSampleSelectionPrefersActiveSamplesForAllSimSessions() {
        val allSimSession = SessionRecord(1, startT = 1_000L, endT = 3_000L, kind = SessionKind.RECORD, name = "all", subId = null)
        val rows = listOf(
            SampleRecord(id = 1, t = 1_000L, subId = 1, passive = false, rat = Rat.LTE, rsrp = -85),
            SampleRecord(id = 2, t = 1_000L, subId = 2, passive = true, rat = Rat.LTE, rsrp = -100),
            SampleRecord(id = 3, t = 2_000L, subId = 1, passive = false, rat = Rat.LTE, rsrp = -86),
            SampleRecord(id = 4, t = 2_000L, subId = 2, passive = true, rat = Rat.LTE, rsrp = -101),
            SampleRecord(id = 5, t = 4_000L, subId = 1, passive = false, rat = Rat.LTE, rsrp = -80),
        )

        val selected = RetentionPolicy.selectSessionSamples(rows, allSimSession)
        assertEquals(listOf(1L, 3L), selected.map { it.id })

        // SIM-specific session retains its own passive stretches.
        val sim2Session = allSimSession.copy(subId = 2)
        val sim2Rows = RetentionPolicy.selectSessionSamples(rows, sim2Session)
        assertEquals(listOf(2L, 4L), sim2Rows.map { it.id })
    }
}
