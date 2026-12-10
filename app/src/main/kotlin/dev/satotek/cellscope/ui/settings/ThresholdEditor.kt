package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.ThresholdMetric
import dev.satotek.cellscope.ui.components.SettingTextStart
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The custom bounds as three coloured bars, one per metric, each with two handles: drag the
 * green/yellow edge or the yellow/red edge. The reading the phone has right now sits on the bar as a
 * marker, so the effect of a bound is visible as it moves rather than learnt from the numbers.
 *
 * Dragging edits a local copy and saves on release: the thresholds feed every screen's colours, and
 * rewriting them on each pointer frame would recompose the whole app under the finger.
 */
@Composable
internal fun ThresholdEditor(thresholds: SignalThresholds, current: Map<ThresholdMetric, Int?>, onChange: (SignalThresholds) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, bottom = 8.dp)) {
        for (metric in ThresholdMetric.entries) {
            val (good, fair) = thresholds.bounds(metric)
            ThresholdBar(metric, good, fair, current[metric]) { g, f -> onChange(thresholds.with(metric, g, f)) }
        }
    }
}

@Composable
private fun ThresholdBar(metric: ThresholdMetric, good: Int, fair: Int, now: Int?, onCommit: (Int, Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    // Local while dragging; reset from the saved bounds whenever they change underneath (a preset, a restore).
    var g by remember(good) { mutableStateOf(good) }
    var f by remember(fair) { mutableStateOf(fair) }
    val commit by rememberUpdatedState { onCommit(g, f) }
    val span = (metric.max - metric.min).toFloat()
    val goodLabel = stringResource(R.string.threshold_good_edge)
    val fairLabel = stringResource(R.string.threshold_fair_edge)

    Column(Modifier.padding(vertical = 6.dp)) {
        Row {
            Text(metric.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Palette.text)
            Spacer(Modifier.weight(1f))
            Text(
                "${fmt(f)} / ${fmt(g)} ${metric.unit}",
                fontFamily = Numeric,
                style = MaterialTheme.typography.labelMedium,
                color = Palette.textDim,
            )
        }
        val good0 = Palette.good
        val fair0 = Palette.fair
        val poor0 = Palette.poor
        val knob = Palette.text
        val marker = Palette.accent
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .semantics {
                    contentDescription = "${metric.label}: $fairLabel ${fmt(f)}, $goodLabel ${fmt(g)} ${metric.unit}"
                    customActions = listOf(
                        CustomAccessibilityAction("$goodLabel +1") { onCommit(g + 1, f).let { true } },
                        CustomAccessibilityAction("$goodLabel −1") { onCommit(g - 1, f).let { true } },
                        CustomAccessibilityAction("$fairLabel +1") { onCommit(g, f + 1).let { true } },
                        CustomAccessibilityAction("$fairLabel −1") { onCommit(g, f - 1).let { true } },
                    )
                }
                // Keyed like g and f: a gesture block outlives recomposition, and after a commit
                // replaces those states it would otherwise drag the discarded ones.
                .pointerInput(metric, good, fair) {
                    fun valueAt(x: Float) = (metric.min + x / size.width * span).roundToInt().coerceIn(metric.min, metric.max)
                    var draggingGood = true
                    detectDragGestures(
                        onDragStart = { o ->
                            val v = valueAt(o.x)
                            // Grab whichever handle is nearer; ties go to the one the value lies beyond.
                            draggingGood = abs(v - g) < abs(v - f) || (abs(v - g) == abs(v - f) && v >= g)
                        },
                        onDragEnd = { commit() },
                        onDragCancel = { commit() },
                    ) { change, _ ->
                        val v = valueAt(change.position.x)
                        val before = g to f
                        if (draggingGood) g = v.coerceIn(f + 1, metric.max) else f = v.coerceIn(metric.min, g - 1)
                        if (before != (g to f)) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    }
                }
                .pointerInput(metric, good, fair) {
                    detectTapGestures { o ->
                        val v = (metric.min + o.x / size.width * span).roundToInt().coerceIn(metric.min, metric.max)
                        if (abs(v - g) <= abs(v - f)) g = v.coerceIn(f + 1, metric.max) else f = v.coerceIn(metric.min, g - 1)
                        commit()
                    }
                },
        ) {
            fun x(v: Int) = (v - metric.min) / span * size.width
            val barH = 12.dp.toPx()
            val top = size.height - barH - 6.dp.toPx()
            val r = CornerRadius(barH / 2)
            drawRoundRect(poor0, Offset(0f, top), Size(size.width, barH), r)
            drawRect(fair0, Offset(x(f), top), Size(x(g) - x(f), barH))
            drawRoundRect(good0, Offset(x(g), top), Size(size.width - x(g), barH), r)
            // Square off the green's left edge so the yellow meets it cleanly.
            drawRect(good0, Offset(x(g), top), Size(barH / 2, barH))
            for (v in listOf(f, g)) {
                drawCircle(Color.Black.copy(alpha = 0.25f), radius = 11.dp.toPx(), center = Offset(x(v), top + barH / 2 + 1.dp.toPx()))
                drawCircle(knob, radius = 10.dp.toPx(), center = Offset(x(v), top + barH / 2))
            }
            now?.coerceIn(metric.min, metric.max)?.let { v ->
                val cx = x(v)
                val tri = Path().apply {
                    moveTo(cx - 6.dp.toPx(), top - 12.dp.toPx())
                    lineTo(cx + 6.dp.toPx(), top - 12.dp.toPx())
                    lineTo(cx, top - 3.dp.toPx())
                    close()
                }
                drawPath(tri, marker)
            }
        }
        if (now != null) {
            Text(
                stringResource(R.string.threshold_now, fmt(now), metric.unit),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
        }
    }
}

private fun fmt(v: Int) = if (v < 0) "−${-v}" else "$v"
