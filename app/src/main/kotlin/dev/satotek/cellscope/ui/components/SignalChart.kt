package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.CellEventKind
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.replay.RECORDING_GAP_MS
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Whether [a] and [b], neighbours on a chart, are separate stretches of recording rather than one
 * line: the time between is unrecorded (Doze, the service stopped), and drawing across it would
 * invent readings. Thinned samples are far apart anyway, so those come with their known [pauses].
 */
private fun pausedBetween(a: Long, b: Long, pauses: List<LongRange>?): Boolean {
    if (b - a <= RECORDING_GAP_MS) return false
    if (pauses == null) return true
    val at = pauses.binarySearchBy(a) { it.first }.let { if (it < 0) -it - 1 else it }
    return at < pauses.size && pauses[at].last <= b
}

private const val DAY_MS = 24 * 3_600_000L

data class Series(val label: String, val color: Color, val pick: (SignalSample) -> Int?)

/** Background quality zones: everything below `upTo` is painted with `color`. Listed ascending. */
data class Zone(val upTo: Int, val color: Color)

/** The right margin holds the value pills; without any it would only be an empty strip. */
private fun chartRightPad(pillsFor: Int, seriesCount: Int) = if (minOf(pillsFor, seriesCount) > 0) 40.dp else 12.dp

/**
 * Time-based signal chart: fixed window (latest `windowMs`), y axis with labels,
 * quality zones, per-minute time ticks, and dashed markers on cell changes.
 */
@Composable
fun SignalChart(
    samples: List<SignalSample>,
    events: List<CellEvent>,
    series: List<Series>,
    yMin: Int,
    yMax: Int,
    yStep: Int,
    zones: List<Zone>,
    modifier: Modifier = Modifier,
    windowMs: Long = 5 * 60_000L,
    heightDp: Int = 190,
    yFormat: (Int) -> String = { it.toString() },
    pillsFor: Int = Int.MAX_VALUE, // how many leading series get a current-value pill
    cursorT: Long? = null, // draws a vertical cursor at this sample time
    onTapSample: ((SignalSample) -> Unit)? = null,
    range: LongRange? = null, // when set, x-axis is [start, end] and windowMs is ignored
    scrubEnabled: Boolean = false,
    onScrubbing: (Boolean) -> Unit = {},
    timeLabels: Boolean = true, // off for charts stacked over one that already labels the shared axis
    pauses: List<LongRange>? = null, // where recording stopped, for thinned samples; null reads it off the samples
    scrubOnLongPress: Boolean = false, // tap selects and a long press then drag scrubs, leaving plain drags to a parent pan
) {
    val tm = rememberTextMeasurer()
    val grid = Palette.outline
    val dim = Palette.textDim
    val hoColor = Palette.wcdma
    val axisStyle = TextStyle(fontFamily = Numeric, fontFeatureSettings = "tnum", fontSize = 9.sp, color = dim)
    val pillStyle = TextStyle(fontFamily = Numeric, fontFeatureSettings = "tnum", fontSize = 10.sp, color = Palette.bg)
    val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
    val timeFmtSec = SimpleDateFormat("HH:mm:ss", Locale.US)
    val dayFmt = SimpleDateFormat("M/d", Locale.US)

    val cursorColor = Palette.accent
    val gapLabel = stringResource(R.string.chart_gap)
    val gapFill = Palette.outline.copy(alpha = 0.35f)
    val selectSample = rememberUpdatedState(onTapSample)
    val scrubbing = rememberUpdatedState(onScrubbing)
    val haptic = LocalHapticFeedback.current
    // Read through state rather than keyed on: a live history changes every second, and restarting
    // the gesture detector on each sample would cut a scrub short under the finger.
    val geometry = rememberUpdatedState(Triple(samples, windowMs, range))
    val tapMod = if (onTapSample == null) {
        Modifier
    } else {
        Modifier.pointerInput(scrubEnabled, scrubOnLongPress) {
            fun select(x: Float) {
                val (samples, windowMs, range) = geometry.value
                val now = samples.lastOrNull()?.t ?: return
                val leftPad = 34.dp.toPx()
                val rightPad = chartRightPad(pillsFor, series.size).toPx()
                val w = (size.width - leftPad - rightPad).coerceAtLeast(1f)
                val t0 = range?.first ?: (now - windowMs)
                val span = range?.let { (it.last - it.first).coerceAtLeast(1) } ?: windowMs
                val t = t0 + (((x - leftPad) / w).coerceIn(0f, 1f) * span).toLong()
                val pool = samples.filter { it.t in t0..(t0 + span) }
                pool.minByOrNull { kotlin.math.abs(it.t - t) }?.let { selectSample.value?.invoke(it) }
            }
            if (scrubEnabled) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    scrubbing.value(true)
                    try {
                        select(down.position.x)
                        do {
                            val event = awaitPointerEvent()
                            event.changes.firstOrNull { it.id == down.id && it.pressed }?.let { select(it.position.x) }
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        scrubbing.value(false)
                    }
                }
            } else if (scrubOnLongPress) {
                // Undispatched so both detectors are listening before the first down is delivered; a
                // plain launch starts them after it and the first tap on a fresh chart is lost.
                coroutineScope {
                    launch(start = CoroutineStart.UNDISPATCHED) { detectTapGestures { select(it.x) } }
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                scrubbing.value(true)
                                select(it.x)
                            },
                            onDragEnd = { scrubbing.value(false) },
                            onDragCancel = { scrubbing.value(false) },
                        ) { change, _ ->
                            change.consume()
                            select(change.position.x)
                        }
                    }
                }
            } else {
                detectTapGestures { select(it.x) }
            }
        }
    }
    Canvas(modifier.fillMaxWidth().height(heightDp.dp).then(tapMod)) {
        val leftPad = 34.dp.toPx()
        val rightPad = chartRightPad(pillsFor, series.size).toPx()
        val bottomPad = (if (timeLabels) 16 else 6).dp.toPx()
        val topPad = 6.dp.toPx()
        val plot = Rect(leftPad, topPad, size.width - rightPad, size.height - bottomPad)
        val now = samples.lastOrNull()?.t ?: System.currentTimeMillis()
        val t0: Long
        val t1: Long
        val span: Long
        if (range != null) {
            t0 = range.first
            t1 = range.last
            span = (t1 - t0).coerceAtLeast(1)
        } else {
            t1 = now
            t0 = now - windowMs
            span = windowMs
        }
        fun x(t: Long) = plot.left + ((t - t0).toFloat() / span) * plot.width
        fun y(v: Float) = plot.bottom - ((v - yMin) / (yMax - yMin)).coerceIn(0f, 1f) * plot.height

        // quality zones
        var lower = yMin
        zones.forEach { z ->
            val top = y(z.upTo.toFloat())
            val bottom = y(lower.toFloat())
            drawRect(z.color, Offset(plot.left, top), Size(plot.width, bottom - top))
            lower = z.upTo
        }
        // horizontal grid + y labels
        var g = yMin
        while (g <= yMax) {
            val yy = y(g.toFloat())
            drawLine(grid, Offset(plot.left, yy), Offset(plot.right, yy), 1f)
            val txt = tm.measure(yFormat(g), axisStyle)
            drawText(txt, topLeft = Offset(plot.left - txt.size.width - 4.dp.toPx(), yy - txt.size.height / 2))
            g += yStep
        }
        // Keep time labels legible for both live and replay windows.
        val tickStep = listOf(1L, 5L, 15L, 30L, 60L, 120L, 300L, 900L, 1800L, 3600L, 7200L, 21600L, 43200L, 86400L, 172800L)
            .map { it * 1_000L }.firstOrNull { it >= span / 5 } ?: (span / 5).coerceAtLeast(1L)
        val tickFmt = if (tickStep < 60_000L) timeFmtSec else timeFmt
        // Local midnights, not UTC ones, once a day has only a few ticks.
        val zone = TimeZone.getDefault().getOffset(t0)
        var tick = ((t0 + zone) / tickStep + 1) * tickStep - zone
        while (tick <= t1) {
            val xx = x(tick)
            drawLine(grid, Offset(xx, plot.top), Offset(xx, plot.bottom), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
            if (timeLabels) {
                val midnight = (tick + zone) % DAY_MS == 0L
                val txt = tm.measure((if (span > DAY_MS && midnight) dayFmt else tickFmt).format(Date(tick)), axisStyle)
                drawText(txt, topLeft = Offset(xx - txt.size.width / 2, plot.bottom + 2.dp.toPx()))
            }
            tick += tickStep
        }
        // cell-change markers
        // A week has thousands. Without some room between them they would hide the lines they explain.
        var markedTo = Float.NEGATIVE_INFINITY
        var labelledTo = Float.NEGATIVE_INFINITY
        events.forEach { e ->
            if (e.t < t0 || e.t > t1) return@forEach
            val xx = x(e.t)
            if (xx - markedTo < 3.dp.toPx()) return@forEach
            markedTo = xx
            val col = if (e.kind == CellEventKind.HANDOVER) dim else hoColor
            drawLine(col, Offset(xx, plot.top), Offset(xx, plot.bottom), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
            if (xx < labelledTo) return@forEach
            val txt = tm.measure(e.to.band, TextStyle(fontFamily = Numeric, fontFeatureSettings = "tnum", fontSize = 8.sp, color = col))
            drawText(txt, topLeft = Offset(xx + 2.dp.toPx(), plot.top))
            labelledTo = xx + 2.dp.toPx() + txt.size.width
        }
        // cursor
        cursorT?.takeIf { it >= t0 && it <= t1 }?.let { ct ->
            val xx = x(ct)
            drawLine(cursorColor, Offset(xx, plot.top), Offset(xx, plot.bottom), 2.dp.toPx())
        }
        // series
        val visible = samples.filter { it.t >= t0 && it.t <= t1 }
        // Unrecorded stretches get a band of their own, so a flat line across them is not read as data.
        visible.zipWithNext().filter { (a, b) -> pausedBetween(a.t, b.t, pauses) }.forEach { (a, b) ->
            val left = x(a.t)
            val right = x(b.t)
            drawRect(gapFill, Offset(left, plot.top), Size(right - left, plot.height))
            val txt = tm.measure(gapLabel, axisStyle)
            if (txt.size.width + 4.dp.toPx() < right - left) {
                drawText(txt, topLeft = Offset((left + right - txt.size.width) / 2, plot.center.y - txt.size.height / 2))
            }
        }
        series.forEachIndexed { idx, s ->
            // Passive (standby-SIM) stretches go to a second, dashed path: same colour, visibly coarser data.
            val path = Path()
            val dashed = Path()
            val fill = Path()
            var pen = false
            var fillDropped = false
            var firstX = 0f
            var lastX = 0f
            var last: Int? = null
            var prev: Offset? = null
            var prevPassive = false
            var prevT = Long.MIN_VALUE
            var open: Path? = null
            visible.forEach { smp ->
                val v = s.pick(smp)
                val afterGap = prevT != Long.MIN_VALUE && pausedBetween(prevT, smp.t, pauses)
                prevT = smp.t
                if (afterGap && idx == 0 && !fill.isEmpty && !fillDropped) {
                    // Drop the fill to the axis at the last reading so the gap band stays clear.
                    fill.lineTo(lastX, plot.bottom)
                    fillDropped = true
                }
                if (afterGap) {
                    pen = false
                    prev = null
                    open = null
                }
                if (v == null) {
                    pen = false
                    prev = null
                    open = null
                    return@forEach
                }
                val p = Offset(x(smp.t), y(v.toFloat()))
                if (!pen) {
                    if (idx == 0 && fill.isEmpty) {
                        fill.moveTo(p.x, plot.bottom)
                        firstX = p.x
                    } else if (idx == 0 && fillDropped) {
                        fill.lineTo(p.x, plot.bottom)
                        fillDropped = false
                    }
                    if (idx == 0) fill.lineTo(p.x, p.y)
                    pen = true
                } else {
                    val from = prev!!
                    val target = if (smp.passive || prevPassive) dashed else path
                    // Continue the open run so the dash pattern flows across short 1 s segments.
                    if (open !== target) target.moveTo(from.x, from.y)
                    target.lineTo(p.x, p.y)
                    open = target
                    if (idx == 0) fill.lineTo(p.x, p.y)
                }
                prev = p
                prevPassive = smp.passive
                lastX = p.x
                last = v
            }
            if (idx == 0 && !fill.isEmpty) {
                fill.lineTo(lastX, plot.bottom)
                fill.close()
                drawPath(fill, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.25f), s.color.copy(alpha = 0f)), startY = plot.top, endY = plot.bottom))
            }
            drawPath(path, s.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (!dashed.isEmpty) {
                drawPath(
                    dashed,
                    s.color.copy(alpha = 0.7f),
                    style = Stroke(
                        1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                    ),
                )
            }
            // current-value pill at the right edge
            last?.let { v ->
                val yy = y(v.toFloat())
                drawCircle(s.color, 3.5.dp.toPx(), Offset(lastX, yy))
                if (idx >= pillsFor) return@let
                val txt = tm.measure(yFormat(v), pillStyle)
                val w = txt.size.width + 8.dp.toPx()
                val h = txt.size.height + 2.dp.toPx()
                val top = (yy - h / 2 + idx * (h + 2.dp.toPx())).coerceIn(plot.top, plot.bottom - h)
                drawRoundRect(s.color, Offset(plot.right + 4.dp.toPx(), top), Size(w, h), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                drawText(txt, topLeft = Offset(plot.right + 8.dp.toPx(), top + 1.dp.toPx()))
            }
        }
    }
}

/** Horizontal strip coloured by RAT / band per sample – a compact "what was I on" timeline. */
@Composable
fun RatStrip(samples: List<SignalSample>, modifier: Modifier = Modifier, windowMs: Long = 5 * 60_000L, range: LongRange? = null) {
    val colors = dev.satotek.cellscope.data.model.Rat.entries.associateWith { Palette.rat(it) }
    val track = Palette.outline
    val ca = Palette.accent
    // Two lanes: top = RAT (hue), bottom = carrier aggregation (opacity grows with the number of CCs).
    Canvas(modifier.fillMaxWidth().height(20.dp)) {
        val topH = size.height * 0.6f
        val gap = 2.dp.toPx()
        drawRect(track, Offset.Zero, Size(size.width, topH))
        drawRect(track, Offset(0f, topH + gap), Size(size.width, size.height - topH - gap))
        val now = samples.lastOrNull()?.t ?: return@Canvas
        val t0: Long
        val span: Long
        if (range != null) {
            t0 = range.first
            span = (range.last - range.first).coerceAtLeast(1)
        } else {
            t0 = now - windowMs
            span = windowMs
        }
        val t1 = t0 + span
        val vis = samples.filter { it.t >= t0 && it.t <= t1 }
        vis.forEachIndexed { i, s ->
            val x1 = ((s.t - t0).toFloat() / span) * size.width
            val x2 = if (i + 1 < vis.size) ((vis[i + 1].t - t0).toFloat() / span) * size.width else size.width
            val w = (x2 - x1).coerceAtLeast(1f)
            drawRect(colors.getValue(s.rat), Offset(x1, 0f), Size(w, topH))
            if (s.ccCount > 1) drawRect(ca.copy(alpha = (0.35f + 0.2f * (s.ccCount - 1)).coerceAtMost(1f)), Offset(x1, topH + gap), Size(w, size.height - topH - gap))
        }
    }
}
