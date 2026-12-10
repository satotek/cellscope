package dev.satotek.cellscope.ui.signal

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.replay.Track
import dev.satotek.cellscope.ui.LocalFabClearance
import dev.satotek.cellscope.ui.comm.RttChartPanel
import dev.satotek.cellscope.ui.comm.ThroughputChartPanel
import dev.satotek.cellscope.ui.components.ChartPanel
import dev.satotek.cellscope.ui.components.ChartWindows
import dev.satotek.cellscope.ui.components.EventRow
import dev.satotek.cellscope.ui.components.Legend
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.RatStrip
import dev.satotek.cellscope.ui.components.Series
import dev.satotek.cellscope.ui.components.SignalChart
import dev.satotek.cellscope.ui.components.Zone
import dev.satotek.cellscope.ui.components.nrStatusLabel
import dev.satotek.cellscope.ui.components.standbyDdsLabel
import dev.satotek.cellscope.ui.map.TrackPanel
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlin.math.abs

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SignalScreen(
    s: Snapshot,
    history: HistoryWindow = HistoryWindow.EMPTY,
    panels: List<String> = DEFAULT_STACKED_PANELS,
    onPanelsChange: (List<String>) -> Unit = {},
    initialCursorT: Long? = null,
    showGestureHint: Boolean = true,
    onGestureLearned: () -> Unit = {},
) {
    val h = history.samples
    val events = history.events
    var minutes by rememberSaveable { mutableIntStateOf(ChartWindows.DEFAULT_MINUTES) }
    // One cursor shared by every chart on the tab: the charts already stack on a common time axis,
    // so a tap reads all of them at that moment instead of opening a sheet that redraws one of
    // them over the rest. Kept as a time so it survives new samples arriving.
    var cursorT by rememberSaveable { mutableStateOf<Long?>(initialCursorT) }
    var detailsOpen by rememberSaveable { mutableStateOf(false) }
    var fullScreen by rememberSaveable { mutableStateOf(false) }
    val scrubbing = remember { mutableStateOf(false) }
    var eventsExpanded by rememberSaveable { mutableStateOf(false) }
    val windowMs = minutes * 60_000L
    // Right edge of a panned view; null follows the newest sample. Pinning an absolute time keeps
    // the view still while new samples keep arriving.
    var pinnedEnd by rememberSaveable(s.sim?.subId) {
        // A cursor handed in holds the view still, as one placed by a tap does.
        mutableStateOf(initialCursorT?.let { t -> h.lastOrNull()?.t?.let { newest -> if (t < newest - windowMs) (t + windowMs / 2).coerceAtMost(newest) else newest } })
    }
    // The gesture hint pushed the charts down on every visit; once a tap or pan shows the gestures
    // are known, it is retired for good.
    val usedGestures = cursorT != null || pinnedEnd != null
    // Decided once per visit: hiding the hint the moment a drag starts would shift the charts under
    // the finger, so it goes on the next visit instead.
    val hintThisVisit = remember { showGestureHint }
    LaunchedEffect(usedGestures, showGestureHint) { if (usedGestures && showGestureHint) onGestureLearned() }
    val latest = h.lastOrNull()?.t ?: 0L
    val viewEnd = pinnedEnd ?: latest
    val range = pinnedEnd?.let { (it - windowMs)..it }
    val vis = h.filter { it.t in (viewEnd - windowMs)..viewEnd }
    val cursor = cursorT?.let { t -> h.minByOrNull { abs(it.t - t) } }
    // Compose memoizes the callbacks handed to the cursor bar and sheets, so they may outlive this
    // composition. They read history and the cursor through state at call time, not as captured
    // values, or a second step would start again from the sample the callback was created with.
    val samplesNow by rememberUpdatedState(h)

    // Placing the cursor holds the view still, as pausing did in the sheet: a live window would
    // carry the chosen moment off the left edge while it is being read.
    fun place(t: Long) {
        val newest = samplesNow.lastOrNull()?.t ?: 0L
        val span = minutes * 60_000L
        val end = pinnedEnd ?: newest
        pinnedEnd = when {
            t < end - span -> (t + span / 2).coerceAtMost(newest)
            t > end -> t.coerceAtMost(newest)
            else -> end
        }
        cursorT = t
    }
    val onTap: (SignalSample) -> Unit = { place(it.t) }
    val onScrub: (Boolean) -> Unit = { scrubbing.value = it }
    fun step(by: Int) {
        val t = cursorT ?: return
        val samples = samplesNow
        val i = samples.indices.minByOrNull { abs(samples[it].t - t) } ?: return
        samples.getOrNull(i + by)?.let { place(it.t) }
    }
    fun clearCursor() {
        cursorT = null
        detailsOpen = false
        pinnedEnd = null
    }
    val pan = Modifier.timePan(h, windowMs, pinnedEnd, blocked = { scrubbing.value }, onPan = { end ->
        // A placed cursor holds the view still, so reaching the newest sample parks there instead
        // of resuming the live window that would slide the cursor away.
        pinnedEnd = end ?: if (cursorT != null) samplesNow.lastOrNull()?.t else null
    }, onZoom = { step ->
        val i = ChartWindows.minutes.indexOf(minutes) + step
        if (i in ChartWindows.minutes.indices) minutes = ChartWindows.minutes[i]
    })
    // The headline numbers belong to the cursor, or else to the right edge of what is on screen,
    // which is not "now" once panned.
    val last = cursor ?: vis.lastOrNull() ?: h.lastOrNull()
    val hasNr = vis.any { it.nrRsrp != null }
    val servingColor = Palette.rat(last?.rat ?: Rat.LTE)

    val thresholds = LocalSignalThresholds.current
    val zonesRsrp = listOf(Zone(thresholds.rsrpFair, Palette.poor.copy(alpha = 0.07f)), Zone(thresholds.rsrpGood, Palette.fair.copy(alpha = 0.06f)), Zone(-44, Palette.good.copy(alpha = 0.05f)))
    val zonesRsrq = listOf(Zone(thresholds.rsrqFair, Palette.poor.copy(alpha = 0.07f)), Zone(thresholds.rsrqGood, Palette.fair.copy(alpha = 0.06f)), Zone(0, Palette.good.copy(alpha = 0.05f)))
    val zonesSinr = listOf(Zone(thresholds.sinrFair, Palette.poor.copy(alpha = 0.07f)), Zone(thresholds.sinrGood, Palette.fair.copy(alpha = 0.06f)), Zone(40, Palette.good.copy(alpha = 0.05f)))

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            userScrollEnabled = !scrubbing.value,
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalFabClearance.current + if (cursor != null) CURSOR_BAR_SPACE else 0.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (s.sims.size >= 2) {
                item {
                    Column {
                        standbyDdsLabel(s)?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.sim_standby), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                        }
                    }
                }
            }
            item {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.tab_signal),
                            style = MaterialTheme.typography.headlineMedium,
                            color = Palette.text,
                            modifier = Modifier.weight(1f),
                        )
                        dev.satotek.cellscope.ui.components.CellFreshness(s.serving, s.sim?.isDds == false, compact = true, noService = s.network.noService)
                        if (h.isNotEmpty()) {
                            IconButton(onClick = { fullScreen = true }) {
                                Icon(Icons.Filled.OpenInFull, stringResource(R.string.signal_fullscreen), tint = Palette.textDim)
                            }
                        }
                    }
                    Text(
                        listOfNotNull(
                            s.sim?.label,
                            s.serving?.rat?.label,
                            s.serving?.bandLabel,
                            s.serving?.pci?.let { "PCI $it" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.titleSmall,
                        color = Palette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(nrStatusLabel(s.network.nrState), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                    Spacer(Modifier.height(10.dp))
                    // Expressive connected button group: the selected segment morphs into a pill.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                        ChartWindows.minutes.forEachIndexed { i, m ->
                            ToggleButton(
                                checked = minutes == m,
                                onCheckedChange = { minutes = m },
                                modifier = Modifier.weight(1f),
                                shapes = when (i) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    ChartWindows.minutes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                },
                            ) { Text(stringResource(R.string.signal_minutes, m), style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                    // Always present, live or not: a row that appeared and vanished with panning
                    // shifted every chart under the finger the moment a drag reached the newest sample.
                    if (latest > 0L) {
                        val fmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()) }
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = ButtonDefaults.MinHeight), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.signal_viewing, fmt.format(java.util.Date(viewEnd - windowMs)), fmt.format(java.util.Date(viewEnd))),
                                fontFamily = Numeric,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (pinnedEnd != null) Palette.accent else Palette.textDim,
                                modifier = Modifier.weight(1f),
                            )
                            if (pinnedEnd != null) {
                                TextButton(onClick = { clearCursor() }, contentPadding = ButtonDefaults.ExtraSmallContentPadding) {
                                    Text(stringResource(R.string.signal_go_live))
                                }
                            } else {
                                Text(stringResource(R.string.signal_live), style = MaterialTheme.typography.labelMedium, color = Palette.good, modifier = Modifier.padding(horizontal = 12.dp))
                            }
                        }
                    }
                    if (hintThisVisit) {
                        Text(stringResource(R.string.signal_pan_hint), fontSize = 11.sp, color = Palette.textDim, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            item {
                // RAT / CA strip with legend
                Column {
                    RatStrip(h, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).then(pan), windowMs = windowMs, range = range)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Legend(Palette.nr, "NR")
                        Legend(Palette.lte, "LTE")
                        Legend(Palette.wcdma, "3G")
                        Spacer(Modifier.width(6.dp))
                        Legend(Palette.accent, "CA")
                    }
                }
            }
            item {
                ChartPanel("RSRP", "dBm", last?.rsrp, Palette.rsrp(last?.rsrp), hasNr, last?.nrRsrp, servingColor = servingColor) {
                    val description = stringResource(R.string.signal_chart_description, "RSRP")
                    SignalChart(
                        h, events,
                        listOfNotNull(
                            Series("serving", servingColor) { it.rsrp },
                            if (hasNr) Series("NR SCC", Palette.nr) { it.nrRsrp } else null,
                        ),
                        -140, -60, 20, zonesRsrp, windowMs = windowMs, heightDp = 140, cursorT = cursor?.t, onTapSample = onTap,
                        range = range, modifier = pan.semantics { contentDescription = description },
                        scrubOnLongPress = true, onScrubbing = onScrub,
                    )
                }
            }
            item {
                ChartPanel("RSRQ", "dB", last?.rsrq, Palette.rsrq(last?.rsrq), hasNr, last?.nrRsrq, servingColor = servingColor) {
                    val description = stringResource(R.string.signal_chart_description, "RSRQ")
                    SignalChart(
                        h, events,
                        listOfNotNull(
                            Series("serving", servingColor) { it.rsrq },
                            if (hasNr) Series("NR SCC", Palette.nr) { it.nrRsrq } else null,
                        ),
                        -25, 0, 5, zonesRsrq, windowMs = windowMs, heightDp = 120, cursorT = cursor?.t, onTapSample = onTap,
                        range = range, modifier = pan.semantics { contentDescription = description },
                        scrubOnLongPress = true, onScrubbing = onScrub,
                    )
                }
            }
            item {
                ChartPanel("SINR", "dB", last?.sinr, Palette.sinr(last?.sinr), hasNr, last?.nrSinr, servingColor = servingColor) {
                    val description = stringResource(R.string.signal_chart_description, "SINR")
                    SignalChart(
                        h, events,
                        listOfNotNull(
                            Series("serving", servingColor) { it.sinr },
                            if (hasNr) Series("NR SCC", Palette.nr) { it.nrSinr } else null,
                        ),
                        -10, 30, 10, zonesSinr, windowMs = windowMs, heightDp = 120, cursorT = cursor?.t, onTapSample = onTap,
                        range = range, modifier = pan.semantics { contentDescription = description },
                        scrubOnLongPress = true, onScrubbing = onScrub,
                    )
                }
            }
            item {
                // Neighbour time-series: the 6 cells seen most often in the window, keyed by band/PCI.
                val keys = topNeighbours(vis, 6)
                val neighbours = vis.flatMap { it.neighbours }.associateBy { it.key }
                Panel {
                    Text(stringResource(R.string.signal_neighbours), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                        Legend(servingColor, stringResource(R.string.signal_serving))
                        keys.forEach { k -> Legend(neighbourColor(k), neighbours[k]?.let { "${it.band} · PCI ${it.pci ?: "—"}" } ?: k) }
                    }
                    if (keys.isEmpty()) {
                        Text(
                            stringResource(R.string.signal_neighbours_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    val description = stringResource(R.string.signal_chart_description, stringResource(R.string.signal_neighbours_short))
                    SignalChart(
                        h, events,
                        listOf(Series("serving", servingColor) { it.rsrp }) + keys.map { k ->
                            Series(k, neighbourColor(k)) { smp -> smp.neighbours.firstOrNull { it.key == k }?.rsrp }
                        },
                        -140, -60, 20, zonesRsrp, windowMs = windowMs, heightDp = 150, pillsFor = 1, cursorT = cursor?.t, onTapSample = onTap,
                        range = range, modifier = pan.semantics { contentDescription = description },
                        scrubOnLongPress = true, onScrubbing = onScrub,
                    )
                }
            }
            // Moved here from the old Traffic tab: they are time series like the radio charts and
            // read best against the same window.
            item { ThroughputChartPanel(h, events, windowMs, range = range, cursorT = cursor?.t, onTapSample = onTap, chartModifier = pan, at = cursor, scrubOnLongPress = true, onScrubbing = onScrub) }
            item { RttChartPanel(h, events, windowMs, range = range, cursorT = cursor?.t, onTapSample = onTap, chartModifier = pan, at = cursor, scrubOnLongPress = true, onScrubbing = onScrub) }
            item {
                // The same window as the charts above, so the map and the curves describe one stretch of time.
                val track = remember(vis) { Track.points(vis) }
                val following = pinnedEnd == null
                if (track.size >= 2) {
                    TrackPanel(
                        stringResource(R.string.signal_map),
                        track,
                        events.filter { it.t >= (vis.firstOrNull()?.t ?: 0L) },
                        cursor?.t,
                        onSelect = { place(it) },
                        resetKey = s.sim?.subId to minutes,
                        live = following,
                    )
                } else {
                    Panel {
                        Text(stringResource(R.string.signal_map), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                        Text(stringResource(R.string.signal_map_empty), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                    }
                }
            }
            // Cell changes: newest first, 5 rows by default so the tab doesn't grow without bound; expand on demand.
            val shown = if (eventsExpanded) events.asReversed().take(50) else events.asReversed().take(5)
            item {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.signal_changes, events.size), style = MaterialTheme.typography.labelSmall, color = Palette.textDim, modifier = Modifier.weight(1f))
                    if (events.size > 5) {
                        TextButton(onClick = { eventsExpanded = !eventsExpanded }, contentPadding = ButtonDefaults.ExtraSmallContentPadding) {
                            Text(if (eventsExpanded) stringResource(R.string.show_less) else stringResource(R.string.show_all))
                        }
                    }
                }
            }
            if (events.isEmpty()) item { Text("—", fontFamily = Numeric, color = Palette.textDim) }
            items(shown, key = { "${it.t}:${it.to.rat}:${it.to.band}:${it.to.pci}" }) { event ->
                TextButton(onClick = { place(event.t) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.animateItem().fillMaxWidth()) {
                    EventRow(event)
                }
            }
        }
        if (fullScreen && h.isNotEmpty()) {
            FullScreenDialog(onDismiss = { fullScreen = false }) {
                StackedCharts(
                    h, events, cursor, (viewEnd - windowMs)..viewEnd, minutes,
                    panels = panels, onPanelsChange = onPanelsChange,
                    onMinutes = { minutes = it }, onSelect = onTap, onScrubbing = onScrub,
                    onStep = if (cursor != null) ::step else null, onClose = { fullScreen = false },
                    live = pinnedEnd == null && cursor == null, onGoLive = ::clearCursor,
                )
            }
        }
        cursor?.let { smp ->
            CursorBar(
                smp,
                onStep = ::step,
                onDetails = { detailsOpen = true },
                onClose = ::clearCursor,
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 12.dp + LocalFabClearance.current),
            )
            if (detailsOpen) SampleDetailsSheet(smp, events, onStep = ::step, onDismiss = { detailsOpen = false })
        }
    }
}

private val CURSOR_BAR_SPACE = 72.dp

/**
 * Where the cursor is and what can be done with it, kept on screen while the charts scroll under
 * it: step a sample either way, open its numbers, or let go and follow the live edge again.
 */
@Composable
private fun CursorBar(smp: SignalSample, onStep: (Int) -> Unit, onDetails: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val time = java.text.SimpleDateFormat("HH:mm:ss", LocalConfiguration.current.locales[0]).format(java.util.Date(smp.t))
    Surface(
        modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Palette.surfaceHi,
        border = BorderStroke(1.dp, Palette.outline),
        shadowElevation = 8.dp,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(time, fontFamily = Numeric, style = MaterialTheme.typography.titleMedium, color = Palette.text)
                Text(
                    "${smp.rat.label} · ${smp.band} · PCI ${smp.pci ?: "—"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { onStep(-1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.signal_previous_sample), tint = Palette.text)
            }
            IconButton(onClick = { onStep(1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.signal_next_sample), tint = Palette.text)
            }
            TextButton(onClick = onDetails) { Text(stringResource(R.string.signal_details)) }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, stringResource(R.string.signal_clear_cursor), tint = Palette.textDim)
            }
        }
    }
}

/**
 * One finger dragged sideways moves the charts through the retained history; vertical drags stay
 * with the list. A pinch steps through the window presets. Taps are left to the chart underneath.
 */
private fun Modifier.timePan(
    samples: List<SignalSample>,
    windowMs: Long,
    pinnedEnd: Long?,
    blocked: () -> Boolean,
    onPan: (Long?) -> Unit,
    onZoom: (Int) -> Unit,
): Modifier = composed {
    val current = rememberUpdatedState(Triple(samples, windowMs, pinnedEnd))
    val pan = rememberUpdatedState(onPan)
    val zoom = rememberUpdatedState(onZoom)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var dragging = false
            var pinching = false
            var startSpan = 0f
            var lastX = down.position.x
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                // A long press has turned this gesture into a scrub, which the chart handles.
                if (blocked() && !dragging) break
                if (pressed.size >= 2) {
                    val span = (pressed[0].position - pressed[1].position).getDistance()
                    if (!pinching) {
                        pinching = true
                        startSpan = span
                    }
                    // One preset per gesture: the presets are far apart, so a continuous zoom would overshoot.
                    if (startSpan > 0f && (span / startSpan > 1.4f || span / startSpan < 0.7f)) {
                        zoom.value(if (span > startSpan) -1 else 1)
                        startSpan = -1f
                    }
                    pressed.forEach { it.consume() }
                    continue
                }
                if (pinching) continue
                val ch = pressed[0]
                if (!dragging) {
                    val dx = abs(ch.position.x - down.position.x)
                    val dy = abs(ch.position.y - down.position.y)
                    if (dx > viewConfiguration.touchSlop && dx > dy) {
                        dragging = true
                        lastX = ch.position.x
                    } else if (dy > viewConfiguration.touchSlop) {
                        break
                    }
                }
                if (dragging) {
                    val (h, w, end) = current.value
                    val latest = h.lastOrNull()?.t ?: break
                    val oldest = h.first().t
                    val dt = (-(ch.position.x - lastX) / size.width * w).toLong()
                    val next = ((end ?: latest) + dt).coerceIn(minOf(latest, oldest + w), latest)
                    // Dragging back to the newest sample resumes following it.
                    pan.value(if (next >= latest) null else next)
                    lastX = ch.position.x
                    ch.consume()
                }
            }
        }
    }
}
