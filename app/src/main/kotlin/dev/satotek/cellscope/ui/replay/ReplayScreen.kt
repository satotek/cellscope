package dev.satotek.cellscope.ui.replay

import android.util.Log
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEach
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.replay.PingCounter
import dev.satotek.cellscope.data.replay.ReplayData
import dev.satotek.cellscope.ui.components.ChartPanel
import dev.satotek.cellscope.ui.components.ChartWindows
import dev.satotek.cellscope.ui.components.EventRow
import dev.satotek.cellscope.ui.components.Legend
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.RatStrip
import dev.satotek.cellscope.ui.components.Series
import dev.satotek.cellscope.ui.components.SignalChart
import dev.satotek.cellscope.ui.components.Zone
import dev.satotek.cellscope.ui.components.durationText
import dev.satotek.cellscope.ui.components.fmtMbps
import dev.satotek.cellscope.ui.components.fmtMs
import dev.satotek.cellscope.ui.map.TrackPanel
import dev.satotek.cellscope.ui.signal.DEFAULT_STACKED_PANELS
import dev.satotek.cellscope.ui.signal.SampleSheet
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReplayScreen(
    sessionId: Long,
    panels: List<String>,
    onPanelsChange: (List<String>) -> Unit,
    load: suspend (sessionId: Long, within: LongRange?) -> ReplayData,
) {
    var data by remember(sessionId) { mutableStateOf<ReplayData?>(null) }
    var error by remember(sessionId) { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.replay_failed)
    LaunchedEffect(sessionId) {
        data = null
        error = null
        runCatching { load(sessionId, null) }
            .onSuccess { data = it }
            .onFailure { error = it.message ?: failed }
    }
    when {
        error != null -> Text(error!!, fontFamily = Numeric, color = Palette.poor, modifier = Modifier.padding(16.dp))
        data == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        else -> ReplayBody(data!!, panels, onPanelsChange) { load(sessionId, it) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReplayScreen(
    data: ReplayData,
    panels: List<String> = DEFAULT_STACKED_PANELS,
    onPanelsChange: (List<String>) -> Unit = {},
) {
    ReplayBody(data, panels, onPanelsChange) { data }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReplayBody(
    data: ReplayData,
    panels: List<String>,
    onPanelsChange: (List<String>) -> Unit,
    loadPart: suspend (LongRange) -> ReplayData,
) {
    val track = data.track
    val events = data.events
    val dataStart = data.samples.firstOrNull()?.t ?: 0L
    val dataEnd = data.samples.lastOrNull()?.t ?: 0L
    val viewStart = remember { mutableLongStateOf(dataStart) }
    val viewEnd = remember { mutableLongStateOf(if (dataEnd > dataStart) dataEnd else dataStart + 10_000L) }
    LaunchedEffect(dataStart, dataEnd) {
        viewStart.longValue = dataStart
        viewEnd.longValue = if (dataEnd > dataStart) dataEnd else dataStart + 10_000L
    }
    val vs = viewStart.longValue
    val ve = viewEnd.longValue
    val range = vs..ve
    // A long session arrives thinned. Zooming in loads what is in view once the fingers rest.
    var closer by remember(data) { mutableStateOf<ReplayData?>(null) }
    if (data.thinned != null) {
        LaunchedEffect(data, vs, ve) {
            if (vs <= dataStart && ve >= dataEnd) {
                closer = null
                return@LaunchedEffect
            }
            delay(PART_LOAD_DELAY_MS)
            loadOrNull { loadPart(vs..ve) }?.let { closer = it }
        }
    }
    val h = remember(data, closer) { data.samplesWith(closer) }
    val pauses = data.thinned?.pauses
    var selectedT by remember { mutableStateOf<Long?>(null) }
    var selectedMetric by remember { mutableStateOf("RSRP") }
    val onTap: (SignalSample) -> Unit = { selectedT = it.t }
    val vis = h.filter { it.t in range }
    val last = h.lastOrNull()
    val hasNr = vis.any { it.nrRsrp != null }
    val servingColor = Palette.rat(last?.rat ?: Rat.LTE)
    val fmtT = remember(dataStart, dataEnd) {
        SimpleDateFormat(if (dataEnd - dataStart > 24 * 3_600_000L) "M/d HH:mm:ss" else "HH:mm:ss", Locale.getDefault())
    }
    val spanMin = 10_000L
    val spanMax = (dataEnd - dataStart).coerceAtLeast(spanMin)

    val thresholds = LocalSignalThresholds.current
    val zonesRsrp = listOf(Zone(thresholds.rsrpFair, Palette.poor.copy(alpha = 0.07f)), Zone(thresholds.rsrpGood, Palette.fair.copy(alpha = 0.06f)), Zone(-44, Palette.good.copy(alpha = 0.05f)))
    val zonesRsrq = listOf(Zone(thresholds.rsrqFair, Palette.poor.copy(alpha = 0.07f)), Zone(thresholds.rsrqGood, Palette.fair.copy(alpha = 0.06f)), Zone(0, Palette.good.copy(alpha = 0.05f)))
    val zonesSinr = listOf(Zone(thresholds.sinrFair, Palette.poor.copy(alpha = 0.07f)), Zone(thresholds.sinrGood, Palette.fair.copy(alpha = 0.06f)), Zone(40, Palette.good.copy(alpha = 0.05f)))

    fun clampView(start: Long, end: Long) {
        var w = (end - start).coerceIn(spanMin, spanMax)
        var s = start
        var e = s + w
        if (s < dataStart) {
            s = dataStart
            e = s + w
        }
        if (e > dataEnd) {
            e = dataEnd
            s = (e - w).coerceAtLeast(dataStart)
            w = e - s
        }
        viewStart.longValue = s
        viewEnd.longValue = e.coerceAtLeast(s + 1)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            // The file name is already the sub-screen title; this row is the data summary + current view.
            val zoomed = vs > dataStart || ve < dataEnd
            // Sized for the "All" button even when it is absent, so a pinch that zooms in does not
            // nudge the charts below while the fingers are still on them.
            Row(Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MinHeight), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (h.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.replay_meta,
                                pluralStringResource(R.plurals.session_samples_count, data.sampleCount, data.sampleCount),
                                pluralStringResource(R.plurals.replay_cell_changes, events.size, events.size),
                                fmtT.format(Date(dataStart)),
                                fmtT.format(Date(dataEnd)),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                        )
                    }
                    Text(
                        if (zoomed) "${fmtT.format(Date(vs))} – ${fmtT.format(Date(ve))} · ${durationText(ve - vs)}" else durationText(dataEnd - dataStart),
                        fontFamily = Numeric,
                        fontSize = 13.sp,
                        color = if (zoomed) Palette.accent else Palette.text,
                    )
                }
                if (zoomed) {
                    TextButton(onClick = { clampView(dataStart, dataEnd) }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.replay_all), fontFamily = Numeric)
                    }
                }
            }
        }
        if (track.size >= 2) {
            item {
                TrackPanel(stringResource(R.string.replay_map), track, events, selectedT, onSelect = { selectedT = it })
            }
        }
        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(dataStart, dataEnd, spanMax) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val slop = viewConfiguration.touchSlop
                            var dragging = false
                            var zooming = false
                            var lastCentroid = down.position
                            var lastSpan = 0f
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    var sx = 0f
                                    var sy = 0f
                                    pressed.fastForEach {
                                        sx += it.position.x
                                        sy += it.position.y
                                    }
                                    val c = Offset(sx / pressed.size, sy / pressed.size)
                                    val span = (pressed[0].position - pressed[1].position).getDistance().coerceAtLeast(1f)
                                    if (!zooming) {
                                        zooming = true
                                        dragging = true
                                        lastCentroid = c
                                        lastSpan = span
                                    } else {
                                        val zoom = (span / lastSpan).coerceIn(0.5f, 2f)
                                        val wpx = size.width.toFloat().coerceAtLeast(1f)
                                        val frac = (c.x / wpx).coerceIn(0f, 1f)
                                        val curS = viewStart.longValue
                                        val curE = viewEnd.longValue
                                        val w = (curE - curS).coerceAtLeast(1)
                                        val anchor = curS + (w * frac).toLong()
                                        val newW = (w / zoom).toLong().coerceIn(spanMin, spanMax)
                                        clampView(anchor - (newW * frac).toLong(), anchor - (newW * frac).toLong() + newW)
                                        lastCentroid = c
                                        lastSpan = span
                                    }
                                    pressed.fastForEach { it.consume() }
                                } else {
                                    val ch = pressed[0]
                                    val total = hypot(
                                        (ch.position.x - down.position.x).toDouble(),
                                        (ch.position.y - down.position.y).toDouble(),
                                    ).toFloat()
                                    if (!dragging && !zooming) {
                                        if (total > slop) {
                                            val dx = abs(ch.position.x - down.position.x)
                                            val dy = abs(ch.position.y - down.position.y)
                                            if (dx > dy) {
                                                dragging = true
                                                lastCentroid = ch.position
                                            } else {
                                                break
                                            }
                                        }
                                    }
                                    if (dragging && !zooming) {
                                        val wpx = size.width.toFloat().coerceAtLeast(1f)
                                        val w = (viewEnd.longValue - viewStart.longValue).coerceAtLeast(1)
                                        val dt = (-(ch.position.x - lastCentroid.x) / wpx * w).toLong()
                                        clampView(viewStart.longValue + dt, viewEnd.longValue + dt)
                                        lastCentroid = ch.position
                                        ch.consume()
                                    }
                                }
                            }
                        }
                    },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        RatStrip(h, range = range, modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)))
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Legend(Palette.nr, "NR")
                            Legend(Palette.lte, "LTE")
                            Legend(Palette.wcdma, "3G")
                            Spacer(Modifier.width(6.dp))
                            Legend(Palette.accent, "CA")
                        }
                    }
                    ChartPanel("RSRP", "dBm", last?.rsrp, Palette.rsrp(last?.rsrp), hasNr, last?.nrRsrp, servingColor = servingColor) {
                        SignalChart(
                            h, events,
                            listOfNotNull(
                                Series("serving", servingColor) { it.rsrp },
                                if (hasNr) Series("NR SCC", Palette.nr) { it.nrRsrp } else null,
                            ),
                            -140, -60, 20, zonesRsrp, cursorT = selectedT, onTapSample = {
                                selectedMetric = "RSRP"
                                onTap(it)
                            }, range = range, pauses = pauses,
                        )
                    }
                    ChartPanel("RSRQ", "dB", last?.rsrq, Palette.rsrq(last?.rsrq), hasNr, last?.nrRsrq, servingColor = servingColor) {
                        SignalChart(
                            h, events,
                            listOfNotNull(
                                Series("serving", servingColor) { it.rsrq },
                                if (hasNr) Series("NR SCC", Palette.nr) { it.nrRsrq } else null,
                            ),
                            -25, 0, 5, zonesRsrq, heightDp = 150, cursorT = selectedT, onTapSample = {
                                selectedMetric = "RSRQ"
                                onTap(it)
                            }, range = range, pauses = pauses,
                        )
                    }
                    ChartPanel("SINR", "dB", last?.sinr, Palette.sinr(last?.sinr), hasNr, last?.nrSinr, servingColor = servingColor) {
                        SignalChart(
                            h, events,
                            listOfNotNull(
                                Series("serving", servingColor) { it.sinr },
                                if (hasNr) Series("NR SCC", Palette.nr) { it.nrSinr } else null,
                            ),
                            -10, 30, 10, zonesSinr, heightDp = 150, cursorT = selectedT, onTapSample = {
                                selectedMetric = "SINR"
                                onTap(it)
                            }, range = range, pauses = pauses,
                        )
                    }
                    run {
                        val maxMbps = (vis.maxOfOrNull { maxOf(it.rxBps ?: 0, it.txBps ?: 0) } ?: 0L) / 1_000_000.0
                        val top = listOf(5, 10, 20, 50, 100, 200, 500, 1000, 2000).firstOrNull { it > maxMbps } ?: 4000
                        ChartPanel(stringResource(R.string.stats_throughput), "Mbps", last?.rxBps?.let { (it / 1_000_000).toInt() }, Palette.text, false, null, subtitle = "▼ ${fmtMbps(last?.rxBps)}  ▲ ${fmtMbps(last?.txBps)} Mbps") {
                            SignalChart(
                                h, events,
                                listOf(
                                    Series("rx", Palette.nr) { it.rxBps?.let { b -> (b / 100_000).toInt() } },
                                    Series("tx", Palette.wcdma) { it.txBps?.let { b -> (b / 100_000).toInt() } },
                                ),
                                0, top * 10, top * 10 / 5, emptyList(), heightDp = 140, yFormat = { (it / 10).toString() }, cursorT = selectedT, onTapSample = {
                                    selectedMetric = "SPEED"
                                    onTap(it)
                                }, range = range, pauses = pauses,
                            )
                        }
                    }
                    run {
                        val counts = HashMap<String, Int>()
                        vis.forEach { smp -> smp.neighbours.forEach { nb -> if (nb.rsrp != null) counts[nb.key] = (counts[nb.key] ?: 0) + 1 } }
                        val keys = counts.entries.sortedByDescending { it.value }.take(6).map { it.key }
                        val palette = listOf(Palette.wcdma, Color(0xFFB39DFF), Color(0xFFFF8AD8), Color(0xFF6EE7F0), Color(0xFFFFA36E), Color(0xFFC7F464))
                        Panel {
                            Text(stringResource(R.string.signal_neighbours), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                                Legend(servingColor, stringResource(R.string.signal_serving))
                                keys.forEachIndexed { i, k -> Legend(palette[i], k) }
                            }
                            Spacer(Modifier.height(6.dp))
                            SignalChart(
                                h, events,
                                listOf(Series("serving", servingColor) { it.rsrp }) + keys.mapIndexed { i, k ->
                                    Series(k, palette[i]) { smp -> smp.neighbours.firstOrNull { it.key == k }?.rsrp }
                                },
                                -140, -60, 20, zonesRsrp, heightDp = 200, pillsFor = 1, cursorT = selectedT, onTapSample = onTap, range = range, pauses = pauses,
                            )
                        }
                    }
                    run {
                        val part = closer ?: data
                        val st = part.thinned?.ping ?: remember(vis) { PingCounter().apply { vis.forEach { add(it.rttMs) } }.stats() }
                        val top = listOf(50, 100, 200, 500, 1000, 2000).firstOrNull { it > (st.max ?: 0.0) } ?: 5000
                        val lastRtt = last?.rttMs
                        Panel {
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
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = c,
                                )
                                Text(" ms", style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(top = 10.dp))
                            }
                            Spacer(Modifier.height(6.dp))
                            SignalChart(
                                h, events, listOf(Series("rtt", Palette.nr) { it.rttMs?.takeIf { r -> r >= 0 }?.toInt() }),
                                0, top, top / 5, listOf(Zone(SignalThresholds.RTT_GOOD_MS, Palette.good.copy(alpha = 0.05f)), Zone(SignalThresholds.RTT_FAIR_MS, Palette.fair.copy(alpha = 0.06f)), Zone(top, Palette.poor.copy(alpha = 0.07f))), heightDp = 140, cursorT = selectedT, onTapSample = {
                                    selectedMetric = "RTT"
                                    onTap(it)
                                }, range = range, pauses = pauses,
                            )
                        }
                    }
                }
            }
        }
        item { Text(stringResource(R.string.signal_changes, events.size), style = MaterialTheme.typography.labelSmall, color = Palette.textDim, modifier = Modifier.padding(top = 4.dp)) }
        if (events.isEmpty()) item { Text("—", fontFamily = Numeric, color = Palette.textDim) }
        items(events.asReversed().take(30)) { EventRow(it) }
    }
    selectedT?.let { t ->
        // The sheet steps from sample to sample, so it needs all of them around the one picked.
        val around by produceState(data.takeIf { it.thinned == null }, data, t) {
            if (data.thinned != null) value = loadOrNull { loadPart(t - SHEET_REACH_MS..t + SHEET_REACH_MS) }
        }
        around?.takeIf { it.samples.isNotEmpty() }?.let { shown ->
            SampleSheet(
                shown.samples,
                shown.events,
                t,
                onDismiss = { selectedT = null },
                panels = panels,
                onPanelsChange = onPanelsChange,
                initialMetric = selectedMetric,
                pinned = true,
            )
        }
    }
}

/** A part that cannot be read leaves the coarser one on screen. */
private suspend fun loadOrNull(load: suspend () -> ReplayData): ReplayData? = try {
    load()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w("CellScope:replay", "part of the session not loaded", e)
    null
}

/** Long enough that a pinch does not start a load on every frame. */
private const val PART_LOAD_DELAY_MS = 200L

/** Half of the widest window the sheet offers. */
private val SHEET_REACH_MS = ChartWindows.minutes.last() * 30_000L
