package dev.satotek.cellscope.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * Material 3's switches and toggle buttons change state silently (only its time picker vibrates), so
 * a state the user flipped is felt here instead of only seen.
 */
@Composable
fun withToggleHaptic(onChange: (Boolean) -> Unit): (Boolean) -> Unit {
    val haptics = LocalHapticFeedback.current
    return { on ->
        haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        onChange(on)
    }
}

/** One step of a segmented choice: a light tick rather than the on/off pair of a switch. */
@Composable
fun <T> withSegmentHaptic(onSelect: (T) -> Unit): (T) -> Unit {
    val haptics = LocalHapticFeedback.current
    return { value ->
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        onSelect(value)
    }
}
