package dev.satotek.cellscope.ui.overview

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCardOptionsTest {

    @Test
    fun `empty setting shows everything`() {
        assertEquals(HomeCardOptions.DEFAULT, HomeCardOptions.parse(""))
    }

    @Test
    fun `options survive a round trip`() {
        val o = HomeCardOptions(
            servingTiles = setOf(ServingTile.RSRQ, ServingTile.CQI),
            servingTrend = false,
            servingIdentity = true,
            networkChips = emptySet(),
            neighbourCount = 5,
        )
        assertEquals(o, HomeCardOptions.parse(o.format()))
    }

    @Test
    fun `unknown ids and keys are skipped and missing keys keep defaults`() {
        val o = HomeCardOptions.parse("serving.tiles=rsrq,bogus;future.key=1;neighbours.count=99")
        assertEquals(setOf(ServingTile.RSRQ), o.servingTiles)
        assertEquals(HomeCardOptions.NEIGHBOUR_COUNTS.last, o.neighbourCount)
        assertEquals(HomeCardOptions.DEFAULT.networkChips, o.networkChips)
        assertEquals(true, o.servingTrend)
    }
}
