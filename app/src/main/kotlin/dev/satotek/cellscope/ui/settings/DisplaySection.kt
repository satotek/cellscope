package dev.satotek.cellscope.ui.settings

import android.app.LocaleManager
import android.content.Intent
import android.os.LocaleList
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.ThresholdMetric
import dev.satotek.cellscope.overlay.HudSize
import dev.satotek.cellscope.ui.components.ChoiceChips
import dev.satotek.cellscope.ui.components.GroupDivider
import dev.satotek.cellscope.ui.components.InfoButton
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingRow
import dev.satotek.cellscope.ui.components.SettingTextStart
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.components.UnderRow
import dev.satotek.cellscope.ui.components.withSegmentHaptic
import dev.satotek.cellscope.ui.theme.AccentPresets
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import dev.satotek.cellscope.ui.theme.PastelPresets
import dev.satotek.cellscope.ui.theme.isDarkFor
import dev.satotek.cellscope.ui.theme.isPastel
import dev.satotek.cellscope.ui.theme.seedColorScheme

/** Theme, language, signal colours, navigation and screen: how the app looks wherever it is. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppearanceBlock(vm: MainViewModel) {
    val context = LocalContext.current
    val keepScreenOn by vm.keepScreenOn.collectAsStateWithLifecycle()
    val homePattern by vm.homePattern.collectAsStateWithLifecycle()
    val navStyle by vm.navStyle.collectAsStateWithLifecycle()
    val navBallSide by vm.navBallSide.collectAsStateWithLifecycle()
    val appearance by vm.appearance.collectAsStateWithLifecycle()
    Column {
        SettingHeading(stringResource(R.string.theme), Icons.Outlined.Palette)
        BrightnessRow(appearance.mode) { vm.setThemeMode(it) }
        AccentRow(appearance.seed, dark = isDarkFor(appearance.mode), onSelect = withSegmentHaptic { vm.setAccentSeed(it) })
        TonalPreview()
        SwitchRow(
            stringResource(R.string.pure_black),
            Icons.Outlined.DarkMode,
            appearance.pureBlack,
            { vm.setPureBlack(it) },
            subtitle = stringResource(R.string.pure_black_summary),
            // Pastels keep their tinted ground in dark, so black does not apply to them.
            enabled = appearance.mode != "light" && !isPastel(appearance.seed),
        )
        SwitchRow(
            stringResource(R.string.home_pattern),
            Icons.Outlined.Grain,
            homePattern,
            { vm.setHomePattern(it) },
            subtitle = stringResource(R.string.home_pattern_summary),
        )
        GroupDivider()
        // Per-app locale (API 33+): setting it recreates the activity, so no state of our own.
        val localeManager = context.getSystemService(LocaleManager::class.java)
        val currentLang = localeManager.applicationLocales.let { if (it.isEmpty) "" else it[0].language }
        SettingRow(stringResource(R.string.language), Icons.Outlined.Translate, subtitle = { Text(stringResource(R.string.language_summary)) })
        ChoiceChips(
            listOf("" to stringResource(R.string.lang_system), "ja" to "日本語", "en" to "English"),
            currentLang,
            { localeManager.applicationLocales = if (it.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(it) },
        )
        GroupDivider()
        SettingRow(
            stringResource(R.string.signal_colours),
            Icons.Outlined.SignalCellularAlt,
            subtitle = { Text(stringResource(R.string.signal_colours_summary)) },
            trailing = { InfoButton(stringResource(R.string.signal_colours), stringResource(R.string.signal_colours_p1), stringResource(R.string.signal_colours_p2)) },
        )
        val custom = appearance.thresholds.key == SignalThresholds.CUSTOM_KEY
        ChoiceChips(
            listOf(
                SignalThresholds.STANDARD.key to stringResource(R.string.signal_preset_standard),
                SignalThresholds.STRICT.key to stringResource(R.string.signal_preset_strict),
                SignalThresholds.LENIENT.key to stringResource(R.string.signal_preset_lenient),
                SignalThresholds.CUSTOM_KEY to stringResource(R.string.signal_preset_custom),
            ),
            appearance.thresholds.key,
            { key -> if (key == SignalThresholds.CUSTOM_KEY) vm.useCustomThresholds() else vm.setSignalThresholds(SignalThresholds.fromKey(key)) },
        )
        if (custom) {
            val snapshot by vm.state.collectAsStateWithLifecycle()
            val serving = snapshot.serving
            Text(
                stringResource(R.string.threshold_custom_hint),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
                modifier = Modifier.padding(start = SettingTextStart, end = 16.dp, bottom = 4.dp),
            )
            ThresholdEditor(
                appearance.thresholds,
                mapOf(ThresholdMetric.RSRP to serving?.rsrp, ThresholdMetric.RSRQ to serving?.rsrq, ThresholdMetric.SINR to serving?.sinr),
                { vm.setSignalThresholds(it) },
            )
        } else {
            UnderRow {
                val t = appearance.thresholds
                fun fmtDb(v: Int) = if (v < 0) "−${-v}" else "$v"
                Text(
                    "RSRP ${fmtDb(t.rsrpGood)} / ${fmtDb(t.rsrpFair)} dBm · RSRQ ${fmtDb(t.rsrqGood)} / ${fmtDb(t.rsrqFair)} dB · SINR ${fmtDb(t.sinrGood)} / ${fmtDb(t.sinrFair)} dB",
                    fontFamily = Numeric,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                )
            }
        }
        GroupDivider()
        SettingRow(
            stringResource(R.string.nav_style),
            Icons.Outlined.Explore,
            subtitle = { Text(stringResource(R.string.nav_style_choice_summary)) },
            trailing = { InfoButton(stringResource(R.string.nav_style_ball), stringResource(R.string.nav_style_summary)) },
        )
        ChoiceChips(
            listOf("bar" to stringResource(R.string.nav_style_bar), "ball" to stringResource(R.string.nav_style_ball)),
            navStyle,
            { vm.setNavStyle(it) },
        )
        if (navStyle == "ball") {
            ChoiceChips(
                listOf("start" to stringResource(R.string.nav_ball_left), "end" to stringResource(R.string.nav_ball_right)),
                navBallSide,
                { vm.setNavBallSide(it) },
            )
        }
        GroupDivider()
        SwitchRow(
            stringResource(R.string.keep_screen_on),
            Icons.Outlined.BrightnessHigh,
            keepScreenOn,
            { vm.setKeepScreenOn(it) },
            subtitle = stringResource(R.string.keep_screen_on_summary),
        )
    }
}

/** The picture-in-picture and floating HUD. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HudBlock(vm: MainViewModel) {
    val context = LocalContext.current
    val pipAuto by vm.pipAuto.collectAsStateWithLifecycle()
    val overlayOn by vm.overlayEnabled.collectAsStateWithLifecycle()
    val hudSize by vm.hudSize.collectAsStateWithLifecycle()
    val hudOpacity by vm.hudOpacity.collectAsStateWithLifecycle()
    Column {
        SettingHeading(stringResource(R.string.hud), Icons.Outlined.PictureInPictureAlt)
        SwitchRow(
            stringResource(R.string.pip_auto),
            Icons.Outlined.Home,
            pipAuto && !overlayOn,
            { vm.setPipAuto(it) },
            subtitle = stringResource(R.string.pip_auto_summary),
            enabled = !overlayOn,
            info = { InfoButton(stringResource(R.string.pip_auto), stringResource(R.string.pip_auto_p1), stringResource(R.string.pip_auto_p2)) },
        )
        SwitchRow(
            stringResource(R.string.overlay),
            Icons.Outlined.Layers,
            overlayOn,
            { on ->
                if (on && !Settings.canDrawOverlays(context)) {
                    vm.setOverlayEnabled(true)
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()))
                } else {
                    vm.setOverlayEnabled(on)
                }
            },
            subtitle = stringResource(R.string.overlay_summary),
            info = { InfoButton(stringResource(R.string.overlay), stringResource(R.string.overlay_p1), stringResource(R.string.overlay_p2)) },
        )
        SettingRow(stringResource(R.string.hud_size), Icons.Outlined.AspectRatio, subtitle = { Text(stringResource(R.string.hud_size_summary)) }, enabled = overlayOn)
        ChoiceChips(
            listOf(
                HudSize.COMPACT to stringResource(R.string.hud_size_compact),
                HudSize.STANDARD to stringResource(R.string.hud_size_standard),
                HudSize.DETAILED to stringResource(R.string.hud_size_detailed),
            ),
            hudSize,
            { vm.setHudSize(it) },
            enabled = overlayOn,
        )
        SettingRow(stringResource(R.string.hud_opacity), Icons.Outlined.Opacity, subtitle = { Text(stringResource(R.string.hud_opacity_summary)) }, enabled = overlayOn)
        ChoiceChips(
            listOf(60 to "60%", 80 to "80%", 100 to "100%"),
            hudOpacity,
            { vm.setHudOpacity(it) },
            enabled = overlayOn,
        )
    }
}

/** Light, dark or the system's: a connected group because the three together cover the choice. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BrightnessRow(selected: String, onSelect: (String) -> Unit) {
    val select = withSegmentHaptic(onSelect)
    val choices = listOf(
        Triple("system", R.string.theme_system, Icons.Outlined.BrightnessAuto),
        Triple("light", R.string.theme_light, Icons.Outlined.LightMode),
        Triple("dark", R.string.theme_dark, Icons.Outlined.DarkMode),
    )
    Row(
        Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        choices.forEachIndexed { i, (id, label, icon) ->
            ToggleButton(
                checked = selected == id,
                onCheckedChange = { if (selected != id) select(id) },
                modifier = Modifier.weight(1f),
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
            ) {
                Icon(icon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

/**
 * Where the colour comes from: the wallpaper, or one of the presets. Each swatch is filled with
 * the primary its seed actually yields in the current brightness, not the raw seed, so what is
 * picked is what the tabs and switches will show.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentRow(seed: Int, dark: Boolean, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.accent_color), style = MaterialTheme.typography.bodyMedium, color = Palette.textDim)
        Spacer(Modifier.height(8.dp))
        // One radio group across both rows: a pastel and a standard accent exclude each other.
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Swatch(selected = seed == 0, fill = null, label = stringResource(R.string.accent_wallpaper)) { onSelect(0) }
                AccentPresets.forEach { accent ->
                    val fill = remember(accent.seed, dark) { seedColorScheme(accent.seed, dark).primary }
                    Swatch(selected = seed == accent.seed, fill = fill, label = stringResource(accent.name)) { onSelect(accent.seed) }
                }
            }
            Text(stringResource(R.string.accent_pastel), style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PastelPresets.forEach { accent ->
                    // A pastel is about its soft ground, so the swatch shows that rather than the primary.
                    val fill = remember(accent.seed) { seedColorScheme(accent.seed, dark = false).primaryContainer }
                    Swatch(selected = seed == accent.seed, fill = fill, label = stringResource(accent.name)) { onSelect(accent.seed) }
                }
            }
        }
    }
}

/**
 * The roles the live scheme hands out, accent to ground, as one strip. Read from the theme rather
 * than recomputed, so it shows exactly what wallpaper or preset produced, pure black included, and
 * each band eases into its new colour so a change of source reads as the palette shifting.
 */
@Composable
private fun TonalPreview() {
    val c = MaterialTheme.colorScheme
    val roles = listOf(
        c.primary, c.onPrimaryContainer, c.primaryContainer, c.secondary, c.secondaryContainer,
        c.tertiary, c.tertiaryContainer, c.surfaceContainerHighest, c.surfaceContainer, c.surface,
    )
    Row(
        Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, top = 12.dp, bottom = 4.dp).height(28.dp)
            .clip(RoundedCornerShape(14.dp)).border(1.dp, Palette.outline, RoundedCornerShape(14.dp)),
    ) {
        roles.forEachIndexed { i, role ->
            val shown by animateColorAsState(role, label = "tone $i")
            Box(Modifier.weight(1f).fillMaxHeight().background(shown))
        }
    }
}

/** One colour source: a filled circle that gains a ring and a check when it is the live one. */
@Composable
private fun Swatch(selected: Boolean, fill: Color?, label: String, onClick: () -> Unit) {
    val ring by animateColorAsState(if (selected) Palette.accent else Color.Transparent, label = "swatch ring")
    Box(
        Modifier.size(44.dp)
            .border(2.dp, ring, CircleShape)
            .padding(4.dp)
            .clip(CircleShape)
            .background(fill ?: MaterialTheme.colorScheme.surfaceContainerHighest)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        when {
            selected -> Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = if (fill != null) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer)
            fill == null -> Icon(Icons.Rounded.Wallpaper, null, Modifier.size(20.dp), tint = Palette.textDim)
        }
    }
}
