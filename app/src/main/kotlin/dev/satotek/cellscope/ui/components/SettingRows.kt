package dev.satotek.cellscope.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.delay

/*
 * The pieces every settings page is built from, so pages cannot drift apart. Everything hangs off
 * two vertical lines: icons at 16dp and text at [SettingTextStart], the column a ListItem puts its
 * headline in once it has a leading icon. Headings, chips, sliders and fields beneath a row start
 * there too, which is what makes a page of mixed controls read as one list.
 *
 * How a setting explains itself, the same everywhere so people learn where to look:
 * - every setting is a row with its name and one line saying what it does;
 * - ⓘ sits at the row's end and holds only what that line cannot (how it works, what it needs,
 *   what it costs), never a repeat of it; headings carry no ⓘ;
 * - a heading names a group of two or more settings and never repeats a row's name;
 * - chips and sliders sit right under the row they set, with no loose text of their own.
 */

/** Where a ListItem with a leading icon starts its text: 16 padding + 24 icon + 12 gap (Material 3 1.5 ListItem). */
val SettingTextStart = 52.dp

private val rowColors @Composable get() = ListItemDefaults.colors(containerColor = Color.Transparent)
private val disabledRowColors @Composable get() = ListItemDefaults.colors(
    containerColor = Color.Transparent,
    headlineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
    supportingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
    leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
)

/**
 * The setting a search result opened, by its title. Rows and headings compare their own title with
 * it, so a page needs no ids of its own to be searchable: the matching one scrolls itself into view
 * and pulses once.
 */
class SettingsTarget(val title: String)

val LocalSettingsTarget = staticCompositionLocalOf<SettingsTarget?> { null }

@Composable
private fun Modifier.settingAnchor(title: String): Modifier {
    val target = LocalSettingsTarget.current
    if (target?.title != title) return this
    val requester = remember { BringIntoViewRequester() }
    val glow = remember { Animatable(0f) }
    LaunchedEffect(target) {
        // Let the page settle (the list's own scroll to this block) before asking for the exact row.
        delay(250)
        requester.bringIntoView()
        repeat(2) {
            glow.animateTo(0.22f, tween(220))
            glow.animateTo(0f, tween(420))
        }
    }
    val accent = Palette.accent
    return this.bringIntoViewRequester(requester).drawBehind { drawRect(accent.copy(alpha = glow.value)) }
}

/** A group title in the accent, its icon in the row icons' column and its text in theirs. */
@Composable
fun SettingHeading(text: String, icon: ImageVector, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.settingAnchor(text).fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(SettingTextStart - 16.dp)) { Icon(icon, null, Modifier.size(20.dp), tint = Palette.accent) }
        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Palette.accent, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/**
 * One switch and the sentence saying what it does. The whole row is the target and is announced as
 * a switch, so a screen reader hears the state; the Switch itself takes no callback so a tap is
 * counted once.
 */
@Composable
fun SwitchRow(
    title: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    info: (@Composable () -> Unit)? = null,
) {
    val toggle = withToggleHaptic(onCheckedChange)
    ListItem(
        modifier = Modifier.settingAnchor(title).toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = toggle),
        leadingContent = { Icon(icon, null) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                info?.invoke()
                Switch(checked = checked, onCheckedChange = null, enabled = enabled)
            }
        },
        colors = if (enabled) rowColors else disabledRowColors,
    ) {
        Text(title)
    }
}

/** A row that is a setting's label, with whatever control or action it carries on the right. */
@Composable
fun SettingRow(
    title: String,
    icon: ImageVector,
    subtitle: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.settingAnchor(title).then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier),
        leadingContent = { Icon(icon, null) },
        supportingContent = subtitle,
        trailingContent = trailing,
        colors = if (enabled) rowColors else disabledRowColors,
    ) {
        Text(title)
    }
}

/** Content that belongs to the row above it (a slider, a field), indented to that row's text. */
@Composable
fun UnderRow(content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, bottom = 8.dp), content = content)
}

/**
 * Mutually exclusive choices as chips that wrap rather than scroll: scrolling hides the options past
 * the edge, and in a settings page the extra line costs nothing.
 */
@Composable
fun <T> ChoiceChips(choices: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, enabled: Boolean = true) {
    val select = withSegmentHaptic(onSelect)
    FlowRow(
        Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        choices.forEach { (id, label) ->
            FilterChip(
                selected = selected == id,
                onClick = { if (selected != id) select(id) },
                label = { Text(label) },
                enabled = enabled,
            )
        }
    }
}

/**
 * Multi-select chips indented to [SettingTextStart]. Attempts to deselect past [minSelected]
 * give a reject haptic rather than disabling selected chips.
 */
@Composable
fun <T> MultiChoiceChips(
    choices: List<Pair<T, String>>,
    selected: Set<T>,
    onToggle: (T) -> Unit,
    enabled: Boolean = true,
    minSelected: Int = 0,
) {
    val haptics = LocalHapticFeedback.current
    FlowRow(
        Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        choices.forEach { (id, label) ->
            val isSelected = id in selected
            FilterChip(
                selected = isSelected,
                onClick = {
                    if (isSelected && selected.size <= minSelected) {
                        haptics.performHapticFeedback(HapticFeedbackType.Reject)
                    } else {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onToggle(id)
                    }
                },
                label = { Text(label) },
                enabled = enabled,
            )
        }
    }
}

/** The line between two groups on a page; rows inside a group need none, their icons line them up. */
@Composable
fun GroupDivider() = HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Palette.outline)
