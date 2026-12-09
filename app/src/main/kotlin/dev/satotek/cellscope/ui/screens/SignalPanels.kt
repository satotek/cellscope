package dev.satotek.cellscope.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import dev.satotek.cellscope.ui.components.ChartWindows
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.ccShort
import dev.satotek.cellscope.ui.components.EventRow
import dev.satotek.cellscope.ui.components.LevelBar
import dev.satotek.cellscope.ui.components.Metric
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.RatChip
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.ui.res.stringResource
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.components.fmtMbps
import dev.satotek.cellscope.ui.components.fmtMs

@Composable
internal fun Legend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
    }
}

@Composable
internal fun ChartPanel(
    title: String, unit: String, now: Int?, color: Color, hasNr: Boolean, nrNow: Int?,
    subtitle: String? = null, servingColor: Color = Palette.lte, chart: @Composable () -> Unit,
) {
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                if (subtitle != null) Text(subtitle, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.text)
                else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Legend(servingColor, stringResource(R.string.signal_serving)); if (hasNr) Legend(Palette.nr, "NR SCC") }
            }
            if (subtitle == null) {
                if (hasNr) { Metric("NR", fmt(nrNow), unit, Palette.nr); Spacer(Modifier.width(16.dp)) }
                Text(fmt(now), fontFamily = Mono, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, color = color)
                Text(" $unit", style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(top = 10.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        chart()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SampleSheet(samples: List<SignalSample>, events: List<CellEvent>, initialT: Long, onDismiss: () -> Unit,
                panels: List<String>, onPanelsChange: (List<String>) -> Unit,
                initialMetric: String = "RSRP", live: Boolean = false, liveEdgeMs: Long = 0L,
                pinned: Boolean = false) {
    // On the newest sample the sheet follows the live history. Anything older is inspected on a
    // frozen copy: a live window would slide under the finger and could roll the sample out.
    // A tap near the right edge rarely lands on the very last sample; the caller sizes this tolerance
    // to its chart window so it stays about a fingertip wide at any zoom.
    var following by remember(initialT) { mutableStateOf(live && (samples.lastOrNull()?.t ?: 0L) - initialT <= liveEdgeMs) }
    var frozen by remember(initialT) { mutableStateOf(samples.toList() to events.toList()) }
    val inspectedSamples = if (following) samples else frozen.first
    val inspectedEvents = if (following) events else frozen.second
    var pickedT by remember(initialT) { mutableLongStateOf(initialT) }
    val selectedT = if (following) inspectedSamples.lastOrNull()?.t ?: pickedT else pickedT
    val smp = inspectedSamples.minByOrNull { kotlin.math.abs(it.t - selectedT) } ?: return
    var scrubbing by remember { mutableStateOf(false) }
    var fullScreen by remember { mutableStateOf(false) }
    var metric by remember(initialT) { mutableStateOf(initialMetric) }
    var minutes by remember(initialT) { mutableIntStateOf(ChartWindows.DEFAULT_MINUTES) }
    var anchor by remember(initialT) { mutableLongStateOf(initialT) }
    fun pause() {
        if (!following) return
        frozen = samples.toList() to events.toList()
        pickedT = smp.t; anchor = smp.t; following = false
    }
    fun resumeIfNewest() {
        if (live && !scrubbing && pickedT == frozen.first.lastOrNull()?.t) following = true
    }
    val onSelect: (SignalSample) -> Unit = { pause(); pickedT = it.t; resumeIfNewest() }
    val onScrubbing: (Boolean) -> Unit = { active ->
        if (active) pause()
        scrubbing = active
        if (!active) resumeIfNewest()
    }
    val anchorT = if (following) smp.t else anchor
    if (fullScreen) {
        FullScreenDialog(onDismiss = { fullScreen = false }) {
            StackedCharts(inspectedSamples, inspectedEvents, smp, inspectRange(inspectedSamples, minutes, anchorT), minutes,
                panels = panels, onPanelsChange = onPanelsChange,
                onMinutes = { minutes = it; anchor = smp.t }, onSelect = onSelect, onScrubbing = onScrubbing,
                onStep = { by ->
                    val i = inspectedSamples.indexOf(smp)
                    inspectedSamples.getOrNull(i + by)?.let(onSelect)
                },
                onClose = { fullScreen = false },
                live = if (live) following else null, onGoLive = { following = true })
        }
    } else ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Dragging the sheet is how it gets dismissed, so it stays enabled even when pinned; the
        // pinned height only keeps the content from resizing the sheet while scrubbing.
        sheetGesturesEnabled = !scrubbing) {
        // Replay pins the sheet at the top: scrubbing selects samples with different neighbour
        // counts, and a content-sized sheet would move the chart under the finger as it resized.
        // The live sheet stays sized to its content so the chart behind remains in view; 92% is
        // only the cap there for a long neighbour list, which then scrolls on its own.
        val cap = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.92f).dp
        val frame = if (pinned) Modifier.fillMaxHeight(0.92f) else Modifier.heightIn(max = cap)
        Column(Modifier.fillMaxWidth().then(frame).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            SampleGraph(inspectedSamples, inspectedEvents, smp, metric, minutes, anchorT,
                onMetric = { metric = it }, onMinutes = { minutes = it; anchor = smp.t },
                onSelect = onSelect, onScrubbing = onScrubbing,
                onFullScreen = { fullScreen = true },
                live = if (live) following else null,
                onGoLive = { following = true })
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f, fill = pinned).verticalScroll(rememberScrollState())) {
                SampleDetails(smp, inspectedEvents)
            }
        }
    }
}

/**
 * What one sample holds beyond the charted lines: every metric, the cell changes around it and the
 * neighbours it heard. Shared by the inspector sheet and the Signal tab's cursor details.
 */
@Composable
internal fun SampleDetails(smp: SignalSample, inspectedEvents: List<CellEvent>) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Metric("RSRP", fmt(smp.rsrp), "dBm", Palette.rsrp(smp.rsrp), big = true)
            Metric("RSRQ", fmt(smp.rsrq), "dB", Palette.rsrq(smp.rsrq), big = true)
            Metric("SINR", fmt(smp.sinr), "dB", Palette.sinr(smp.sinr), big = true)
            Metric("RTT", smp.rttMs?.let { if (it < 0) "LOST" else it.toInt().toString() } ?: "—", "ms", big = true)
        }
        if (smp.nrRsrp != null) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Metric("NR SCC", "PCI ${fmt(smp.nrPci)}", color = Palette.nr)
                Metric("SS-RSRP", fmt(smp.nrRsrp), "dBm", Palette.rsrp(smp.nrRsrp))
                Metric("SS-RSRQ", fmt(smp.nrRsrq), "dB", Palette.rsrq(smp.nrRsrq))
                Metric("SS-SINR", fmt(smp.nrSinr), "dB", Palette.sinr(smp.nrSinr))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Metric("▼", fmtMbps(smp.rxBps), "Mbps", Palette.nr); Metric("▲", fmtMbps(smp.txBps), "Mbps", Palette.wcdma)
            Metric("CC", ccShort(smp.ccLte, smp.ccNr)); Metric(stringResource(R.string.signal_neighbours_short), smp.neighbours.size.toString())
        }
        val near = inspectedEvents.filter { kotlin.math.abs(it.t - smp.t) <= 30_000 }
        if (near.isNotEmpty()) {
            Spacer(Modifier.height(12.dp)); HorizontalDivider(color = Palette.outline); Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.signal_changes_near), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            near.forEach { EventRow(it) }
        }
        if (smp.neighbours.isNotEmpty()) {
            Spacer(Modifier.height(12.dp)); HorizontalDivider(color = Palette.outline); Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.signal_neighbours_short), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            smp.neighbours.sortedByDescending { it.rsrp ?: -999 }.forEach { nb ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    RatChip(nb.rat, nb.rat.name, filled = false); Spacer(Modifier.width(8.dp))
                    Text("${nb.band} PCI ${fmt(nb.pci)}", fontFamily = Mono, fontSize = 13.sp, color = Palette.rat(nb.rat), modifier = Modifier.width(120.dp))
                    LevelBar(nb.rsrp, -140, -44, Palette.rsrp(nb.rsrp), Modifier.weight(1f)); Spacer(Modifier.width(8.dp))
                    Text("${fmt(nb.rsrp)} · ${fmt(nb.rsrq)} · ${fmt(nb.sinr)}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.text)
                }
            }
        }
    }
}

/** The Signal tab's cursor details: its charts already show the lines, so this holds only the numbers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SampleDetailsSheet(smp: SignalSample, events: List<CellEvent>, onStep: (Int) -> Unit, onDismiss: () -> Unit) {
    val time = java.text.SimpleDateFormat("HH:mm:ss", androidx.compose.ui.platform.LocalConfiguration.current.locales[0]).format(java.util.Date(smp.t))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(time, style = MaterialTheme.typography.titleLarge, fontFamily = Mono, color = Palette.text)
                    Text("${smp.rat.label} · ${smp.band} · PCI ${smp.pci ?: "—"}", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                }
                androidx.compose.material3.IconButton(onClick = { onStep(-1) }) {
                    androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.signal_previous_sample))
                }
                androidx.compose.material3.IconButton(onClick = { onStep(1) }) {
                    androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.signal_next_sample))
                }
            }
            Spacer(Modifier.height(12.dp))
            SampleDetails(smp, events)
        }
    }
}
