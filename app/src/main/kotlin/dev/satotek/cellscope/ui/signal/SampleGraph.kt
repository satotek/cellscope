package dev.satotek.cellscope.ui.signal

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.ui.components.ChartWindows
import dev.satotek.cellscope.ui.components.SignalChart
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date

/** The [minutes]-wide window centred on [anchor], kept inside the recorded history. */
internal fun inspectRange(samples: List<SignalSample>, minutes: Int, anchor: Long): LongRange {
    val span = minOf(minutes * 60_000L, (samples.last().t - samples.first().t).coerceAtLeast(1_000L))
    val end = (anchor + span / 2).coerceIn(samples.first().t + span, maxOf(samples.last().t, samples.first().t + span))
    return (end - span)..end
}

/** The metrics the sheet switches between; neighbours are listed under its chart instead. */
private val SHEET_METRICS = listOf(ChartMetric.RSRP, ChartMetric.RSRQ, ChartMetric.SINR, ChartMetric.SPEED, ChartMetric.RTT)

/** The inspector sheet's chart: one metric at a time over its own window. */
@Composable
internal fun SampleGraph(
    samples: List<SignalSample>,
    events: List<CellEvent>,
    selected: SignalSample,
    metric: String,
    minutes: Int,
    anchor: Long,
    onMetric: (String) -> Unit,
    onMinutes: (Int) -> Unit,
    onSelect: (SignalSample) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    onFullScreen: () -> Unit,
    live: Boolean? = null, // null: not a live source (replay); false: paused on a past sample
    onGoLive: () -> Unit = {},
) {
    val range = inspectRange(samples, minutes, anchor)
    val m = ChartMetric.of(metric)
    val visible = samples.filter { it.t in range }
    val plot = m.plot(visible, Palette.rat(selected.rat), fitted = m == ChartMetric.SPEED || m == ChartMetric.RTT)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        InspectHeader(selected, live, onGoLive, onStep = null) {
            IconButton(onClick = onFullScreen) {
                Icon(Icons.Default.OpenInFull, stringResource(R.string.signal_fullscreen))
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SHEET_METRICS.forEach { x ->
                FilterChip(selected = m == x, onClick = { onMetric(x.name) }, label = { Text(x.label()) })
            }
        }
        WindowChips(minutes, onMinutes)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(m.label(), style = MaterialTheme.typography.labelLarge, color = Palette.textDim, modifier = Modifier.weight(1f))
            MetricReadout(m, selected)
        }
        InspectChart(samples, events, selected, m, plot, range, 190, onSelect, onScrubbing, timeLabels = true)
        Text(
            stringResource(if (live == false) R.string.signal_paused_hint else R.string.signal_scrub_hint),
            style = MaterialTheme.typography.labelSmall,
            color = Palette.textDim,
        )
    }
}

/**
 * The full-screen inspector: the chosen metrics stacked on one time axis and cursor, each fitted
 * to its panel. A portrait screen is tall rather than wide, so its height goes to showing how the
 * metrics moved together rather than to one stretched line.
 */
@Composable
internal fun StackedCharts(
    samples: List<SignalSample>,
    events: List<CellEvent>,
    selected: SignalSample?,
    range: LongRange,
    minutes: Int,
    panels: List<String>,
    onPanelsChange: (List<String>) -> Unit,
    onMinutes: (Int) -> Unit,
    onSelect: (SignalSample) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    onStep: ((Int) -> Unit)?,
    onClose: () -> Unit,
    live: Boolean?,
    onGoLive: () -> Unit,
) {
    val shownPanels = parsePanels(panels)
    val visible = samples.filter { it.t in range }
    val shown = selected ?: visible.lastOrNull() ?: samples.lastOrNull() ?: return
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        InspectHeader(shown, live, onGoLive, onStep) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.CloseFullscreen, stringResource(R.string.signal_exit_fullscreen))
            }
        }
        WindowChips(minutes, onMinutes)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChartMetric.entries.forEach { x ->
                val on = x in shownPanels
                FilterChip(selected = on, label = { Text(x.label()) }, onClick = {
                    // At least one panel stays, or the screen would hold nothing to scrub.
                    val next = if (on) shownPanels - x else (shownPanels + x).sortedBy { it.ordinal }
                    if (next.isNotEmpty()) onPanelsChange(next.map { it.name })
                })
            }
        }
        shownPanels.forEach { m ->
            Column(
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.surface)
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text(m.label(), style = MaterialTheme.typography.labelLarge, color = Palette.textDim, modifier = Modifier.weight(1f))
                    MetricReadout(m, shown)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    InspectChart(
                        samples, events, selected, m, m.plot(visible, Palette.rat(shown.rat), fitted = true), range,
                        maxHeight.value.toInt().coerceAtLeast(48), onSelect, onScrubbing, timeLabels = m == shownPanels.last(),
                    )
                }
            }
        }
        Text(
            stringResource(if (live == false) R.string.signal_paused_hint else R.string.signal_scrub_hint),
            style = MaterialTheme.typography.labelSmall,
            color = Palette.textDim,
        )
    }
}

/** A full-screen window drawn under the system bars, as the rest of the app is. */
@Composable
internal fun FullScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = Palette.bg) { content() }
    }
}

@Composable
private fun InspectHeader(
    smp: SignalSample,
    live: Boolean?,
    onGoLive: () -> Unit,
    onStep: ((Int) -> Unit)?,
    trailing: @Composable () -> Unit,
) {
    val time = SimpleDateFormat("HH:mm:ss", LocalConfiguration.current.locales[0]).format(Date(smp.t))
    // As tall as the step buttons whether or not they show: scrubbing pauses the sheet and brings
    // them in, and the charts below should not move while the finger is on them.
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(time, style = MaterialTheme.typography.titleLarge, fontFamily = Numeric, color = Palette.text)
            Text(
                "${smp.rat.label} · ${smp.band} · PCI ${smp.pci ?: "—"}",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
        }
        when (live) {
            true -> Text(
                stringResource(R.string.signal_live),
                style = MaterialTheme.typography.labelMedium,
                color = Palette.accent,
                modifier = Modifier.padding(horizontal = 8.dp),
            )

            false -> TextButton(onClick = onGoLive) { Text(stringResource(R.string.signal_go_live)) }

            null -> {}
        }
        if (onStep != null && live != true) {
            IconButton(onClick = { onStep(-1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.signal_previous_sample))
            }
            IconButton(onClick = { onStep(1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.signal_next_sample))
            }
        }
        trailing()
    }
}

@Composable
private fun WindowChips(minutes: Int, onMinutes: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartWindows.minutes.forEach { value ->
            FilterChip(
                selected = minutes == value,
                onClick = { onMinutes(value) },
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.signal_minutes, value)) },
            )
        }
    }
}

@Composable
private fun InspectChart(
    samples: List<SignalSample>,
    events: List<CellEvent>,
    selected: SignalSample?,
    metric: ChartMetric,
    plot: MetricPlot,
    range: LongRange,
    heightDp: Int,
    onSelect: (SignalSample) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    timeLabels: Boolean,
) {
    val idx = selected?.let { samples.indexOf(it) } ?: -1
    val time = selected?.let { SimpleDateFormat("HH:mm:ss", LocalConfiguration.current.locales[0]).format(Date(it.t)) } ?: ""
    val description = stringResource(R.string.signal_inspect_chart, metric.label(), time)
    val previous = stringResource(R.string.signal_previous_sample)
    val next = stringResource(R.string.signal_next_sample)
    SignalChart(
        samples, events, plot.series, plot.yMin, plot.yMax, plot.yStep, emptyList(),
        range = range, heightDp = heightDp, yFormat = plot.yFormat,
        cursorT = selected?.t, pillsFor = 0, onTapSample = onSelect,
        scrubEnabled = true, onScrubbing = onScrubbing, timeLabels = timeLabels,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = description
            if (idx >= 0) {
                customActions = listOf(
                    CustomAccessibilityAction(previous) {
                        samples.getOrNull(idx - 1)?.let(onSelect)
                        idx > 0
                    },
                    CustomAccessibilityAction(next) {
                        samples.getOrNull(idx + 1)?.let(onSelect)
                        idx < samples.lastIndex
                    },
                )
            }
        },
    )
}

internal val DEFAULT_STACKED_PANELS = listOf("RSRP", "SINR", "SPEED", "RTT")

/** The panel choice lives in settings (and so in backups); this only maps it to chart metrics. */
private fun parsePanels(keys: List<String>): List<ChartMetric> =
    keys.mapNotNull { key -> ChartMetric.entries.firstOrNull { it.name == key } }
        .ifEmpty { DEFAULT_STACKED_PANELS.mapNotNull { key -> ChartMetric.entries.firstOrNull { it.name == key } } }
