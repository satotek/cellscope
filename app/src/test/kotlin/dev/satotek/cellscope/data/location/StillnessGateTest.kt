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
        assertFalse("nothing learned yet", gate.isNewCell(1))
        gate.onFix(fix(0.0), 0)
        gate.onServingCell(1)
        assertFalse(gate.isNewCell(1))
        assertTrue(gate.isNewCell(2))
        assertFalse(gate.isNewCell(null))

        gate.restart(10)
        assertFalse("a restart keeps the spot", gate.isNewCell(1))

        gate.onFix(fix(0.001), 20)
        gate.onServingCell(2)
        assertTrue("a new spot forgets the old cells", gate.isNewCell(1))
    }
}
