package dev.satotek.cellscope.data.stats

import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import org.junit.Assert.assertEquals
import org.junit.Test

class PingPongRunsTest {
    private fun cell(band: String, pci: Int) = SignalSample(0L, Rat.LTE, band, pci, -95, -10, 5)
    private val a = cell("B3", 324)
    private val b = cell("B21", 352)
    private val c = cell("B19", 25)

    private fun change(t: Long, from: SignalSample, to: SignalSample) = CellEvent(t, from, to)

    @Test
    fun flipsBetweenTwoCellsFoldIntoOneRun() {
        val newestFirst = listOf(change(5, a, b), change(4, b, a), change(3, a, b), change(2, b, a))
        val runs = pingPongRuns(newestFirst)
        assertEquals(1, runs.size)
        assertEquals(4, runs.single().count)
        assertEquals(5L, runs.single().latest.t)
        assertEquals(2L, runs.single().since)
    }

    @Test
    fun aThirdCellStartsANewRun() {
        val newestFirst = listOf(change(5, b, c), change(4, a, b), change(3, b, a))
        assertEquals(listOf(1, 2), pingPongRuns(newestFirst).map { it.count })
    }

    @Test
    fun repeatingTheSameDirectionIsNotAPingPong() {
        val newestFirst = listOf(change(5, a, b), change(4, a, b))
        assertEquals(listOf(1, 1), pingPongRuns(newestFirst).map { it.count })
    }
}
