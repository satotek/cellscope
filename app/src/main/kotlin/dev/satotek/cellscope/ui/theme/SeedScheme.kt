package dev.satotek.cellscope.ui.theme

import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeTonalSpot
import dev.satotek.cellscope.R

/**
 * Accents offered besides the wallpaper. Their hues sit between the fixed semantic colours
 * (green NR / good, blue LTE, amber WCDMA / fair, orange GSM, red poor), so a tab indicator or a
 * switch in the accent is never mistaken for a reading.
 */
val AccentPresets: List<Accent> = listOf(
    Accent(0xFF14A6A6.toInt(), R.string.accent_teal),
    Accent(0xFF5B6CFF.toInt(), R.string.accent_indigo),
    Accent(0xFF8E5BFF.toInt(), R.string.accent_violet),
    Accent(0xFFC2448F.toInt(), R.string.accent_magenta),
)

/** A seed colour and the name a screen reader gives it. */
data class Accent(val seed: Int, @StringRes val name: Int)

/**
 * The scheme Android would derive if [seed] were the wallpaper's colour: the same tonal-spot
 * recipe in HCT that `dynamicColorScheme` uses, so a picked accent looks native next to the system
 * rather than like a hand-tuned palette. Android exposes no API that takes a colour, hence the port.
 */
fun seedColorScheme(seed: Int, dark: Boolean): ColorScheme {
    val scheme = SchemeTonalSpot(Hct.fromInt(seed), dark, 0.0)
    val c = MaterialDynamicColors()
    fun DynamicColor.color() = Color(getArgb(scheme))
    // copy() rather than the factory's positional list: every role is named, so none can land in another's slot.
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.primary.color(),
        onPrimary = c.onPrimary.color(),
        primaryContainer = c.primaryContainer.color(),
        onPrimaryContainer = c.onPrimaryContainer.color(),
        inversePrimary = c.inversePrimary.color(),
        secondary = c.secondary.color(),
        onSecondary = c.onSecondary.color(),
        secondaryContainer = c.secondaryContainer.color(),
        onSecondaryContainer = c.onSecondaryContainer.color(),
        tertiary = c.tertiary.color(),
        onTertiary = c.onTertiary.color(),
        tertiaryContainer = c.tertiaryContainer.color(),
        onTertiaryContainer = c.onTertiaryContainer.color(),
        background = c.background.color(),
        onBackground = c.onBackground.color(),
        surface = c.surface.color(),
        onSurface = c.onSurface.color(),
        surfaceVariant = c.surfaceVariant.color(),
        onSurfaceVariant = c.onSurfaceVariant.color(),
        surfaceTint = c.surfaceTint.color(),
        inverseSurface = c.inverseSurface.color(),
        inverseOnSurface = c.inverseOnSurface.color(),
        error = c.error.color(),
        onError = c.onError.color(),
        errorContainer = c.errorContainer.color(),
        onErrorContainer = c.onErrorContainer.color(),
        outline = c.outline.color(),
        outlineVariant = c.outlineVariant.color(),
        scrim = c.scrim.color(),
        surfaceBright = c.surfaceBright.color(),
        surfaceContainer = c.surfaceContainer.color(),
        surfaceContainerHigh = c.surfaceContainerHigh.color(),
        surfaceContainerHighest = c.surfaceContainerHighest.color(),
        surfaceContainerLow = c.surfaceContainerLow.color(),
        surfaceContainerLowest = c.surfaceContainerLowest.color(),
        surfaceDim = c.surfaceDim.color(),
    )
}
