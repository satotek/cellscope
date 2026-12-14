package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.telephony.OwnCells
import org.junit.Assert.assertEquals
import org.junit.Test

class OwnCellsTest {
    private fun cell(mnc: String?, registered: Boolean, secondary: Boolean = false, pci: Int = 1) = CellEntry(
        rat = Rat.LTE, registered = registered, isPrimary = registered && !secondary, isSecondary = secondary,
        mcc = mnc?.let { "440" }, mnc = mnc, operator = null,
        cellId = pci.toLong(), gnbOrEnb = null, sectorId = null,
        pci = pci, tac = null, arfcn = null, bands = emptyList(), bandwidthKhz = null,
        dlMhz = null, ulMhz = null,
        rssi = null, rsrp = null, rsrq = null, sinr = null, cqi = null, ta = null,
        csiRsrp = null, csiRsrq = null, csiSinr = null,
        level = 0, asuLevel = null, timestampNanos = 0L,
    )

    @Test fun theOtherSimsServingCellIsDropped() {
        val own = cell("50", registered = true, pci = 254)
        val foreign = cell("10", registered = true, pci = 73)
        val neighbour = cell("10", registered = false, pci = 5)
        assertEquals(listOf(own, neighbour), OwnCells.keep(listOf(foreign, own, neighbour), "44050", setOf("44010")))
    }

    @Test fun aSiblingPlmnOfTheSameOperatorStays() {
        // Registration still on the NR PLMN after falling back to an LTE cell on 440-50.
        val lte = cell("50", registered = true)
        assertEquals(listOf(lte), OwnCells.keep(listOf(lte), "44054", setOf("44010")))
    }

    @Test fun aScanOfOnlyTheOtherSimsCellIsEmptied() {
        // KDDI SIM, IIJ on docomo: scans alternated between the two serving cells.
        val ownSecondary = cell("50", registered = true, secondary = true, pci = 2)
        val foreign = cell("10", registered = true, pci = 71)
        assertEquals(listOf(ownSecondary), OwnCells.keep(listOf(foreign, ownSecondary), "44050", setOf("44010")))
        assertEquals(emptyList<Any>(), OwnCells.keep(listOf(foreign), "44050", setOf("44010")))
    }

    @Test fun theOnlyServingCellStaysWhileTheOwnRegistrationIsUnknown() {
        val only = cell("10", registered = true)
        assertEquals(listOf(only), OwnCells.keep(listOf(only), null, setOf("44010")))
    }

    @Test fun secondariesStay() {
        val own = cell("50", registered = true, pci = 2)
        val sibling = cell("10", registered = true, secondary = true)
        assertEquals(listOf(own, sibling), OwnCells.keep(listOf(own, sibling), "44050", setOf("44010")))
    }

    @Test fun nothingIsDroppedWhenBothSimsShareTheNetwork() {
        val cells = listOf(cell("50", registered = true, pci = 1), cell("50", registered = true, pci = 2))
        assertEquals(cells, OwnCells.keep(cells, "44050", setOf("44050")))
        assertEquals(cells, OwnCells.keep(cells, null, emptySet()))
    }

    @Test fun aWithheldRegistrationKeepsTheLastPlmn() {
        val previous = mapOf(2 to "44050", 3 to "44010")
        // Sub 2 redacted this time, sub 3 removed, sub 4 new.
        assertEquals(mapOf(2 to "44050", 4 to "44020"), OwnCells.remember(mapOf(2 to null, 4 to "44020"), previous))
        assertEquals(mapOf(2 to "44054"), OwnCells.remember(mapOf(2 to "44054"), previous))
        assertEquals(emptyMap<Int, String>(), OwnCells.remember(mapOf(5 to null), previous))
    }
}
