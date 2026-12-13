package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CarrierComponent
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SecondaryCells
import org.junit.Assert.assertEquals
import org.junit.Test

class SecondaryCellsTest {
    private fun cell(rat: Rat, pci: Int, arfcn: Int, rsrp: Int, registered: Boolean = false) = CellEntry(
        rat = rat, registered = registered, isPrimary = registered, isSecondary = false,
        mcc = "440", mnc = "50", operator = null,
        cellId = null, gnbOrEnb = null, sectorId = null,
        pci = pci, tac = null, arfcn = arfcn, bands = emptyList(), bandwidthKhz = null,
        dlMhz = null, ulMhz = null,
        rssi = null, rsrp = rsrp, rsrq = null, sinr = null, cqi = null, ta = null,
        csiRsrp = null, csiRsrq = null, csiSinr = null,
        level = 0, asuLevel = null, timestampNanos = 0L,
    )

    private fun cc(rat: Rat, arfcn: Int, pci: Int? = null, primary: Boolean = false) = CarrierComponent(
        status = if (primary) "PrimaryServing" else "SecondaryServing", rat = rat, band = null,
        dlArfcn = arfcn, ulArfcn = null, dlKhz = null, ulKhz = null, dlFreqKhz = null, ulFreqKhz = null,
        pci = pci, frequencyRange = null, contextIds = emptyList(),
    )

    private val pcc = cell(Rat.LTE, 392, 41040, -88, registered = true)
    private val lte56 = cell(Rat.LTE, 56, 40842, -96)
    private val nr731 = cell(Rat.NR, 731, 647328, -77)
    private val nr295 = cell(Rat.NR, 295, 647328, -89)
    private val other = cell(Rat.LTE, 339, 1850, -95)

    @Test fun aPciNamesTheCellExactly() {
        val m = SecondaryCells.match(listOf(pcc, nr731, nr295), listOf(cc(Rat.LTE, 41040, primary = true), cc(Rat.NR, 647328, pci = 295)))
        assertEquals(listOf(nr295), m.cells)
        assertEquals(emptySet<CellEntry>(), m.guessed)
    }

    @Test fun withoutAPciTheOnlyCellOnTheArfcnIsTheScc() {
        val m = SecondaryCells.match(listOf(pcc, lte56, other), listOf(cc(Rat.LTE, 41040, primary = true), cc(Rat.LTE, 40842)))
        assertEquals(listOf(lte56), m.cells)
        assertEquals(emptySet<CellEntry>(), m.guessed)
    }

    @Test fun severalCellsOnTheArfcnGiveTheStrongestAsAGuess() {
        val m = SecondaryCells.match(listOf(pcc, nr295, nr731), listOf(cc(Rat.NR, 647328)))
        assertEquals(listOf(nr731), m.cells)
        assertEquals(setOf(nr731), m.guessed)
    }

    @Test fun thePrimaryServingCellIsNeverAnScc() {
        val m = SecondaryCells.match(listOf(pcc), listOf(cc(Rat.LTE, 41040)))
        assertEquals(emptyList<CellEntry>(), m.cells)
    }
}
