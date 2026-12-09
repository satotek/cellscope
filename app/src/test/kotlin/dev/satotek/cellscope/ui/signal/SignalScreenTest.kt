package dev.satotek.cellscope.ui.signal

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.PreviewData
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * The Signal tab's cursor is the tab's main reading gesture: tap places it, the bar steps it one
 * recorded sample at a time, and a long-press drag scrubs without moving the window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w411dp-h891dp")
class SignalScreenTest {

    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun setSignalScreen() {
        compose.setContent {
            CellScopeTheme {
                SignalScreen(PreviewData.snapshot, PreviewData.historyWindow)
            }
        }
        compose.waitForIdle()
    }

    private fun rsrpChart() = compose.onNodeWithContentDescription(text(R.string.signal_chart_description, "RSRP"))

    @Test
    fun tappingChartPlacesCursorAtTappedSample() {
        setSignalScreen()

        rsrpChart().performTouchInput { click(Offset(2f, center.y)) }
        compose.waitForIdle()

        // The left edge is the oldest sample in the 5 min window: B3 / PCI 179, RSRP -90.
        compose.onNodeWithContentDescription(text(R.string.signal_clear_cursor)).assertExists()
        compose.onNodeWithText(text(R.string.signal_details)).assertExists()
        compose.onNodeWithText("-90").assertExists()
    }

    @Test
    fun repeatedStepsKeepMovingTheCursor() {
        setSignalScreen()

        rsrpChart().performTouchInput { click(Offset(2f, center.y)) }
        compose.waitForIdle()
        val oldest = cursorTime()
        repeat(3) {
            compose.onNodeWithContentDescription(text(R.string.signal_next_sample)).performClick()
            compose.waitForIdle()
        }
        assertEquals(3_000L, secondsBetween(oldest, cursorTime()))
    }

    @Test
    fun stepButtonsMoveOneSampleAndClearHidesCursor() {
        setSignalScreen()

        // Start at the oldest sample so "next" has somewhere to go.
        rsrpChart().performTouchInput { click(Offset(2f, center.y)) }
        compose.waitForIdle()
        val oldest = cursorTime()
        compose.onNodeWithContentDescription(text(R.string.signal_next_sample)).performClick()
        compose.waitForIdle()
        assertEquals(1_000L, secondsBetween(oldest, cursorTime()))

        compose.onNodeWithContentDescription(text(R.string.signal_clear_cursor)).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.signal_clear_cursor)).assertDoesNotExist()

        // A fresh cursor in the middle of the window, then step backwards.
        rsrpChart().performTouchInput { click(center) }
        compose.waitForIdle()
        val middle = cursorTime()
        compose.onNodeWithContentDescription(text(R.string.signal_previous_sample)).performClick()
        compose.waitForIdle()
        assertEquals(1_000L, secondsBetween(cursorTime(), middle))

        compose.onNodeWithContentDescription(text(R.string.signal_clear_cursor)).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.signal_clear_cursor)).assertDoesNotExist()
        // Back to the right (newest) edge of the live window.
        compose.onNodeWithText("-84").assertExists()
    }

    @Test
    fun longPressDragScrubsWithoutPanningTheWindow() {
        setSignalScreen()
        val chart = rsrpChart()
        val node = chart.fetchSemanticsNode()
        val start = Offset(node.size.width * 0.25f, node.size.height / 2f)
        val end = Offset(node.size.width * 0.75f, node.size.height / 2f)

        chart.performTouchInput { longClick(start) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.signal_clear_cursor)).assertExists()
        val viewingPrefix = text(R.string.signal_viewing, "", "").substringBefore("–")
        val before = viewingText(viewingPrefix)
        val cursorBefore = cursorTime()

        chart.performTouchInput {
            down(start)
            // Longer than the long-press timeout, so the gesture turns into a scrub.
            advanceEventTime(1_000)
            moveTo(end)
            advanceEventTime(16)
            up()
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription(text(R.string.signal_clear_cursor)).assertExists()
        assertNotEquals("scrubbing should move the cursor time", cursorBefore, cursorTime())
        assertEquals("scrubbing must not pan the window", before, viewingText(viewingPrefix))
    }

    private fun secondsBetween(a: String, b: String): Long =
        Duration.between(LocalTime.parse(a, TIME_FORMAT), LocalTime.parse(b, TIME_FORMAT)).toMillis()

    private fun viewingText(prefix: String): String =
        compose.onNode(hasText(prefix, substring = true))
            .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }

    private fun cursorTime(): String {
        val eventTime = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(PreviewData.historyWindow.events.first().t))
        val times = compose.onAllNodes(
            SemanticsMatcher("has an HH:mm:ss text") { node ->
                node.config.getOrNull(SemanticsProperties.Text)
                    ?.any { TIME.matches(it.text) } == true
            },
        ).fetchSemanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()
        }.filter { TIME.matches(it) }
        return times.first { it != eventTime }
    }

    private companion object {
        val TIME = Regex("""\d{2}:\d{2}:\d{2}""")
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
