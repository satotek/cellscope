package dev.satotek.cellscope.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.ui.more.MoreScreen
import dev.satotek.cellscope.ui.more.OssLibrary
import dev.satotek.cellscope.ui.more.OssLicense
import dev.satotek.cellscope.ui.more.OssPane
import dev.satotek.cellscope.ui.settings.MeasureSectionContent
import dev.satotek.cellscope.ui.settings.SettingsHub

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun MoreHomeList() {
    ScreenshotFrame {
        MoreScreen(
            state = PreviewData.snapshot,
            privApp = PrivAppInstaller.State.ACTIVE,
            previewHistory = PreviewData.historyWindow,
        )
    }
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun SettingsMeasurement() {
    ScreenshotFrame {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            item {
                MeasureSectionContent(
                    intervalMs = 1_000L,
                    pingEnabled = true,
                    host = "1.1.1.1",
                    speedServer = "",
                )
            }
        }
    }
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun SettingsHubList() {
    ScreenshotFrame { SettingsHub { _, _ -> } }
}

// A fixed list rather than the generated one, so a dependency bump does not churn the reference.
private val previewLibraries = listOf(
    OssLibrary("org.maplibre.gl:android-sdk", "MapLibre Android", "13.7.1", "MapLibre", null, listOf(OssLicense("BSD-2-Clause", "BSD 2-Clause License", null))),
    OssLibrary("com.materialkolor:material-color-utilities", "MaterialKolor", "6.0.0", "Jordon de Hoog", null, listOf(OssLicense("MIT", "MIT License", null), OssLicense("Apache-2.0", "Apache License 2.0", null))),
    OssLibrary("com.squareup.okhttp3:okhttp", "okhttp", "5.5.0", "Square, Inc.", null, listOf(OssLicense("Apache-2.0", "Apache License 2.0", null))),
    OssLibrary("org.publicsuffix:list", "Public Suffix List", null, "Mozilla Foundation", null, listOf(OssLicense("MPL-2.0", "Mozilla Public License 2.0", null))),
)

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun OssNotices() {
    ScreenshotFrame { OssPane(previewLibraries) }
}
