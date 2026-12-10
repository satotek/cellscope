package dev.satotek.cellscope.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalThresholds

/** Active signal-colour thresholds; provided by [CellScopeTheme] so screens stay stateless. */
val LocalSignalThresholds = compositionLocalOf { SignalThresholds.STANDARD }

/**
 * Chrome (background / surfaces / text) comes from the colour scheme – the wallpaper-derived one
 * unless an accent is picked in Settings – so the app looks like a Pixel system app in both light
 * and dark. Semantic colours (RAT, signal quality) stay fixed – they carry meaning and must not
 * shift with the wallpaper or the accent.
 */
object Palette {
    val bg: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.background
    val surface: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.surfaceContainer
    val surfaceHi: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.surfaceContainerHigh
    val outline: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.outlineVariant
    val text: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.onSurface
    val textDim: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.onSurfaceVariant
    val accent: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.primary
    val onAccent: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.onPrimary

    private val dark: Boolean
        @Composable @ReadOnlyComposable
        get() =
            MaterialTheme.colorScheme.background.luminance() < 0.5f

    @Composable @ReadOnlyComposable
    private fun pick(d: Color, l: Color) = if (dark) d else l

    val nr: Color
        @Composable @ReadOnlyComposable
        get() = pick(Color(0xFF3DDC97), Color(0xFF0E8A5A))
    val lte: Color
        @Composable @ReadOnlyComposable
        get() = pick(Color(0xFF7FC8FF), Color(0xFF1565C0))
    val wcdma: Color
        @Composable @ReadOnlyComposable
        get() = pick(Color(0xFFFFC857), Color(0xFFB26A00))
    val gsm: Color
        @Composable @ReadOnlyComposable
        get() = pick(Color(0xFFFF8A65), Color(0xFFC63F17))
    val unknown: Color
        @Composable @ReadOnlyComposable
        get() = pick(Color(0xFF9E9E9E), Color(0xFF616161))
    val good: Color
        @Composable @ReadOnlyComposable
        get() = nr
    val fair: Color
        @Composable @ReadOnlyComposable
        get() = wcdma
    val poor: Color
        @Composable @ReadOnlyComposable
        get() = pick(Color(0xFFFF6B6B), Color(0xFFC62828))

    @Composable @ReadOnlyComposable
    fun rat(r: Rat) = when (r) {
        Rat.NR -> nr
        Rat.LTE -> lte
        Rat.WCDMA, Rat.TDSCDMA -> wcdma
        Rat.GSM -> gsm
        Rat.UNKNOWN -> unknown
    }

    @Composable @ReadOnlyComposable
    fun quality(q: SignalQuality) = when (q) {
        SignalQuality.GOOD -> good
        SignalQuality.FAIR -> fair
        SignalQuality.POOR -> poor
    }

    /** RSRP / RSRQ / SINR / RTT → colour via the active [LocalSignalThresholds]. */
    @Composable @ReadOnlyComposable
    fun rsrp(v: Int?) = v?.let { quality(LocalSignalThresholds.current.rsrpQuality(it)) } ?: textDim

    @Composable @ReadOnlyComposable
    fun rsrq(v: Int?) = v?.let { quality(LocalSignalThresholds.current.rsrqQuality(it)) } ?: textDim

    @Composable @ReadOnlyComposable
    fun sinr(v: Int?) = v?.let { quality(LocalSignalThresholds.current.sinrQuality(it)) } ?: textDim

    @Composable @ReadOnlyComposable
    fun rtt(v: Double?, missing: Color = textDim) =
        v?.let { quality(SignalThresholds.rttQuality(it)) } ?: missing
}

/**
 * Readings, in Roboto Flex: the same shapes as the system Roboto, so it sits quietly beside the
 * rest of the text, with equal-width digits so columns line up. The variable axes are what it is
 * here for; [Readout] narrows the big figures so a three-digit RSRP stays large on a small screen.
 * The bundled file is cut to Latin and three axes (weight, width, optical size), so anything else
 * (Japanese, arrows) falls back to the system font glyph by glyph.
 */
@OptIn(ExperimentalTextApi::class)
private fun flex(weight: FontWeight, width: Float = 100f, opticalSize: Float? = null) = Font(
    R.font.roboto_flex,
    weight = weight,
    variationSettings = FontVariation.Settings(
        *listOfNotNull(
            FontVariation.weight(weight.weight),
            FontVariation.width(width),
            opticalSize?.let { FontVariation.Setting("opsz", it) },
        ).toTypedArray(),
    ),
)

private val readingWeights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

val Numeric: FontFamily = FontFamily(readingWeights.map { flex(it) })

/** The one or two figures a screen is about: narrower, and drawn for display size. */
val Readout: FontFamily = FontFamily(readingWeights.map { flex(it, width = 84f, opticalSize = 72f) })

/** Identifiers, raw dumps and licence texts, where each character's position carries meaning. */
val Code: FontFamily = FontFamily.Monospace

private const val TABULAR = "tnum"

/** Expressive defaults for everything textual, all with tabular figures so readings line up. */
private val typography = Typography().let { t ->
    fun TextStyle.tabular() = copy(fontFeatureSettings = TABULAR)
    t.copy(
        displayLarge = t.displayLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp).tabular(),
        displayMedium = t.displayMedium.tabular(),
        displaySmall = t.displaySmall.tabular(),
        headlineLarge = t.headlineLarge.tabular(),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold).tabular(),
        headlineSmall = t.headlineSmall.tabular(),
        titleLarge = t.titleLarge.tabular(),
        titleMedium = t.titleMedium.tabular(),
        titleSmall = t.titleSmall.tabular(),
        bodyLarge = t.bodyLarge.tabular(),
        bodyMedium = t.bodyMedium.tabular(),
        bodySmall = t.bodySmall.tabular(),
        labelLarge = t.labelLarge.tabular(),
        labelMedium = t.labelMedium.tabular(),
        labelSmall = t.labelSmall.copy(fontWeight = FontWeight.Medium).tabular(),
    )
}

/** Resolves the Settings theme mode to a dark flag; anything but "light"/"dark" follows the system. */
@Composable
fun isDarkFor(mode: String): Boolean = when (mode) {
    "light" -> false
    "dark" -> true
    else -> isSystemInDarkTheme()
}

/** Everything Settings decides about the look: brightness, true black when dark, accent and signal colours. */
data class Appearance(
    val mode: String = "system",
    val pureBlack: Boolean = true,
    val seed: Int = 0,
    val thresholds: SignalThresholds = SignalThresholds.STANDARD,
)

@Composable
fun CellScopeTheme(appearance: Appearance, content: @Composable () -> Unit) =
    CellScopeTheme(
        darkTheme = isDarkFor(appearance.mode),
        black = appearance.pureBlack,
        seed = appearance.seed,
        thresholds = appearance.thresholds,
        content = content,
    )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CellScopeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    black: Boolean = false,
    seed: Int = 0,
    thresholds: SignalThresholds = LocalSignalThresholds.current,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val base = when {
        seed != 0 -> remember(seed, darkTheme) { seedColorScheme(seed, darkTheme) }
        darkTheme -> dynamicDarkColorScheme(ctx)
        else -> dynamicLightColorScheme(ctx)
    }
    // Only the ground goes black: OLED pixels behind it switch off, which matters for an overlay
    // HUD left up for hours. Cards keep their tonal containers so panels still read as panels.
    // A pastel brings its own tinted dark ground; blacking it out would leave only the cards pastel.
    val scheme = if (darkTheme && black && !isPastel(seed)) {
        base.copy(background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black)
    } else {
        base
    }
    CompositionLocalProvider(LocalSignalThresholds provides thresholds) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            typography = typography,
            content = content,
        )
    }
}
