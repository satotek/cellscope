package dev.satotek.cellscope.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import dev.satotek.cellscope.ui.cells.CellSheetContent
import dev.satotek.cellscope.ui.cells.CellsScreen

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun CellsServingSecondaryNeighbours() {
    ScreenshotFrame {
        CellsScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
        )
    }
}

@PreviewTest
@Preview(
    name = "narrow_fontScale_1_5",
    widthDp = 320,
    heightDp = 915,
    fontScale = 1.5f,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Composable
fun CellsNarrowLargeFont() {
    ScreenshotFrame {
        CellsScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
        )
    }
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun CellSheetServing() {
    val serving = PreviewData.cells.first()
    ScreenshotFrame {
        Box(Modifier.padding(top = 16.dp)) {
            CellSheetContent(
                key = "${serving.bandLabel}/${serving.pci}",
                rat = serving.rat,
                cell = serving,
                history = PreviewData.historyWindow,
                visit = ScreenshotFixtures.servingVisitedCell,
                site = ScreenshotFixtures.servingSiteSummary,
                onShowSite = {},
            )
        }
    }
}
