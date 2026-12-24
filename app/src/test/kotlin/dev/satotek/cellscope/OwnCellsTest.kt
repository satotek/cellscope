package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.telephony.OwnCells
import dev.satotek.cellscope.data.telephony.asPlmn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OwnCellsTest {
    private fun cell(
        mnc: String?,
        registered: Boolean,
        secondary: Boolean = false,
        primary: Boolean = registered && !secondary,
        pci: Int = 1,
    ) = CellEntry(
        rat = Rat.LTE, registered = registered, isPrimary = primary, isSecondary = secondary,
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
        assertEquals(listOf(own, neighbour), OwnCells.keep(listOf(foreign, own, neighbour), setOf("44050"), setOf("44010")))
    }

    @Test fun anUnregisteredPrimaryCellFromTheOtherSimIsDropped() {
        // The modem sometimes marks the leak as primary serving without marking it registered.
        val own = cell("10", registered = true, pci = 1)
        val leaked = cell("50", registered = false, primary = true, pci = 2)
        assertEquals(listOf(own), OwnCells.keep(listOf(leaked, own), setOf("44010"), setOf("44050")))
    }

    @Test fun aSiblingPlmnOfTheSameOperatorStays() {
        // Registration still on the NR PLMN after falling back to an LTE cell on 440-50.
        val lte = cell("50", registered = true)
        assertEquals(listOf(lte), OwnCells.keep(listOf(lte), setOf("44054"), setOf("44010")))
    }

    @Test fun bothSimsOnTheSameMultiPlmnOperatorKeepTheirCells() {
        // Two KDDI SIMs: one is registered on 440-54 while its LTE cell is still 440-50.
        val lte = cell("50", registered = true)
        assertEquals(listOf(lte), OwnCells.keep(listOf(lte), setOf("44050", "44054"), setOf("44050", "44054")))
    }

    @Test fun aSiblingPlmnOfTheOtherSimIsAlsoForeign() {
        // KDDI SIM reports 440-54 while the modem leaks its 440-50 cell into the IIJ scan.
        val own = cell("10", registered = true, pci = 1)
        val leaked = cell("50", registered = true, pci = 2)
        assertEquals(
            listOf(own),
            OwnCells.keep(listOf(own, leaked), setOf("44010"), setOf("44050", "44054")),
        )
    }

    @Test fun aScanOfOnlyTheOtherSimsCellIsEmptied() {
        // KDDI SIM, IIJ on docomo: scans alternated between the two serving cells.
        val ownSecondary = cell("50", registered = true, secondary = true, pci = 2)
        val foreign = cell("10", registered = true, pci = 71)
        assertEquals(listOf(ownSecondary), OwnCells.keep(listOf(foreign, ownSecondary), setOf("44050"), setOf("44010")))
        assertEquals(emptyList<Any>(), OwnCells.keep(listOf(foreign), setOf("44050"), setOf("44010")))
    }

    @Test fun theOnlyServingCellStaysWhileTheOwnNetworkIsUnknown() {
        val only = cell("10", registered = true)
        assertEquals(listOf(only), OwnCells.keep(listOf(only), emptySet(), setOf("44010")))
    }

    @Test fun secondariesStay() {
        val own = cell("50", registered = true, pci = 2)
        val sibling = cell("10", registered = true, secondary = true)
        assertEquals(listOf(own, sibling), OwnCells.keep(listOf(own, sibling), setOf("44050"), setOf("44010")))
    }

    @Test fun nothingIsDroppedWhenBothSimsShareTheNetwork() {
        val cells = listOf(cell("50", registered = true, pci = 1), cell("50", registered = true, pci = 2))
        assertEquals(cells, OwnCells.keep(cells, setOf("44050"), setOf("44050")))
        assertEquals(cells, OwnCells.keep(cells, emptySet(), emptySet()))
    }

    @Test fun aWithheldRegistrationKeepsTheLastPlmns() {
        val previous = mapOf(2 to setOf("44050"), 3 to setOf("44010"))
        // Sub 2 redacted this time, sub 3 removed, sub 4 new.
        assertEquals(
            mapOf(2 to setOf("44050"), 4 to setOf("44020")),
            OwnCells.remember(mapOf(2 to emptySet(), 4 to setOf("44020")), previous),
        )
        // Sub 2 moved to its sibling PLMN; the old one is kept alongside it.
        assertEquals(
            mapOf(2 to setOf("44050", "44054")),
            OwnCells.remember(mapOf(2 to setOf("44054")), previous),
        )
        assertEquals(emptyMap<Int, Set<String>>(), OwnCells.remember(mapOf(5 to emptySet()), previous))
    }

    @Test fun aScanContributesEveryNamedCellPlmn() {
        val cells = listOf(cell("50", registered = true), cell("54", registered = false), cell(null, registered = false))
        assertEquals(setOf("44050", "44054"), OwnCells.cellPlmns(cells))
    }

    @Test fun simOperatorIsAcceptedOnlyAsANumericPlmn() {
        assertEquals("44050", "44050".asPlmn())
        assertEquals("310260", "310260".asPlmn())
        assertEquals("44054", " 44054 ".asPlmn())
        assertNull("".asPlmn())
        assertNull(null.asPlmn())
        assertNull("4405".asPlmn())
        assertNull("44050X".asPlmn())
    }
}
