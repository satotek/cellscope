package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.replay.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HexBinsTest {
    private fun p(t: Long, lat: Double, lon: Double, rsrp: Int?, band: String? = "B3") = TrackPoint(t, lat, lon, rsrp, band = band)

    @Test
    fun `points a few metres apart share a cell and average`() {
        val bins = HexBins.bin(listOf(p(1, 35.0, 139.0, -90), p(2, 35.00001, 139.00001, -100)), sizeM = 100.0)
        assertEquals(1, bins.size)
        assertEquals(2, bins.single().count)
        assertEquals(-95, bins.single().summary.rsrp)
        assertEquals(2L, bins.single().summary.t)
    }

    @Test
    fun `points a kilometre apart fall in different cells`() {
        val bins = HexBins.bin(listOf(p(1, 35.0, 139.0, -90), p(2, 35.01, 139.0, -90)), sizeM = 100.0)
        assertEquals(2, bins.size)
    }

    @Test
    fun `every point lands in the cell whose centre is nearest`() {
        // Axial rounding through cube coordinates: a point near a corner must not snap to a far cell.
        val s = 10.0
        for (x in -40..40 step 3) {
            for (y in -40..40 step 3) {
                val (q, r) = HexBins.axial(x.toDouble(), y.toDouble(), s)
                val cx = s * (Math.sqrt(3.0) * q + Math.sqrt(3.0) / 2 * r)
                val cy = s * 1.5 * r
                assertTrue("($x,$y) -> ($q,$r)", Math.hypot(x - cx, y - cy) <= s + 1e-9)
            }
        }
    }

    @Test
    fun `band is the majority and missing readings are skipped`() {
        val sum = HexBins.summarise(listOf(p(1, 0.0, 0.0, null, "n77"), p(2, 0.0, 0.0, -100, "B3"), p(3, 0.0, 0.0, -110, "B3")))
        assertEquals("B3", sum.band)
        assertEquals(-105, sum.rsrp)
    }

    @Test
    fun `opacity rises with the sample count and stays in range`() {
        assertTrue(HexBins.opacity(1, 1000) < HexBins.opacity(100, 1000))
        assertEquals(0.75f, HexBins.opacity(1000, 1000), 1e-4f)
        assertEquals(0.3f, HexBins.opacity(1, 1000), 1e-4f)
    }

    @Test
    fun `auto size grows with the track`() {
        val walk = listOf(p(1, 35.0, 139.0, -90), p(2, 35.005, 139.0, -90))
        val drive = listOf(p(1, 35.0, 139.0, -90), p(2, 35.5, 139.0, -90))
        assertTrue(HexBins.autoSize(walk) < HexBins.autoSize(drive))
    }
}
