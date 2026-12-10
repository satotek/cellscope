package dev.satotek.cellscope.ui.theme

import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeTonalSpot
import dev.satotek.cellscope.R

/**
 * Accents offered besides the wallpaper. Their hues sit between the fixed semantic colours
 * (green NR / good, blue LTE, amber WCDMA / fair, orange GSM, red poor), so a tab indicator or a
 * switch in the accent is never mistaken for a reading. Graphite has almost no hue at all, which
 * leaves the readings as the only colour on screen.
 */
val AccentPresets: List<Accent> = listOf(
    Accent(0xFF14A6A6.toInt(), R.string.accent_teal),
    Accent(0xFF5B6CFF.toInt(), R.string.accent_indigo),
    Accent(0xFF8E5BFF.toInt(), R.string.accent_violet),
    Accent(0xFFC2448F.toInt(), R.string.accent_magenta),
    Accent(0xFF5F6B7A.toInt(), R.string.accent_graphite, AccentStyle.NEUTRAL),
)

/**
 * Soft accents whose light theme tints the ground and cards as well, for a pastel look. Picked
 * from the same gaps between the semantic hues as [AccentPresets]; their seeds differ from those,
 * so the one stored integer still says which recipe to use.
 */
val PastelPresets: List<Accent> = listOf(
    Accent(0xFF9C8CE0.toInt(), R.string.accent_lavender, AccentStyle.PASTEL),
    Accent(0xFFE58FB4.toInt(), R.string.accent_sakura, AccentStyle.PASTEL),
    Accent(0xFF6CC3C9.toInt(), R.string.accent_aqua, AccentStyle.PASTEL),
    Accent(0xFF8E9CE8.toInt(), R.string.accent_periwinkle, AccentStyle.PASTEL),
)

/** How a seed becomes a scheme. */
enum class AccentStyle { TONAL, NEUTRAL, PASTEL }

/** A seed colour, the name a screen reader gives it, and its recipe. */
data class Accent(val seed: Int, @StringRes val name: Int, val style: AccentStyle = AccentStyle.TONAL)

/** Whether [seed] is a pastel, whose dark theme brings its own tinted ground instead of black. */
fun isPastel(seed: Int): Boolean = styleOf(seed) == AccentStyle.PASTEL

private fun styleOf(seed: Int): AccentStyle = (AccentPresets + PastelPresets).firstOrNull { it.seed == seed }?.style ?: AccentStyle.TONAL

/**
 * The scheme Android would derive if [seed] were the wallpaper's colour: the same tonal-spot
 * recipe in HCT that `dynamicColorScheme` uses, so a picked accent looks native next to the system
 * rather than like a hand-tuned palette. Android exposes no API that takes a colour, hence the port.
 * Neutral presets use the neutral recipe, and pastel ones repaint the light theme's ground (below).
 */
fun seedColorScheme(seed: Int, dark: Boolean): ColorScheme {
    val style = styleOf(seed)
    val hct = Hct.fromInt(seed)
    val scheme = if (style == AccentStyle.NEUTRAL) SchemeNeutral(hct, dark, 0.0) else SchemeTonalSpot(hct, dark, 0.0)
    val base = schemeOf(scheme, dark)
    return when {
        style != AccentStyle.PASTEL -> base
        dark -> pastelDark(base, hct.hue)
        else -> pastel(base, hct.hue)
    }
}

/**
 * The pastel's dark side: a deep ground in the seed's hue (plum for sakura, indigo for lavender)
 * rather than near-black grey, with light pastel accents on top. Tones follow the standard dark
 * recipe, so text keeps its contrast; only the hue and chroma of the quiet areas change.
 */
private fun pastelDark(base: ColorScheme, hue: Double): ColorScheme {
    fun tone(chroma: Double, tone: Double, shift: Double = 0.0) = Color(Hct.from((hue + shift + 360.0) % 360.0, chroma * PASTEL_CHROMA, tone).toInt())
    return base.copy(
        background = tone(16.0, 8.0),
        surface = tone(16.0, 8.0),
        surfaceDim = tone(16.0, 6.0),
        surfaceBright = tone(18.0, 24.0),
        surfaceContainerLowest = tone(14.0, 5.0),
        surfaceContainerLow = tone(18.0, 11.0),
        surfaceContainer = tone(20.0, 14.0),
        surfaceContainerHigh = tone(22.0, 18.0),
        surfaceContainerHighest = tone(24.0, 22.0),
        surfaceVariant = tone(24.0, 24.0),
        onSurface = tone(8.0, 92.0),
        onSurfaceVariant = tone(16.0, 80.0),
        outline = tone(18.0, 60.0),
        outlineVariant = tone(20.0, 30.0),
        primary = tone(52.0, 84.0),
        onPrimary = tone(40.0, 20.0),
        primaryContainer = tone(40.0, 30.0),
        onPrimaryContainer = tone(30.0, 92.0),
        secondary = tone(40.0, 84.0, shift = 25.0),
        secondaryContainer = tone(30.0, 28.0, shift = 25.0),
        onSecondaryContainer = tone(24.0, 92.0, shift = 25.0),
        tertiary = tone(44.0, 84.0, shift = 60.0),
        tertiaryContainer = tone(32.0, 28.0, shift = 60.0),
        onTertiaryContainer = tone(24.0, 92.0, shift = 60.0),
    )
}

/**
 * Tints the ground and containers with the seed's hue at very high tone, where tonal spot keeps
 * them almost grey. Primary and the text roles are left alone, so contrast stays where the
 * standard recipe put it; only the large, quiet areas take on the colour.
 */
private fun pastel(base: ColorScheme, hue: Double): ColorScheme {
    // Scaled down from the nominal chromas: cyan and pink read far louder than violet at the same
    // chroma, and the softest of them should still look like a tint, not a colour block.
    fun tone(chroma: Double, tone: Double, shift: Double = 0.0) = Color(Hct.from((hue + shift + 360.0) % 360.0, chroma * PASTEL_CHROMA, tone).toInt())
    return base.copy(
        background = tone(10.0, 98.0),
        surface = tone(10.0, 98.0),
        surfaceBright = tone(10.0, 98.0),
        surfaceContainerLowest = tone(4.0, 100.0),
        surfaceContainerLow = tone(12.0, 96.0),
        surfaceContainer = tone(16.0, 94.0),
        surfaceContainerHigh = tone(18.0, 92.0),
        surfaceContainerHighest = tone(20.0, 90.0),
        surfaceDim = tone(16.0, 87.0),
        surfaceVariant = tone(20.0, 90.0),
        primaryContainer = tone(40.0, 88.0),
        secondaryContainer = tone(30.0, 90.0, shift = 25.0),
        tertiaryContainer = tone(32.0, 90.0, shift = 60.0),
    )
}

private const val PASTEL_CHROMA = 0.75

private fun schemeOf(scheme: DynamicScheme, dark: Boolean): ColorScheme {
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
