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

/** Cards reordered so the compass sits under the reading, and the ticker hidden. */
@PreviewTest
@DarkLightPhonePreviews
@Composable
fun OverviewCustomLayoutWithCompass() {
    val layout = dev.satotek.cellscope.ui.overview.HomeLayout.parse("serving,site,-ticker,network,ca,neighbours,sims")
    val site = dev.satotek.cellscope.data.visits.SiteSummary(
        key = "440-51:LTE:123456",
        plmn = "440-51",
        rat = "LTE",
        siteId = 123456,
        label = "eNB 123456",
        bands = listOf("B3"),
        pcis = listOf(179),
        cellIds = listOf(123456789L),
        simLabels = setOf("povo"),
        bestRsrp = -80,
        firstSeen = 0L,
        lastSeen = 0L,
        site = null,
        estimate = dev.satotek.cellscope.data.visits.SiteLocationEstimate(
            lat = 35.6830,
            lon = 139.7700,
            confidenceRadiusM = 120.0,
            method = dev.satotek.cellscope.data.visits.EstimationMethod.TA_MULTILATERATION,
            observationCount = 40,
            taSampleCount = 12,
        ),
    )
    ScreenshotFrame {
        OverviewScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
            nowMillis = ScreenshotFixtures.nowMillis,
            layout = layout,
            site = site,
            here = 35.6812 to 139.7671,
        )
    }
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun OverviewEditing() {
    ScreenshotFrame {
        OverviewScreen(
            s = PreviewData.snapshot,
            history = PreviewData.historyWindow,
            nowMillis = ScreenshotFixtures.nowMillis,
            editing = true,
        )
    }
}

@PreviewTest
@DarkLightTallPreviews
@Composable
fun OverviewDualSim() {
    ScreenshotFrame {
        OverviewScreen(
            s = ScreenshotFixtures.dualSimSnapshot,
            history = PreviewData.historyWindow,
            nowMillis = ScreenshotFixtures.nowMillis,
        )
    }
}
