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
import dev.satotek.cellscope.ui.settings.MeasureSectionContent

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
                    gnbBits = 24,
                )
            }
        }
    }
}
