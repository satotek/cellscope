package dev.satotek.cellscope.ui.comm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.PingStats
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.speed.SpeedErrorKind
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.satotek.cellscope.data.speed.SpeedPlan
import dev.satotek.cellscope.data.speed.SpeedKind
import dev.satotek.cellscope.data.speed.SpeedPhase
import dev.satotek.cellscope.data.speed.SpeedProgress
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.ui.components.ChartPanel
import dev.satotek.cellscope.ui.components.ChartWindows
import dev.satotek.cellscope.ui.components.Metric
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.Series
import dev.satotek.cellscope.ui.components.SignalChart
import dev.satotek.cellscope.ui.components.Zone
import dev.satotek.cellscope.ui.components.fmtMbps
import dev.satotek.cellscope.ui.components.fmtMs
import dev.satotek.cellscope.ui.components.standbyDdsLabel
import dev.satotek.cellscope.ui.more.SpeedHistoryPane
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The speed test with its result history. It lives under More: it is run now and then, while the
 * bottom bar is kept for screens that are watched continuously.
 */
@Composable
fun SpeedTestPane(vm: MainViewModel, s: Snapshot) {
    val progress by vm.speedState.collectAsStateWithLifecycle()
    val results by vm.speedResults.collectAsStateWithLifecycle()
    var history by rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(history) { history = false }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { history = !history }) {
                Text(stringResource(if (history) R.string.communication_live else R.string.communication_history))
            }
        }
        Box(Modifier.weight(1f)) {
            if (history) {
                SpeedHistoryPane(vm, results)
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        val dds = s.sims.firstOrNull { it.isDds }
                        Text(
                            stringResource(R.string.communication_source, dds?.label ?: "—"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.accent,
                        )
                    }
                    item {
                        val plan by vm.speedPlan.collectAsStateWithLifecycle()
                        SpeedTestCard(s, progress, plan, { vm.startSpeedTest(it) }, vm::cancelSpeedTest)
                    }
                    val running = progress?.let { it.phase != SpeedPhase.DONE && it.phase != SpeedPhase.ERROR } == true
                    val shown = progress?.result ?: results.firstOrNull()
                    if (!running && shown != null) {
                        item(key = "report-${shown.t}") {
                            val tm = remember(shown.t) { SimpleDateFormat("HH:mm", Locale.US).format(Date(shown.t)) }
                            SpeedReport(shown, stringResource(R.string.speed_result_at, tm), site = rememberSpeedSite(vm, shown))
                        }
                    }
                    item {
                        val liveHistory by vm.history.collectAsStateWithLifecycle()
                        LiveCard(s, liveHistory.lastSample)
                    }
                }
            }
        }
    }
}

/** Throughput over the chart window; the scale steps up so a 5 Mbps trickle is not a flat line. */
@Composable
fun ThroughputChartPanel(
    h: List<SignalSample>,
    events: List<CellEvent>,
    windowMs: Long,
    modifier: Modifier = Modifier,
    range: LongRange? = null,
    cursorT: Long? = null,
    onTapSample: ((SignalSample) -> Unit)? = null,
    chartModifier: Modifier = Modifier,
    at: SignalSample? = null,
    scrubOnLongPress: Boolean = false,
    onScrubbing: (Boolean) -> Unit = {},
) {
    val vis = visibleSamples(h, windowMs, range)
    val last = at ?: vis.lastOrNull() ?: h.lastOrNull()
    val maxMbps = (vis.maxOfOrNull { maxOf(it.rxBps ?: 0, it.txBps ?: 0) } ?: 0L) / 1_000_000.0
    val top = listOf(5, 10, 20, 50, 100, 200, 500, 1000, 2000).firstOrNull { it > maxMbps } ?: 4000
    ChartPanel(stringResource(R.string.stats_throughput), "Mbps", last?.rxBps?.let { (it / 1_000_000).toInt() }, Palette.text, false, null, modifier = modifier, subtitle = "▼ ${fmtMbps(last?.rxBps)}  ▲ ${fmtMbps(last?.txBps)} Mbps") {
        SignalChart(
            h, events,
            listOf(
                Series("rx", Palette.nr) { it.rxBps?.let { b -> (b / 100_000).toInt() } },
                Series("tx", Palette.wcdma) { it.txBps?.let { b -> (b / 100_000).toInt() } },
            ),
            0, top * 10, top * 10 / 5, emptyList(), windowMs = windowMs, heightDp = 140, yFormat = { (it / 10).toString() },
            cursorT = cursorT, onTapSample = onTapSample, range = range, modifier = chartModifier,
            scrubOnLongPress = scrubOnLongPress, onScrubbing = onScrubbing,
        )
    }
}

@Composable
fun RttChartPanel(
    h: List<SignalSample>,
    events: List<CellEvent>,
    windowMs: Long,
    modifier: Modifier = Modifier,
    range: LongRange? = null,
    cursorT: Long? = null,
    onTapSample: ((SignalSample) -> Unit)? = null,
    chartModifier: Modifier = Modifier,
    at: SignalSample? = null,
    scrubOnLongPress: Boolean = false,
    onScrubbing: (Boolean) -> Unit = {},
) {
    val vis = visibleSamples(h, windowMs, range)
    val rtts = vis.mapNotNull { it.rttMs }
    val ok = rtts.filter { it >= 0 }
    val st = PingStats(
        rtts.size,
        rtts.count { it < 0 },
        ok.minOrNull(),
        ok.average().takeIf { ok.isNotEmpty() },
        ok.maxOrNull(),
        jitter = if (ok.size > 1) ok.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average() else null,
    )
    val top = listOf(50, 100, 200, 500, 1000, 2000).firstOrNull { it > (st.max ?: 0.0) } ?: 5000
    val lastRtt = (at ?: vis.lastOrNull() ?: h.lastOrNull())?.rttMs
    Panel(modifier = modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ping_rtt), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                Text("min ${fmtMs(st.min)} · avg ${fmtMs(st.avg)} · max ${fmtMs(st.max)} · jitter ${fmtMs(st.jitter)} · loss ${String.format(Locale.US, "%.1f", st.lossPct)}%", fontFamily = Numeric, fontSize = 11.sp, color = Palette.text)
            }
            val c = Palette.rtt(lastRtt)
            Text(
                if (lastRtt == null) {
                    "—"
                } else if (lastRtt < 0) {
                    "LOST"
                } else {
                    lastRtt.toInt().toString()
                },
                fontFamily = Numeric,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineMedium,
                color = c,
            )
            Text(" ms", style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(6.dp))
        SignalChart(
            h, events, listOf(Series("rtt", Palette.nr) { it.rttMs?.takeIf { r -> r >= 0 }?.toInt() }),
            0, top, top / 5, listOf(Zone(SignalThresholds.RTT_GOOD_MS, Palette.good.copy(alpha = 0.05f)), Zone(SignalThresholds.RTT_FAIR_MS, Palette.fair.copy(alpha = 0.06f)), Zone(top, Palette.poor.copy(alpha = 0.07f))), windowMs = windowMs, heightDp = 140,
            cursorT = cursorT, onTapSample = onTapSample, range = range, modifier = chartModifier,
            scrubOnLongPress = scrubOnLongPress, onScrubbing = onScrubbing,
        )
    }
}

/** A panned chart shows [range]; otherwise the window ending at the newest sample. */
private fun visibleSamples(h: List<SignalSample>, windowMs: Long, range: LongRange?): List<SignalSample> =
    if (range != null) h.filter { it.t in range } else h.filter { it.t >= (h.lastOrNull()?.t ?: 0L) - windowMs }

// Live traffic and the speed test sit in separate cards: during an upload phase the live ▼ drops
// to ACK traffic, which reads as a broken download result when both share one card.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SpeedTestCard(
    s: Snapshot,
    speedProgress: SpeedProgress?,
    plan: SpeedPlan,
    onStartSpeedTest: (SpeedPlan) -> Unit,
    onCancelSpeedTest: () -> Unit,
) {
    Panel(title = stringResource(R.string.speed_test)) {
        Text(stringResource(R.string.speed_scope), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        Text(speedPlanLine(plan), style = MaterialTheme.typography.bodySmall, color = Palette.text)
        Spacer(Modifier.height(12.dp))
        SpeedBlock(
            speedProgress,
            plan,
            onStartSpeedTest,
            onCancelSpeedTest,
            ddsNote = standbyDdsLabel(s)?.let { stringResource(R.string.sim_speed_on_dds, it) },
        )
    }
}

@Composable
private fun LiveCard(s: Snapshot, last: SignalSample?) {
    Panel(title = stringResource(R.string.communication_live)) {
        Text(stringResource(R.string.communication_scope), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        standbyDdsLabel(s)?.let { dds ->
            Text(stringResource(R.string.sim_metrics_on_dds, dds), style = MaterialTheme.typography.bodySmall, color = Palette.accent)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Metric("▼ Mbps", last?.rxBps?.let { String.format(java.util.Locale.US, "%.1f", it / 1e6) } ?: "—", color = Palette.nr)
            Metric("▲ Mbps", last?.txBps?.let { String.format(java.util.Locale.US, "%.1f", it / 1e6) } ?: "—", color = Palette.wcdma)
            val rtt = last?.rttMs
            Metric(
                "RTT",
                when {
                    rtt == null -> "—"
                    rtt < 0 -> "LOST"
                    else -> rtt.toInt().toString()
                },
                unit = "ms",
                color = Palette.rtt(rtt, missing = Palette.text),
            )
        }
    }
}

/** Failure text for a speed test; the data layer only reports the reason. */
@Composable
private fun SpeedProgress.speedErrorText(): String = when (errorKind) {
    SpeedErrorKind.DNS -> stringResource(R.string.speed_err_dns)
    SpeedErrorKind.TIMEOUT -> "timeout"
    SpeedErrorKind.CONNECT -> "connect"
    SpeedErrorKind.OTHER -> errorDetail ?: "—"
    null -> "—"
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColumnScope.SpeedBlock(
    progress: SpeedProgress?,
    defaultPlan: SpeedPlan,
    onStart: (SpeedPlan) -> Unit,
    onCancel: () -> Unit,
    ddsNote: String? = null,
) {
    var confirm by remember { mutableStateOf(false) }
    // A change here is for this one test; the saved defaults stay as they are.
    var choice by remember(confirm, defaultPlan) { mutableStateOf(defaultPlan) }
    val running = progress != null && progress.phase != SpeedPhase.DONE && progress.phase != SpeedPhase.ERROR
    if (ddsNote != null) {
        Text(ddsNote, style = MaterialTheme.typography.bodySmall, color = Palette.accent, modifier = Modifier.padding(bottom = 8.dp))
    }
    if (progress != null && running) {
        // The running test fills the result's own layout, so nothing moves when it finishes.
        val current = if (progress.elapsedMs >= 2_000L) progress.avgMbps ?: progress.mbps else progress.mbps
        val dl = when (progress.phase) {
            SpeedPhase.DOWNLOAD -> current
            SpeedPhase.UPLOAD -> progress.downloadMbps
            else -> null
        }
        val ul = current.takeIf { progress.phase == SpeedPhase.UPLOAD }
        SpeedSteps(progress.phase)
        Spacer(Modifier.height(12.dp))
        SpeedFigures(
            dl, ul, progress.live, activePhase = progress.phase,
            showDownload = progress.kind != SpeedKind.LATENCY,
            showUpload = progress.kind == SpeedKind.FULL,
        )
        Spacer(Modifier.height(8.dp))
        if (progress.phase == SpeedPhase.LOCATE) {
            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        } else {
            val frac = (progress.elapsedMs.toFloat() / progress.phaseMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            LinearWavyProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
        }
        progress.server?.let { Text(it, fontFamily = Numeric, fontSize = 11.sp, color = Palette.textDim, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onCancel, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.cancel)) }
    } else {
        FilledTonalButton(onClick = { confirm = true }, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ExtraSmallContentPadding) {
            Icon(Icons.Outlined.Speed, null, Modifier.height(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.speed_test))
        }
        if (progress?.phase == SpeedPhase.ERROR) {
            Text(progress.speedErrorText(), fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.poor, modifier = Modifier.padding(top = 6.dp))
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.speed_confirm_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(speedPlanDataNote(choice) + if (ddsNote != null) "\n\n$ddsNote" else "")
                    Spacer(Modifier.height(16.dp))
                    SpeedPlanPicker(choice) { choice = it }
                }
            },
            confirmButton = {
                Button(onClick = {
                    confirm = false
                    onStart(choice)
                }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.speed_test)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
