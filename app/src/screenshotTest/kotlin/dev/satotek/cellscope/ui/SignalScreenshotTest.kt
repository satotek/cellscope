package dev.satotek.cellscope.ui

import androidx.compose.runtime.Composable
import com.android.tools.screenshot.PreviewTest
import dev.satotek.cellscope.ui.signal.DEFAULT_STACKED_PANELS
import dev.satotek.cellscope.ui.signal.SignalScreen
import dev.satotek.cellscope.ui.signal.StackedCharts

@PreviewTest
@DarkLightTallPreviews
@Composable
fun SignalWithHistory() {
    ScreenshotFrame {
        SignalScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
            panels = DEFAULT_STACKED_PANELS,
        )
    }
}

@PreviewTest
@DarkLightTallPreviews
@Composable
fun SignalWithCursor() {
    ScreenshotFrame {
        SignalScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
            panels = DEFAULT_STACKED_PANELS,
            initialCursorT = ScreenshotFixtures.cursorTimestamp,
        )
    }
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun SignalStackedCharts() {
    val samples = PreviewData.history
    val selected = samples[180]
    val end = samples.last().t
    ScreenshotFrame {
        StackedCharts(
            samples = samples,
            events = PreviewData.historyWindow.events,
            selected = selected,
            range = (end - 5 * 60_000L)..end,
            minutes = 5,
            panels = DEFAULT_STACKED_PANELS,
            onPanelsChange = {},
            onMinutes = {},
            onSelect = {},
            onScrubbing = {},
            onStep = {},
            onClose = {},
            live = false,
            onGoLive = {},
        )
    }
}
