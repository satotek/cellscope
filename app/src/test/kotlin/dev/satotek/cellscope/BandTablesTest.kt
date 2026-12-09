package dev.satotek.cellscope

import dev.satotek.cellscope.data.telephony.BandTables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Expected values come from the 3GPP formulas behind the tables:
 * LTE FDL = FDL_low + 0.1·(N - NOffs_DL) (TS 36.101 5.7.3),
 * NR FREF = 0.005·N / 3000 + 0.015·(N - 600000) / 24250.08 + 0.06·(N - 2016667) (TS 38.101 5.4.2.1),
 * UMTS FDL = 0.2·N + offset (TS 25.101 5.4.4).
 */
class BandTablesTest {

    private fun lte(earfcn: Int?) = BandTables.lte(earfcn)
    private fun nr(arfcn: Int?) = BandTables.nr(arfcn)
    private fun umts(uarfcn: Int?) = BandTables.wcdma(uarfcn)

    @Test fun lteRepresentativeBandsCarryDownlinkUplinkAndBand() {
        val b1 = lte(100)
        assertEquals(1, b1.band)
        assertEquals(2120.0, b1.dlMhz!!, 0.0)
        assertEquals(1930.0, b1.ulMhz!!, 0.0)

        val b3 = lte(1650)
        assertEquals(3, b3.band)
        assertEquals(1850.0, b3.dlMhz!!, 0.0)
        assertEquals(1755.0, b3.ulMhz!!, 0.0)

        val b8 = lte(3625)
        assertEquals(8, b8.band)
        assertEquals(942.5, b8.dlMhz!!, 0.0)
        assertEquals(897.5, b8.ulMhz!!, 0.0)

        val b18 = lte(5925)
        assertEquals(18, b18.band)
        assertEquals(867.5, b18.dlMhz!!, 0.0)
        assertEquals(822.5, b18.ulMhz!!, 0.0)

        val b28 = lte(9435)
        assertEquals(28, b28.band)
        assertEquals(780.5, b28.dlMhz!!, 0.0)
        assertEquals(725.5, b28.ulMhz!!, 0.0)
    }

    @Test fun lteTddBandsUseOneFrequencyForBothDirections() {
        val b41 = lte(40620)
        assertEquals(41, b41.band)
        assertEquals(2593.0, b41.dlMhz!!, 0.0)
        assertEquals(2593.0, b41.ulMhz!!, 0.0)

        val b42 = lte(42590)
        assertEquals(42, b42.band)
        assertEquals(3500.0, b42.dlMhz!!, 0.0)
        assertEquals(3500.0, b42.ulMhz!!, 0.0)
    }

    @Test fun lteSupplementalDownlinkBandsHaveNoUplink() {
        assertEquals(29, lte(9700).band)
        assertEquals(721.0, lte(9700).dlMhz!!, 0.0)
        assertNull(lte(9700).ulMhz)

        assertEquals(32, lte(10000).band)
        assertEquals(1460.0, lte(10000).dlMhz!!, 0.0)
        assertNull(lte(10000).ulMhz)
    }

    @Test fun lteBandEdgesAreInclusiveAndGapsAreNotAssigned() {
        val first = lte(0)
        assertEquals(1, first.band)
        assertEquals(2110.0, first.dlMhz!!, 0.0)
        assertEquals(1920.0, first.ulMhz!!, 0.0)

        val last = lte(599)
        assertEquals(1, last.band)
        assertEquals(2169.9, last.dlMhz!!, 0.0)
        assertEquals(1979.9, last.ulMhz!!, 0.0)

        // B11 ends at 4949 and B12 starts at 5010; nothing owns the EARFCNs between them.
        assertNull(lte(4950).band)
        assertNull(lte(5009).band)
        assertNull(lte(4950).dlMhz)
    }

    @Test fun lteRejectsMissingNegativeAndSentinelEarfcn() {
        assertNull(lte(null).band)
        assertNull(lte(null).dlMhz)
        assertNull(lte(-1).band)
        assertNull(lte(Int.MAX_VALUE).band)
    }

    @Test fun nrFr1RasterToBandAndCentreFrequency() {
        val n1 = nr(431000)
        assertEquals(1, n1.band)
        assertEquals(2155.0, n1.dlMhz!!, 0.0)
        assertNull(n1.ulMhz)

        val n3 = nr(368500)
        assertEquals(3, n3.band)
        assertEquals(1842.5, n3.dlMhz!!, 0.0)

        val n28 = nr(156100)
        assertEquals(28, n28.band)
        assertEquals(780.5, n28.dlMhz!!, 0.0)

        val n41 = nr(506000)
        assertEquals(41, n41.band)
        assertEquals(2530.0, n41.dlMhz!!, 0.0)

        val n79 = nr(700000)
        assertEquals(79, n79.band)
        assertEquals(4500.0, n79.dlMhz!!, 0.0)
    }

    @Test fun nrOverlapsPreferTheNarrowestBandThenTheBandNumber() {
        // n78 (620000..653333) sits inside n77 (620000..680000).
        assertEquals(78, nr(650000).band)
        assertEquals(listOf(78, 77), nr(650000).candidates)

        // n47 (790334..795000) is the narrow part of n46 (743334..795000).
        assertEquals(47, nr(792000).band)
        assertEquals(listOf(47, 46), nr(792000).candidates)

        // n50/n75/n92/n94 share the same raster, so the tie is broken by band number.
        assertEquals(50, nr(290000).band)
        assertEquals(listOf(50, 75, 92, 94), nr(290000).candidates)

        // Below n7/n38, n41 is one ARFCN narrower than n90 over the same raster.
        assertEquals(41, nr(506000).band)
        assertEquals(listOf(41, 90), nr(506000).candidates)
    }

    @Test fun nrFr2RasterToMmwaveBand() {
        val n260 = nr(2_250_000)
        assertEquals(260, n260.band)
        assertEquals(38250.1, n260.dlMhz!!, 0.0)

        // The first n257 ARFCN is also inside n258; n257 is the narrower match.
        val n257 = nr(2_054_166)
        assertEquals(257, n257.band)
        assertEquals(26500.0, n257.dlMhz!!, 0.0)
        assertEquals(listOf(257, 258), n257.candidates)
    }

    @Test fun nrBandEdgesAreInclusiveAndOutsideIsUnassigned() {
        val first = nr(422000)
        assertEquals(1, first.band)
        assertEquals(2110.0, first.dlMhz!!, 0.0)

        val last = nr(434000)
        assertEquals(1, last.band)
        assertEquals(2170.0, last.dlMhz!!, 0.0)

        // One ARFCN below n1 is still on the global raster but in no band.
        assertNull(nr(421999).band)
        assertTrue(nr(421999).candidates.isEmpty())
    }

    @Test fun nrArfcnToMhzUsesTheThreeRasterSegments() {
        assertEquals(2500.0, BandTables.nrArfcnToMhz(500000)!!, 1e-9)
        assertEquals(3000.0, BandTables.nrArfcnToMhz(600000)!!, 1e-9)
        // The 15 kHz segment ends just before 2016667 (FR2).
        assertEquals(24249.99, BandTables.nrArfcnToMhz(2_016_666)!!, 1e-9)
        assertEquals(24250.08, BandTables.nrArfcnToMhz(2_016_667)!!, 1e-9)
        assertEquals(99999.96, BandTables.nrArfcnToMhz(3_279_165)!!, 1e-9)
    }

    @Test fun nrArfcnToMhzRejectsMissingAndOutOfRasterValues() {
        assertNull(BandTables.nrArfcnToMhz(null))
        assertNull(BandTables.nrArfcnToMhz(-1))
        assertNull(BandTables.nrArfcnToMhz(Int.MAX_VALUE))
        assertNull(BandTables.nrArfcnToMhz(3_279_166))
    }

    @Test fun nrRangeLabelMatchesAndroidFrequencyRangeNames() {
        assertEquals("—", BandTables.nrRangeLabel(null))
        assertEquals("LOW (FR1)", BandTables.nrRangeLabel(700.0))
        assertEquals("MID (FR1)", BandTables.nrRangeLabel(2500.0))
        assertEquals("HIGH (FR1)", BandTables.nrRangeLabel(3500.0))
        assertEquals("MMWAVE (FR2)", BandTables.nrRangeLabel(28_000.0))
    }

    @Test fun umtsRepresentativeBandsCarryDownlinkUplinkAndBand() {
        val i = umts(10600)
        assertEquals(1, i.band)
        assertEquals(2120.0, i.dlMhz!!, 0.0)
        assertEquals(1930.0, i.ulMhz!!, 0.0)

        val ii = umts(9800)
        assertEquals(2, ii.band)
        assertEquals(1960.0, ii.dlMhz!!, 0.0)
        assertEquals(1880.0, ii.ulMhz!!, 0.0)

        val iii = umts(1300)
        assertEquals(3, iii.band)
        assertEquals(1835.0, iii.dlMhz!!, 0.0)
        assertEquals(1740.0, iii.ulMhz!!, 0.0)

        val viii = umts(3000)
        assertEquals(8, viii.band)
        assertEquals(940.0, viii.dlMhz!!, 0.0)
        assertEquals(895.0, viii.ulMhz!!, 0.0)
    }

    @Test fun umtsBandViWinsInsideBandV() {
        // 4400 falls in both band V (4357..4458) and band VI (4387..4413); the narrower band VI wins.
        val f = umts(4400)
        assertEquals(6, f.band)
        assertEquals(880.0, f.dlMhz!!, 0.0)
        assertEquals(835.0, f.ulMhz!!, 0.0)
    }

    @Test fun umtsBandEdgesAreInclusive() {
        val first = umts(4357)
        assertEquals(5, first.band)
        assertEquals(871.4, first.dlMhz!!, 0.0)
        assertEquals(826.4, first.ulMhz!!, 0.0)

        val last = umts(4458)
        assertEquals(5, last.band)
        assertEquals(891.6, last.dlMhz!!, 0.0)
        assertEquals(846.6, last.ulMhz!!, 0.0)
    }

    @Test fun umtsOutsideEveryTableStillReportsTheRawRasterFrequency() {
        val f = umts(100)
        assertNull(f.band)
        assertEquals(20.0, f.dlMhz!!, 0.0)
        assertNull(f.ulMhz)
        assertTrue(f.candidates.isEmpty())
    }

    @Test fun umtsRejectsMissingNegativeAndSentinelUarfcn() {
        assertNull(umts(null).band)
        assertNull(umts(null).dlMhz)
        assertNull(umts(-1).band)
        assertNull(umts(Int.MAX_VALUE).band)
    }
}
