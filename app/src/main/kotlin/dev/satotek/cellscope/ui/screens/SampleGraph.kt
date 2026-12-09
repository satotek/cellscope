package dev.satotek.cellscope.ui.screens

import dev.satotek.cellscope.ui.components.ChartWindows
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.ui.components.Series
import dev.satotek.cellscope.ui.components.SignalChart
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date

private val METRICS = listOf("RSRP", "RSRQ", "SINR")

private fun servingPick(metric: String): (SignalSample) -> Int? = when (metric) {
    "RSRQ" -> { s -> s.rsrq }
    "SINR" -> { s -> s.sinr }
    else -> { s -> s.rsrp }
}

private fun nrPick(metric: String): (SignalSample) -> Int? = when (metric) {
    "RSRQ" -> { s -> s.nrRsrq }
    "SINR" -> { s -> s.nrSinr }
    else -> { s -> s.nrRsrp }
}

private fun unitOf(metric: String) = if (metric == "RSRP") "dBm" else "dB"

@Composable
private fun metricColor(metric: String, v: Int?): Color = when (metric) {
    "RSRQ" -> Palette.rsrq(v)
    "SINR" -> Palette.sinr(v)
    else -> Palette.rsrp(v)
}

/** The fixed scale the sheet uses, so one glance compares with another. */
private fun fullScale(metric: String) = when (metric) {
    "RSRQ" -> Triple(-25, 0, 5)
    "SINR" -> Triple(-10, 40, 10)
    else -> Triple(-140, -40, 20)
}

/** A scale fitted to what is on screen, for panels too short to spend on the empty part of the range. */
private fun fittedScale(metric: String, values: List<Int>): Triple<Int, Int, Int> {
    val bounds = fullScale(metric)
    if (values.isEmpty()) return bounds
    val step = if (metric == "RSRP") 10 else 5
    val lo = (Math.floorDiv(values.min() - step / 2, step) * step).coerceAtLeast(bounds.first)
    val hi = (-Math.floorDiv(-(values.max() + step / 2), step) * step).coerceAtMost(bounds.second)
    return Triple(lo, maxOf(hi, lo + step * 2), step)
}

/** The same frozen timeline is used in the sheet and the full-screen inspector. */
@Composable
internal fun SampleGraph(
    samples: List<SignalSample>, events: List<CellEvent>, selected: SignalSample,
    metric: String, minutes: Int, anchor: Long, fullScreen: Boolean,
    onMetric: (String) -> Unit, onMinutes: (Int) -> Unit,
    onSelect: (SignalSample) -> Unit, onScrubbing: (Boolean) -> Unit,
    onToggleFullScreen: () -> Unit,
    live: Boolean? = null,           // null: not a live source (replay); false: paused on a past sample
    onGoLive: () -> Unit = {},
) {
    val span = minOf(minutes * 60_000L, (samples.last().t - samples.first().t).coerceAtLeast(1_000L))
    val end = (anchor + span / 2).coerceIn(samples.first().t + span, maxOf(samples.last().t, samples.first().t + span))
    val range = (end - span)..end
    val time = SimpleDateFormat("HH:mm:ss", LocalConfiguration.current.locales[0]).format(Date(selected.t))
    val previous = stringResource(R.string.signal_previous_sample)
    val next = stringResource(R.string.signal_next_sample)
    val idx = samples.indexOf(selected)

    @Composable
    fun chart(m: String, scale: Triple<Int, Int, Int>, heightDp: Int, modifier: Modifier = Modifier, timeLabels: Boolean = true) {
        val hasNr = samples.any { it.t in range && nrPick(m)(it) != null }
        val description = stringResource(R.string.signal_inspect_chart, m, time)
        SignalChart(samples, events, listOfNotNull(
            Series("serving", Palette.rat(selected.rat), servingPick(m)),
            if (hasNr) Series("NR", Palette.nr, nrPick(m)) else null),
            yMin = scale.first, yMax = scale.second, yStep = scale.third,
            zones = emptyList(), range = range, heightDp = heightDp,
            cursorT = selected.t, pillsFor = 0, onTapSample = onSelect,
            scrubEnabled = true, onScrubbing = onScrubbing, timeLabels = timeLabels,
            modifier = modifier.semantics {
                contentDescription = description
                customActions = listOf(
                    CustomAccessibilityAction(previous) { samples.getOrNull(idx - 1)?.let(onSelect); idx > 0 },
                    CustomAccessibilityAction(next) { samples.getOrNull(idx + 1)?.let(onSelect); idx < samples.lastIndex })
            })
    }

    @Composable
    fun header(value: (@Composable () -> Unit)?) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(time, style = MaterialTheme.typography.titleLarge, fontFamily = Mono, color = Palette.text)
                Text("${selected.rat.label} · ${selected.band} · PCI ${selected.pci ?: "—"}",
                    style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            value?.invoke()
            when (live) {
                true -> Text(stringResource(R.string.signal_live), style = MaterialTheme.typography.labelMedium,
                    color = Palette.accent, modifier = Modifier.padding(start = 8.dp))
                false -> TextButton(onClick = onGoLive) { Text(stringResource(R.string.signal_go_live)) }
                null -> {}
            }
            IconButton(onClick = onToggleFullScreen) {
                Icon(if (fullScreen) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                    contentDescription = stringResource(if (fullScreen) R.string.signal_exit_fullscreen else R.string.signal_fullscreen))
            }
        }
    }

    @Composable
    fun windows() {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChartWindows.minutes.forEach { value ->
                FilterChip(selected = minutes == value, onClick = { onMinutes(value) },
                    modifier = Modifier.weight(1f), label = { Text(stringResource(R.string.signal_minutes, value)) })
            }
        }
    }

    @Composable
    fun hint() {
        Text(stringResource(if (live == false) R.string.signal_paused_hint else R.string.signal_scrub_hint),
            style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
    }

    if (fullScreen) {
        // A portrait screen is tall rather than wide, so one stretched graph only spread its lines
        // apart. Stacking all three metrics on the same time axis and cursor uses that height to
        // show how they moved together, which the sheet's one-at-a-time view cannot.
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            header(null)
            windows()
            METRICS.forEach { m ->
                val pick = servingPick(m)
                val nr = nrPick(m)
                val shown = samples.filter { it.t in range }
                val hasNr = shown.any { nr(it) != null }
                val values = shown.flatMap { listOfNotNull(pick(it), if (hasNr) nr(it) else null) }
                Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.surface)
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Text(m, style = MaterialTheme.typography.labelLarge, color = Palette.textDim)
                        Spacer(Modifier.weight(1f))
                        if (hasNr) {
                            Text("NR ", style = MaterialTheme.typography.labelSmall, color = Palette.nr)
                            Text(nr(selected)?.toString() ?: "—", fontFamily = Mono,
                                style = MaterialTheme.typography.titleMedium, color = metricColor(m, nr(selected)))
                            Spacer(Modifier.width(14.dp))
                        }
                        val v = pick(selected)
                        Text(v?.toString() ?: "—", fontFamily = Mono, fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.headlineSmall, color = metricColor(m, v))
                        Text(" ${unitOf(m)}", style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        chart(m, fittedScale(m, values), maxHeight.value.toInt().coerceAtLeast(60), timeLabels = m == METRICS.last())
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Legend(Palette.rat(selected.rat), stringResource(R.string.signal_serving))
                Legend(Palette.nr, "NR SCC")
                Spacer(Modifier.weight(1f))
            }
            hint()
        }
        return
    }

    val unit = unitOf(metric)
    val hasNr = samples.any { it.t in range && nrPick(metric)(it) != null }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        header {
            Text("${servingPick(metric)(selected) ?: "—"} $unit", style = MaterialTheme.typography.titleLarge,
                fontFamily = Mono, color = Palette.text)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            METRICS.forEach { name ->
                FilterChip(selected = metric == name, onClick = { onMetric(name) },
                    modifier = Modifier.weight(1f), label = { Text(name) })
            }
        }
        windows()
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(Palette.rat(selected.rat), stringResource(R.string.signal_serving))
            if (hasNr) Legend(Palette.nr, "NR · ${nrPick(metric)(selected) ?: "—"} $unit")
        }
        chart(metric, fullScale(metric), 190, Modifier.fillMaxWidth())
        hint()
    }
}
