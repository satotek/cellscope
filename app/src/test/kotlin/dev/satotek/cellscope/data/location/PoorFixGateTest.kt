package dev.satotek.cellscope.data.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoorFixGateTest {
    private val window = POOR_FIX_WINDOW_MS
    private val every = POOR_FIX_PROBE_EVERY_MS
    private val probe = POOR_FIX_PROBE_MS

    private fun gate() = PoorFixGate().apply { reset(0) }

    @Test
    fun onlyVagueFixesForAWindowDropToLowPower() {
        val gate = gate()
        gate.onFix(100f, window / 2)
        assertFalse(gate.update(window - 1))
        assertTrue(gate.update(window))
        assertTrue(gate.lowPower)
    }

    @Test
    fun aUsableFixRestartsTheWindow() {
        val gate = gate()
        gate.onFix(30f, window / 2)
        gate.update(window)
        assertFalse(gate.lowPower)
        gate.update(window / 2 + window)
        assertTrue(gate.lowPower)
    }

    @Test
    fun lowPowerProbesAndStaysUpWhenTheProbeFindsAFix() {
        val gate = gate()
        gate.update(window)
        assertTrue(gate.update(window + every))
        assertFalse("probe", gate.lowPower)
        gate.onFix(10f, window + every + 5_000)
        gate.update(window + every + probe)
        assertFalse("a usable fix ends low power", gate.lowPower)
        gate.update(window + every + 5_000 + window)
        assertTrue("and a normal window applies again", gate.lowPower)
    }

    @Test
    fun aFailedProbeFallsBackAfterTheProbeOnly() {
        val gate = gate()
        gate.update(window)
        gate.update(window + every)
        gate.onFix(100f, window + every + 5_000)
        gate.update(window + every + probe - 1)
        assertFalse(gate.lowPower)
        gate.update(window + every + probe)
        assertTrue(gate.lowPower)
    }

    @Test
    fun aGoodFixWhileInLowPowerDoesNotEndIt() {
        val gate = gate()
        gate.update(window)
        gate.onFix(15f, window + 10_000)
        gate.update(window + 20_000)
        assertTrue("Wi-Fi fixes can look accurate under a roof", gate.lowPower)
    }

    @Test
    fun aLateBatchedFixFromBeforeTheSwitchUndoesIt() {
        val gate = gate()
        gate.update(window)
        gate.onFix(10f, window - 20_000)
        assertFalse(gate.lowPower)
        gate.update(window + 1_000)
        assertFalse("its own window counts from the fix", gate.lowPower)
    }
}
