package dev.satotek.cellscope.ui.comm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.speed.CellMark
import dev.satotek.cellscope.data.speed.PhaseTrace
import dev.satotek.cellscope.data.speed.QualityGrade
import dev.satotek.cellscope.data.speed.SpeedDetail
import dev.satotek.cellscope.data.speed.SpeedPhase
import dev.satotek.cellscope.data.speed.SpeedPlan
import dev.satotek.cellscope.data.speed.SpeedQuality
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.util.Locale

/** The full result: rates with their traces, latency, its spread, what the link suits, and the radio. */
@Composable
fun SpeedReport(
    r: SpeedResult,
    title: String,
    modifier: Modifier = Modifier,
    extraRoute: List<Pair<String, String>> = emptyList(),
    site: SiteSummary? = null,
) {
    val d = r.detail
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(title = title) {
            SpeedFigures(
                r.dlMbps, r.ulMbps, d, activePhase = null, fallbackIdleMs = r.minRttMs,
                showDownload = r.measuredDownload, showUpload = r.measuredUpload,
            )
            if (d == null) {
                Text(
                    stringResource(R.string.speed_no_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        if (d != null && d.idleRttMs.isNotEmpty()) LatencySpreadPanel(d)
        QualityPanel(SpeedQuality.of(r))
        SpeedPlacePanel(r, site)
        RadioPanel(r, extraRoute)
    }
}

/**
 * Download, upload, and latency the way they read best: each rate over its own trace, then the
 * three latency figures with how load moved them. The running test fills the same layout in
 * place, so the screen does not jump when it finishes.
 */
@Composable
fun ColumnScope.SpeedFigures(
    dl: Double?,
    ul: Double?,
    d: SpeedDetail?,
    activePhase: SpeedPhase?,
    fallbackIdleMs: Double? = null,
    showDownload: Boolean = true,
    showUpload: Boolean = true,
) {
    val dlColor = Palette.nr
    val ulColor = Palette.wcdma
    if (showDownload) {
        RateBlock(stringResource(R.string.speed_download), dl, d?.download, dlColor, d?.cells.orEmpty(), activePhase == SpeedPhase.DOWNLOAD)
        Spacer(Modifier.height(16.dp))
    }
    if (showUpload) {
        RateBlock(stringResource(R.string.speed_upload), ul, d?.upload, ulColor, d?.cells.orEmpty(), activePhase == SpeedPhase.UPLOAD)
        Spacer(Modifier.height(18.dp))
    }
    Row(Modifier.fillMaxWidth()) {
        FigureWithLoad(stringResource(R.string.speed_latency), d?.idleMs ?: fallbackIdleMs, d?.downloadLoadedMs, d?.uploadLoadedMs, "ms", dlColor, ulColor, Modifier.weight(1f), rtt = true)
        FigureWithLoad(stringResource(R.string.speed_jitter), d?.idleJitterMs, d?.downloadJitterMs, d?.uploadJitterMs, "ms", dlColor, ulColor, Modifier.weight(1f))
        // Only the download's sender reports retransmits, so without one the figure cannot exist.
        if (showDownload) {
            FigureWithLoad(stringResource(R.string.speed_retrans), d?.retransPct, null, null, "%", dlColor, ulColor, Modifier.weight(1f), decimals = 2)
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RateBlock(label: String, mbps: Double?, trace: PhaseTrace?, color: Color, cells: List<CellMark>, active: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (active) Palette.text else Palette.textDim,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
    Row(verticalAlignment = Alignment.Bottom) {
        Text(mbps?.let(::fmtRate) ?: "—", fontFamily = Numeric, fontWeight = FontWeight.SemiBold, fontSize = 44.sp, color = Palette.text)
        Text(" Mbps", style = MaterialTheme.typography.bodyLarge, color = Palette.textDim, modifier = Modifier.padding(bottom = 8.dp))
        Spacer(Modifier.weight(1f))
        if (trace?.capped == true) {
            Text(
                stringResource(R.string.speed_capped),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.accent,
                modifier = Modifier.padding(bottom = 10.dp, end = 8.dp),
            )
        }
        trace?.p90Mbps?.let {
            Text(
                "90% ${fmtRate(it)}",
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
    }
    PhaseChart(trace, color, cells)
}

/**
 * One phase's throughput over its 10 s, with the 90th percentile as a dashed line and a marker
 * where the serving cell or its CA set changed: the part a browser speed test cannot draw.
 */
@Composable
private fun PhaseChart(trace: PhaseTrace?, color: Color, cells: List<CellMark>) {
    val grid = Palette.outline
    val dim = Palette.textDim
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = Numeric, fontSize = 10.sp, color = dim)
    val pts = trace?.points.orEmpty()
    val top = niceTop(pts.maxOfOrNull { it.mbps })
    val p90 = trace?.p90Mbps
    val changes = if (trace == null) {
        emptyList()
    } else {
        cells.zipWithNext()
            .filter { (a, b) -> (a.pci != b.pci || a.bands != b.bands) && b.t in trace.startT..(trace.startT + trace.durationMs) }
            .map { it.second }
    }
    val span = (trace?.durationMs ?: SpeedPlan.MAX_PHASE_MS).toFloat()
    Canvas(Modifier.fillMaxWidth().height(96.dp).padding(top = 4.dp)) {
        val w = size.width
        val h = size.height
        fun x(ms: Number) = (ms.toFloat() / span).coerceIn(0f, 1f) * w
        fun y(mbps: Double) = h - (mbps / top).toFloat().coerceIn(0f, 1f) * h
        drawLine(grid, Offset(0f, h), Offset(w, h), strokeWidth = 1f)
        if (pts.size >= 2) {
            val line = Path()
            val area = Path().apply { moveTo(x(pts.first().ms), h) }
            pts.forEachIndexed { i, pt ->
                if (i == 0) line.moveTo(x(pt.ms), y(pt.mbps)) else line.lineTo(x(pt.ms), y(pt.mbps))
                area.lineTo(x(pt.ms), y(pt.mbps))
            }
            area.lineTo(x(pts.last().ms), h)
            area.close()
            drawPath(area, color.copy(alpha = 0.2f))
            drawPath(line, color, style = Stroke(width = 2.5f, cap = StrokeCap.Round))
        }
        if (p90 != null) {
            drawLine(dim, Offset(0f, y(p90)), Offset(w, y(p90)), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        drawText(measurer, "${fmtAxis(top)} Mbps", Offset(2f, 0f), labelStyle)
        if (trace != null) {
            for (m in changes) {
                val px = x(m.t - trace.startT)
                drawLine(dim, Offset(px, 0f), Offset(px, h), strokeWidth = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
                val layout = measurer.measure(m.bands, labelStyle)
                drawText(layout, topLeft = Offset((px + 4f).coerceAtMost(w - layout.size.width), 14.dp.toPx()))
            }
        }
    }
}

/** A headline figure with, beneath it, the same figure while downloading (↓) and uploading (↑). */
@Composable
private fun FigureWithLoad(
    label: String,
    idle: Double?,
    down: Double?,
    up: Double?,
    unit: String,
    dlColor: Color,
    ulColor: Color,
    modifier: Modifier,
    rtt: Boolean = false,
    decimals: Int = 1,
) {
    fun fmt(v: Double) = if (rtt) fmt0(v) else String.format(Locale.US, "%.${decimals}f", v)
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(idle?.let(::fmt) ?: "—", fontFamily = Numeric, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, color = if (rtt) Palette.rtt(idle, missing = Palette.text) else Palette.text)
            Text(" $unit", style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(bottom = 5.dp))
        }
        if (down != null) LoadLine("↓", fmt(down), unit, dlColor, if (rtt) Palette.rtt(down, missing = Palette.text) else Palette.text)
        if (up != null) LoadLine("↑", fmt(up), unit, ulColor, if (rtt) Palette.rtt(up, missing = Palette.text) else Palette.text)
    }
}

@Composable
private fun LoadLine(arrow: String, value: String, unit: String, arrowColor: Color, valueColor: Color) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(arrow, color = arrowColor, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(3.dp))
        Text(value, fontFamily = Numeric, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge, color = valueColor)
        Text(" $unit", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}

/**
 * Each latency set as a box plot over its every probe. A median hides the stalls a call or a
 * game actually feels; the dots out to the right are those stalls.
 */
@Composable
private fun LatencySpreadPanel(d: SpeedDetail) {
    val rows = listOfNotNull(
        Triple(stringResource(R.string.speed_latency_idle), d.idleRttMs, Palette.accent),
        d.download?.loadedRttMs?.takeIf { it.isNotEmpty() }?.let { Triple(stringResource(R.string.speed_latency_dl_loaded), it, Palette.nr) },
        d.upload?.loadedRttMs?.takeIf { it.isNotEmpty() }?.let { Triple(stringResource(R.string.speed_latency_ul_loaded), it, Palette.wcdma) },
    )
    val stats = rows.map { boxStats(it.second) }
    // Scale to the whiskers, not the worst outlier: one 2 s stall would otherwise crush every box
    // into the left edge. Points past the edge are drawn on it, hollow.
    val top = niceTop(stats.maxOf { it.hiWhisker }, steps = listOf(20.0, 50.0, 100.0, 200.0, 300.0, 500.0, 1000.0, 2000.0))
    val dim = Palette.textDim
    val grid = Palette.outline
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = Numeric, fontSize = 10.sp, color = dim)
    Panel(title = stringResource(R.string.speed_latency_spread)) {
        rows.forEachIndexed { i, (label, values, color) ->
            val st = stats[i]
            Row(verticalAlignment = Alignment.Bottom) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.text)
                Text(" (${values.size})", fontFamily = Numeric, style = MaterialTheme.typography.labelSmall, color = dim)
                Spacer(Modifier.weight(1f))
                Text("${fmt0(st.median)} ms", fontFamily = Numeric, style = MaterialTheme.typography.labelMedium, color = Palette.text)
            }
            Canvas(Modifier.fillMaxWidth().height(34.dp).padding(vertical = 4.dp)) {
                val w = size.width
                fun x(v: Double) = (v / top).toFloat().coerceIn(0f, 1f) * w
                val boxH = size.height * 0.5f
                val mid = boxH / 2
                for (f in listOf(0f, 0.5f, 1f)) {
                    drawLine(grid, Offset(f * w, 0f), Offset(f * w, size.height), strokeWidth = 1f)
                }
                drawLine(color, Offset(x(st.loWhisker), mid), Offset(x(st.hiWhisker), mid), strokeWidth = 2f)
                drawLine(color, Offset(x(st.loWhisker), 4f), Offset(x(st.loWhisker), boxH - 4f), strokeWidth = 2f)
                drawLine(color, Offset(x(st.hiWhisker), 4f), Offset(x(st.hiWhisker), boxH - 4f), strokeWidth = 2f)
                val boxW = (x(st.q3) - x(st.q1)).coerceAtLeast(2f)
                drawRect(color.copy(alpha = 0.3f), Offset(x(st.q1), 0f), Size(boxW, boxH))
                drawRect(color, Offset(x(st.q1), 0f), Size(boxW, boxH), style = Stroke(width = 2f))
                drawLine(color, Offset(x(st.median), 0f), Offset(x(st.median), boxH), strokeWidth = 3f)
                val dotY = size.height * 0.82f
                values.forEachIndexed { j, v ->
                    // Stagger alternate dots so equal values do not hide each other.
                    val cy = dotY + if (j % 2 == 0) -2f else 2f
                    if (v > top) {
                        drawCircle(color, radius = 3.5f, center = Offset(w - 4f, cy), style = Stroke(width = 1.5f))
                    } else {
                        drawCircle(color, radius = 3f, center = Offset(x(v), cy))
                    }
                }
            }
            if (i != rows.lastIndex) Spacer(Modifier.height(6.dp))
        }
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            for ((f, v) in listOf(0f to 0.0, 0.5f to top / 2, 1f to top)) {
                val layout = measurer.measure(fmt0(v), labelStyle)
                val lx = (f * size.width - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
                drawText(layout, topLeft = Offset(lx, 0f))
            }
        }
        val beyond = rows.sumOf { (_, v, _) -> v.count { it > top } }
        if (beyond > 0) {
            Text(
                stringResource(R.string.speed_latency_beyond, beyond, fmt0(top), fmt0(rows.maxOf { (_, v, _) -> v.max() })),
                style = MaterialTheme.typography.bodySmall,
                color = dim,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

private data class BoxStats(val loWhisker: Double, val q1: Double, val median: Double, val q3: Double, val hiWhisker: Double)

/** Tukey's box: whiskers reach the furthest points within 1.5 IQR of the box. */
private fun boxStats(xs: List<Double>): BoxStats {
    val s = xs.sorted()
    val q1 = SpeedDetail.quantile(s, 0.25)!!
    val med = SpeedDetail.quantile(s, 0.5)!!
    val q3 = SpeedDetail.quantile(s, 0.75)!!
    val iqr = q3 - q1
    val lo = s.first { it >= q1 - 1.5 * iqr }
    val hi = s.last { it <= q3 + 1.5 * iqr }
    return BoxStats(lo, q1, med, q3, hi)
}

@Composable
private fun QualityPanel(q: SpeedQuality) {
    Panel(title = stringResource(R.string.speed_quality)) {
        Row(Modifier.fillMaxWidth()) {
            QualityItem(stringResource(R.string.speed_quality_streaming), q.streaming, Modifier.weight(1f))
            QualityItem(stringResource(R.string.speed_quality_gaming), q.gaming, Modifier.weight(1f))
            QualityItem(stringResource(R.string.speed_quality_call), q.videoCall, Modifier.weight(1f))
        }
    }
}

@Composable
private fun QualityItem(label: String, g: QualityGrade?, modifier: Modifier) {
    val (text, color) = when (g) {
        QualityGrade.GOOD -> stringResource(R.string.speed_grade_good) to Palette.good
        QualityGrade.FAIR -> stringResource(R.string.speed_grade_fair) to Palette.fair
        QualityGrade.POOR -> stringResource(R.string.speed_grade_poor) to Palette.poor
        null -> "—" to Palette.textDim
    }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.text)
        }
    }
}

/** A stretch of the test on one serving cell and CA set. */
private data class CellSpan(val rat: String, val bands: String, val pci: Int?, val rsrp: IntRange?, val sinr: IntRange?)

private fun spans(marks: List<CellMark>): List<CellSpan> {
    val out = ArrayList<CellSpan>()
    var group = ArrayList<CellMark>()
    fun flush() {
        if (group.isEmpty()) return
        val f = group.first()
        val rsrp = group.mapNotNull { it.rsrp }
        val sinr = group.mapNotNull { it.sinr }
        out.add(
            CellSpan(
                f.rat, f.bands, f.pci,
                rsrp.takeIf { it.isNotEmpty() }?.let { it.min()..it.max() },
                sinr.takeIf { it.isNotEmpty() }?.let { it.min()..it.max() },
            ),
        )
        group = ArrayList()
    }
    for (m in marks) {
        val last = group.lastOrNull()
        if (last != null && (last.pci != m.pci || last.bands != m.bands || last.rat != m.rat)) flush()
        group.add(m)
    }
    flush()
    return out
}

@Composable
private fun RadioPanel(r: SpeedResult, extra: List<Pair<String, String>>) {
    val marks = r.detail?.cells.orEmpty()
    val spans = if (marks.isNotEmpty()) {
        spans(marks)
    } else if (r.rat != "—") {
        listOf(CellSpan(r.rat, r.band, r.pci, r.rsrp?.let { it..it }, r.sinr?.let { it..it }))
    } else {
        emptyList()
    }
    Panel(title = stringResource(R.string.speed_radio)) {
        if (marks.isNotEmpty()) {
            val n = r.detail?.cellChanges ?: 0
            Text(
                if (n == 0) stringResource(R.string.speed_handover_none) else stringResource(R.string.speed_handovers, n),
                style = MaterialTheme.typography.bodySmall,
                color = if (n == 0) Palette.textDim else Palette.accent,
            )
            Spacer(Modifier.height(8.dp))
        }
        spans.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = Palette.outline, modifier = Modifier.padding(vertical = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.rat, style = MaterialTheme.typography.labelMedium, color = Palette.textDim, modifier = Modifier.width(40.dp))
                Text(s.bands, fontFamily = Numeric, fontWeight = FontWeight.SemiBold, color = Palette.text, modifier = Modifier.weight(1f))
                Text(s.pci?.let { "PCI $it" } ?: "", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            Text(
                "RSRP ${fmtRange(s.rsrp, " dBm")} · SINR ${fmtRange(s.sinr, " dB")}",
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
                modifier = Modifier.padding(start = 40.dp, top = 2.dp),
            )
        }
        val d = r.detail
        val route = buildList {
            add(stringResource(R.string.speed_detail_route) to stringResource(if (r.viaCellular) R.string.speed_route_cellular else R.string.speed_route_default))
            d?.ipv6?.let { add(stringResource(R.string.speed_ip_version) to if (it) "IPv6" else "IPv4") }
            d?.clientIp?.let { add(stringResource(R.string.speed_client_ip) to it) }
            add("SIM" to (r.simLabel ?: r.subId?.let { "sub $it" } ?: "—"))
            add(stringResource(R.string.speed_server) to r.server.ifBlank { "—" })
            addAll(extra)
        }
        if (spans.isNotEmpty()) HorizontalDivider(color = Palette.outline, modifier = Modifier.padding(vertical = 10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            route.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.width(88.dp))
                    Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = Numeric, color = Palette.text, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** Which step the running test is on. */
@Composable
fun SpeedSteps(phase: SpeedPhase) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val steps = listOf(
            SpeedPhase.LATENCY to stringResource(R.string.speed_latency),
            SpeedPhase.DOWNLOAD to stringResource(R.string.speed_download),
            SpeedPhase.UPLOAD to stringResource(R.string.speed_upload),
        )
        val at = steps.indexOfFirst { it.first == phase }
        steps.forEachIndexed { i, (_, label) ->
            val color = when {
                at < 0 -> Palette.textDim
                i < at -> Palette.text
                i == at -> Palette.accent
                else -> Palette.textDim
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (i <= at) color else Palette.outline))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = if (i == at) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

internal fun fmtRate(mbps: Double): String =
    if (mbps >= 100) String.format(Locale.US, "%.0f", mbps) else String.format(Locale.US, "%.1f", mbps)

private fun niceTop(max: Double?, steps: List<Double> = listOf(5.0, 10.0, 20.0, 30.0, 50.0, 100.0, 150.0, 200.0, 300.0, 500.0, 1000.0, 2000.0)): Double =
    steps.firstOrNull { it >= (max ?: 0.0) * 1.1 } ?: (steps.last() * 2.5)

private fun fmtAxis(v: Double) = if (v >= 1000) String.format(Locale.US, "%.0fk", v / 1000) else fmt0(v)
private fun fmtRange(r: IntRange?, unit: String) = when {
    r == null -> "—"
    r.first == r.last -> "${r.first}$unit"
    else -> "${r.first} … ${r.last}$unit"
}
internal fun fmt0(v: Double) = String.format(Locale.US, "%.0f", v)
