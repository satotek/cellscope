package dev.satotek.cellscope.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import dev.satotek.cellscope.ui.overview.OverviewScreen

@PreviewTest
@DarkLightTallPreviews
@Composable
fun OverviewNormalNsaCa() {
    ScreenshotFrame {
        OverviewScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
            nowMillis = ScreenshotFixtures.nowMillis,
        )
    }
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun OverviewOutOfService() {
    ScreenshotFrame {
        OverviewScreen(
            s = ScreenshotFixtures.outOfServiceSnapshot,
            history = ScreenshotFixtures.emptyHistory,
            nowMillis = ScreenshotFixtures.nowMillis,
        )
    }
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun OverviewNoDataYet() {
    ScreenshotFrame {
        OverviewScreen(
            s = ScreenshotFixtures.noDataSnapshot,
            history = ScreenshotFixtures.emptyHistory,
            nowMillis = ScreenshotFixtures.nowMillis,
        )
    }
}

@PreviewTest
@Preview(
    name = "fontScale_1_5",
    widthDp = 412,
    heightDp = 1240,
    fontScale = 1.5f,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Composable
fun OverviewNormalLargeFont() {
    ScreenshotFrame {
        OverviewScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
            nowMillis = ScreenshotFixtures.nowMillis,
        )
    }
}

@PreviewTest
@Preview(
    name = "narrow_320dp",
    widthDp = 320,
    heightDp = 1240,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Composable
fun OverviewNormalNarrow() {
    ScreenshotFrame {
        OverviewScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
            nowMillis = ScreenshotFixtures.nowMillis,
        )
    }
}
