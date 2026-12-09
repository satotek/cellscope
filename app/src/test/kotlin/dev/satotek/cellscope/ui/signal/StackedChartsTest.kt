package dev.satotek.cellscope.ui.signal

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import dev.satotek.cellscope.ui.PreviewData
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The full-screen stack's chips are the only way to choose which metrics share the cursor. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w411dp-h891dp")
class StackedChartsTest {

    @get:Rule val compose = createComposeRule()

    private fun setStacked(panels: List<String>, onChange: (List<String>) -> Unit) {
        val samples = PreviewData.history
        compose.setContent {
            CellScopeTheme {
                StackedCharts(
                    samples = samples,
                    events = PreviewData.historyWindow.events,
                    selected = samples.last(),
                    range = samples.first().t..samples.last().t,
                    minutes = 5,
                    panels = panels,
                    onPanelsChange = onChange,
                    onMinutes = {},
                    onSelect = {},
                    onScrubbing = {},
                    onStep = null,
                    onClose = {},
                    live = null,
                    onGoLive = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun chip(label: String) = compose.onNode(hasText(label) and isSelectable())

    @Test
    fun addingAndRemovingPanelsReportsTheNewList() {
        val changes = mutableListOf<List<String>>()
        setStacked(listOf("RSRP", "SINR")) { changes += it }

        chip("RTT").performClick()
        compose.waitForIdle()
        assertEquals(listOf("RSRP", "SINR", "RTT"), changes.last())

        // The caller owns the list, so the next removal is computed from the unchanged input:
        // RSRP appears both as a chip and as a panel heading, and only the chip is selectable.
        chip("RSRP").performClick()
        compose.waitForIdle()
        assertEquals(listOf("SINR"), changes.last())
    }

    @Test
    fun lastPanelCannotBeRemoved() {
        var changeCount = 0
        setStacked(listOf("RSRP")) { changeCount++ }

        chip("RSRP").performClick()
        compose.waitForIdle()

        assertEquals(0, changeCount)
        chip("RSRP").assertExists()
    }
}
