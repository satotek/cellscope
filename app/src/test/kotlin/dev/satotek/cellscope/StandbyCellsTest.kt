package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.telephony.StandbyCells
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StandbyCellsTest {

    private val now = 100_000_000_000L

    private fun cell(
        cellId: Long? = 1L,
        pci: Int = 10,
        registered: Boolean = false,
        primary: Boolean = false,
        rsrp: Int? = null,
        ta: Int? = null,
        ageSeconds: Long = 1,
    ) = CellEntry(
        rat = Rat.LTE, registered = registered, isPrimary = primary, isSecondary = false,
        mcc = "440", mnc = "10", operator = "test",
        cellId = cellId, gnbOrEnb = null, sectorId = null,
        pci = pci, tac = null, arfcn = 6000, bands = listOf(19), bandwidthKhz = null,
        dlMhz = null, ulMhz = null,
        rssi = null, rsrp = rsrp, rsrq = null, sinr = null, cqi = null, ta = ta,
        csiRsrp = null, csiRsrq = null, csiSinr = null,
        level = 0, asuLevel = null, timestampNanos = now - ageSeconds * 1_000_000_000L,
    )

    @Test fun aScanOfTheRegisteredCellReplacesItsIdentity() {
        val scanned = cell(registered = true, primary = true, rsrp = -106, ta = 4)
        val neighbour = cell(cellId = 2, pci = 20, rsrp = -112)
        val (camped, others) = StandbyCells.merge(cell(), listOf(neighbour, scanned), now)
        assertSame(scanned, camped)
        assertEquals(listOf(neighbour), others)
    }

    @Test fun aHandoverSinceTheScanKeepsTheNewCellWithoutTheOldFigures() {
        val registration = cell(cellId = 9, pci = 90)
        val stale = cell(registered = true, primary = true, rsrp = -106)
        val (camped, others) = StandbyCells.merge(registration, listOf(stale), now)
        assertSame(registration, camped)
        assertEquals(emptyList<CellEntry>(), others)
    }

    @Test fun aScanTooOldToTrustIsDropped() {
        val registration = cell()
        val old = cell(registered = true, primary = true, rsrp = -106, ageSeconds = 21)
        val (camped, others) = StandbyCells.merge(registration, listOf(old, cell(cellId = 2, ageSeconds = 30)), now)
        assertSame(registration, camped)
        assertEquals(emptyList<CellEntry>(), others)
    }

    @Test fun withoutARegistrationTheScanIsTakenAsIs() {
        val scanned = cell(registered = true, primary = true, rsrp = -100)
        assertSame(scanned, StandbyCells.merge(null, listOf(scanned), now).first)
    }

    @Test fun neighboursComeStrongestFirst() {
        val weak = cell(cellId = 2, rsrp = -118)
        val strong = cell(cellId = 3, rsrp = -101)
        val unknown = cell(cellId = 4, rsrp = null)
        assertEquals(listOf(strong, weak, unknown), StandbyCells.merge(null, listOf(weak, unknown, strong), now).second)
    }

    @Test fun nothingScannedLeavesTheRegistration() {
        val registration = cell()
        assertSame(registration, StandbyCells.merge(registration, emptyList(), now).first)
        assertNull(StandbyCells.merge(null, emptyList(), now).first)
    }

    @Test fun aFreshScanOfTheCampedCellGivesTheSignal() {
        val registration = cell()
        val scanned = cell(registered = true, primary = true, rsrp = -97)
        val (camped, _) = StandbyCells.merge(registration, listOf(scanned), now)
        assertEquals(StandbyCells.Signal.SCAN, StandbyCells.signalSource(camped, registration, signalCell = registration))
    }

    @Test fun signalStrengthCountsOnlyForTheCellItArrivedOn() {
        val here = cell(cellId = 1)
        val moved = cell(cellId = 2, pci = 20)
        assertEquals(StandbyCells.Signal.CALLBACK, StandbyCells.signalSource(here, here, signalCell = here))
        assertEquals(StandbyCells.Signal.NONE, StandbyCells.signalSource(moved, moved, signalCell = here))
        assertEquals("nothing to compare against", StandbyCells.Signal.CALLBACK, StandbyCells.signalSource(moved, moved, signalCell = null))
    }
}
