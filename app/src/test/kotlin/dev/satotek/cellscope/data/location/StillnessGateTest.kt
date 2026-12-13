package dev.satotek.cellscope.data.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillnessGateTest {
    private val window = STILL_WINDOW_MS

    // 0.0001° of latitude is about 11 m.
    private fun fix(dLat: Double, accuracyM: Float = 5f) = LocationReading(35.0 + dLat to 139.0, accuracyM)

    @Test
    fun driftInsideTheRadiusStillCountsAsStill() {
        val gate = StillnessGate()
        gate.clear(0)
        gate.onFix(fix(0.0), 0)
        gate.onFix(fix(0.0002), window / 2)
        assertFalse(gate.isStill(window - 1))
        assertTrue(gate.isStill(window))
    }

    @Test
    fun movementRestartsTheWindow() {
        val gate = StillnessGate()
        gate.clear(0)
        gate.onFix(fix(0.0), 0)
        gate.onFix(fix(0.001), window - 1)
        assertFalse(gate.isStill(window))
    }

    @Test
    fun aPoorFixHasToMoveBeyondItsOwnError() {
        val gate = StillnessGate()
        gate.clear(0)
        gate.onFix(fix(0.0), 0)
        gate.onFix(fix(0.0005, accuracyM = 80f), 10)
        assertTrue("55 m inside an 80 m error is not movement", gate.isStill(window))
    }

    @Test
    fun noFixAtAllCountsAsStill() {
        val gate = StillnessGate()
        gate.clear(1_000)
        assertTrue(gate.isStill(1_000 + window))
    }

    @Test
    fun cellsAreLearnedPerSpot() {
        val gate = StillnessGate()
        gate.clear(0)
        assertFalse("nothing learned yet", gate.isNewCell(mapOf(1 to 1L)))
        gate.onFix(fix(0.0), 0)
        gate.onServingCells(mapOf(1 to 1L))
        assertFalse(gate.isNewCell(mapOf(1 to 1L)))
        assertTrue(gate.isNewCell(mapOf(1 to 2L)))
        assertFalse(gate.isNewCell(mapOf(1 to null)))

        gate.restart(10)
        assertFalse("a restart keeps the spot", gate.isNewCell(mapOf(1 to 1L)))

        gate.onFix(fix(0.001), 20)
        gate.onServingCells(mapOf(1 to 2L))
        assertTrue("a new spot forgets the old cells", gate.isNewCell(mapOf(1 to 1L)))
    }

    @Test
    fun theOtherSimNoticesALeaveWhenTheShownOneIsOutOfService() {
        val gate = StillnessGate()
        gate.clear(0)
        gate.onFix(fix(0.0), 0)
        // The shown SIM (1) has no service; the other (5) is camped at home.
        gate.onServingCells(mapOf(1 to null, 5 to 100L))
        assertFalse(gate.isNewCell(mapOf(1 to null, 5 to 100L)))
        assertTrue(gate.isNewCell(mapOf(1 to null, 5 to 101L)))
        assertFalse("the shown SIM coming into service is not a move", gate.isNewCell(mapOf(1 to 7L, 5 to 100L)))
    }
}
