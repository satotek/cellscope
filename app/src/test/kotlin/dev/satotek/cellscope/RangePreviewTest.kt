package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.RangePreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RangePreviewTest {
    private fun s(t: Long, pci: Int, rsrp: Int?) = SignalSample(t, Rat.LTE, "B3", pci, rsrp, -10, 10)

    @Test
    fun bucketsAverageRsrpAndLeaveGapsEmpty() {
        val p = RangePreview.of(
            fromT = 0,
            toT = 4_000,
            samples = listOf(s(0, 1, -80), s(500, 1, -90), s(3_500, 1, -100)),
            buckets = 4,
        )
        assertEquals(3, p.sampleCount)
        assertEquals(-85f, p.rsrp[0])
        assertNull(p.rsrp[1])
        assertNull(p.rsrp[2])
        assertEquals(-100f, p.rsrp[3])
    }

    @Test
    fun cellChangesArePlacedAsFractionsOfTheRange() {
        val p = RangePreview.of(
            fromT = 0,
            toT = 10_000,
            samples = listOf(s(0, 1, -80), s(2_500, 2, -85), s(5_000, 2, -85), s(7_500, 3, -90)),
        )
        assertEquals(2, p.cellChanges)
        assertEquals(listOf(0.25f, 0.75f), p.changeAt)
    }

    @Test
    fun sampleAtTheEndLandsInTheLastBucket() {
        val p = RangePreview.of(fromT = 0, toT = 1_000, samples = listOf(s(1_000, 1, -95)), buckets = 10)
        assertEquals(-95f, p.rsrp[9])
    }
}
