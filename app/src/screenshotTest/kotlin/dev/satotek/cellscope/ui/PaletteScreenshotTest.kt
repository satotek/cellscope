package dev.satotek.cellscope.ui

import androidx.compose.runtime.Composable
import com.android.tools.screenshot.PreviewTest
import dev.satotek.cellscope.ui.overview.OverviewScreen
import dev.satotek.cellscope.ui.theme.AccentPresets
import dev.satotek.cellscope.ui.theme.PastelPresets

// Home under the accents whose recipe differs from the wallpaper's: graphite's neutral scheme and
// the pastels, which repaint the ground in both themes (soft in light, deep and tinted in dark).

@Composable
private fun HomeIn(seed: Int) = ScreenshotFrame(seed) {
    OverviewScreen(s = ScreenshotFixtures.dualSimSnapshot, history = PreviewData.historyWindow, nowMillis = ScreenshotFixtures.nowMillis)
}

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun PaletteGraphite() = HomeIn(AccentPresets.last().seed)

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun PaletteLavender() = HomeIn(PastelPresets[0].seed)

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun PaletteSakura() = HomeIn(PastelPresets[1].seed)

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun PaletteAqua() = HomeIn(PastelPresets[2].seed)

@PreviewTest
@DarkLightPhonePreviews
@Composable
fun PalettePeriwinkle() = HomeIn(PastelPresets[3].seed)
