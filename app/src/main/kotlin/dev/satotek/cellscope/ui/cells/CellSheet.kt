package dev.satotek.cellscope.ui.cells

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.ui.components.RatChip
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date

/** Consecutive samples further apart than this are a gap, not time the cell was seen. */
private const val MAX_STEP_MS = 5_000L

private val WINDOWS_MIN = listOf(5, 15, 60)

/** One sample's view of a cell: null fields when the modem did not report them. */
internal data class CellPoint(val t: Long, val rsrp: Int?, val serving: Boolean)

/** What the history says about one cell, identified the way history stores it ("B3/179"). */
internal data class CellHistory(
    val points: List<CellPoint?>,
    val servingRsrp: List<Pair<Long, Int?>>,
    val seenMs: Long,
    val servingMs: Long,
    val handoversIn: Int,
    val handoversOut: Int,
    val min: Int?,
    val avg: Int?,
    val max: Int?,
)

private fun sampleKey(s: SignalSample) = "${s.band}/${s.pci}"

internal fun cellHistory(history: HistoryWindow, key: String, fromT: Long): CellHistory {
    val window = history.samples.filter { it.t >= fromT && !it.passive }
    val points = window.map { sample ->
        when {
            sampleKey(sample) == key -> CellPoint(sample.t, sample.rsrp ?: sample.nrRsrp, serving = true)
            else -> sample.neighbours.firstOrNull { it.key == key }?.let { CellPoint(sample.t, it.rsrp, serving = false) }
        }
    }
    var seen = 0L
    var serving = 0L
    window.indices.drop(1).forEach { i ->
        val dt = window[i].t - window[i - 1].t
        val a = points[i - 1]
        val b = points[i]
        if (dt <= MAX_STEP_MS && a != null && b != null) {
            seen += dt
            if (a.serving && b.serving) serving += dt
        }
    }
    val values = points.mapNotNull { it?.rsrp }
    val events = history.events.filter { it.t >= fromT }
    return CellHistory(
        points = points,
        servingRsrp = window.map { it.t to (it.rsrp ?: it.nrRsrp) },
        seenMs = seen,
        servingMs = serving,
        handoversIn = events.count { sampleKey(it.to) == key },
        handoversOut = events.count { sampleKey(it.from) == key },
        min = values.minOrNull(),
        avg = values.takeIf { it.isNotEmpty() }?.average()?.toInt(),
        max = values.maxOrNull(),
    )
}

/**
 * A cell's record: its RSRP against the serving cell over a chosen window, how long it was seen
 * and served, handovers into and out of it, and what the visited-cells store knows, with a way to
 * its estimated site. Opens for a live cell or for one that has just dropped out ([cell] null).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CellSheet(
    key: String,
    rat: Rat,
    cell: CellEntry?,
    history: HistoryWindow,
    visit: VisitedCell?,
    site: SiteSummary?,
    onShowSite: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Palette.bg) {
        CellSheetContent(
            key = key,
            rat = rat,
            cell = cell,
            history = history,
            visit = visit,
            site = site,
            onShowSite = onShowSite,
        )
    }
}

/** Body of [CellSheet], split out so previews and screenshot tests can render it without a sheet window. */
@Composable
internal fun CellSheetContent(
    key: String,
    rat: Rat,
    cell: CellEntry?,
    history: HistoryWindow,
    visit: VisitedCell? = null,
    site: SiteSummary? = null,
    onShowSite: (() -> Unit)? = null,
) {
    var windowMin by rememberSaveable { mutableLongStateOf(5L) }
    val lastT = history.lastSample?.t ?: 0L
    val h = remember(history, key, windowMin) { cellHistory(history, key, lastT - windowMin * 60_000L) }
    val (band, pci) = key.split("/").let { it.getOrElse(0) { "—" } to it.getOrNull(1) }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RatChip(rat)
            Spacer(Modifier.width(10.dp))
            Text(band, fontFamily = Numeric, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, color = Palette.rat(rat))
            Spacer(Modifier.width(10.dp))
            Text("PCI ${pci ?: "—"}", fontFamily = Numeric, color = Palette.textDim)
            Spacer(Modifier.weight(1f))
            if (cell != null) {
                Text(fmt(cell.rsrp), fontFamily = Numeric, fontWeight = FontWeight.Bold, fontSize = 28.sp, color = Palette.rsrp(cell.rsrp))
                Text(" dBm", style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            } else {
                Text(stringResource(R.string.cell_sheet_gone), style = MaterialTheme.typography.labelLarge, color = Palette.textDim)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WINDOWS_MIN.forEach { m ->
                FilterChip(
                    selected = windowMin == m.toLong(),
                    onClick = { windowMin = m.toLong() },
                    label = { Text(stringResource(R.string.cell_sheet_window, m)) },
                )
            }
        }
        CellTrend(h, lastT - windowMin * 60_000L, lastT, Modifier.fillMaxWidth().height(140.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LegendDot(Palette.accent, stringResource(R.string.cell_sheet_this_cell))
            LegendDot(Palette.textDim, stringResource(R.string.cell_sheet_serving))
        }

        StatGrid(
            listOf(
                stringResource(R.string.cell_sheet_min_avg_max) to listOf(h.min, h.avg, h.max).joinToString(" / ") { fmt(it) },
                stringResource(R.string.cell_sheet_seen) to duration(h.seenMs),
                stringResource(R.string.cell_sheet_served) to duration(h.servingMs),
                stringResource(R.string.cell_sheet_handovers) to stringResource(R.string.cell_sheet_handovers_value, h.handoversIn, h.handoversOut),
            ),
        )

        if (visit != null) {
            HorizontalDivider(color = Palette.outline.copy(alpha = 0.5f))
            val date = SimpleDateFormat("yyyy/MM/dd HH:mm", LocalConfiguration.current.locales[0])
            StatGrid(
                listOf(
                    stringResource(R.string.cell_sheet_first_seen) to date.format(Date(visit.firstSeen)),
                    stringResource(R.string.cell_sheet_visits) to visit.visits.toString(),
                    stringResource(R.string.cell_sheet_best) to (visit.bestRsrp?.let { "${fmt(it)} dBm" } ?: "—"),
                    stringResource(R.string.cell_sheet_site) to (site?.label ?: "—"),
                ),
            )
        }
        if (onShowSite != null) {
            OutlinedButton(onClick = onShowSite, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Map, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.visits_site_show_on_map))
            }
        }

        if (cell != null) {
            HorizontalDivider(color = Palette.outline.copy(alpha = 0.5f))
            CellDetails(cell)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
    }
}

@Composable
private fun StatGrid(items: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (k, v) ->
                    Column(Modifier.weight(1f)) {
                        Text(k, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                        Text(v, fontFamily = Numeric, style = MaterialTheme.typography.bodyLarge, color = Palette.text)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun duration(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> stringResource(R.string.cell_sheet_seconds, s.toInt())
        s < 3600 -> stringResource(R.string.cell_sheet_minutes, (s / 60).toInt(), (s % 60).toInt())
        else -> stringResource(R.string.cell_sheet_hours, (s / 3600).toInt(), (s % 3600 / 60).toInt())
    }
}

/**
 * This cell's RSRP over the serving cell's, so whether it is closing in is visible at a glance.
 * Gaps where the cell was not reported break its line.
 */
@Composable
private fun CellTrend(h: CellHistory, fromT: Long, toT: Long, modifier: Modifier) {
    val cellColor = Palette.accent
    val servingColor = Palette.textDim
    val grid = Palette.outline
    val tm = rememberTextMeasurer()
    val axisStyle = TextStyle(fontFamily = Numeric, fontFeatureSettings = "tnum", fontSize = 9.sp, color = Palette.textDim)
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).background(Palette.surface)) {
        val values = h.points.mapNotNull { it?.rsrp } + h.servingRsrp.mapNotNull { it.second }
        if (values.isEmpty()) return@Canvas
        val minV = (values.min() - 5).toFloat()
        val maxV = (values.max() + 5).toFloat()
        // The range follows the data, so a guide's height means nothing until it carries its value.
        val guides = generateSequence(Math.floorDiv(maxV.toInt(), 10) * 10) { it - 10 }.takeWhile { it > minV }
            .map { it to tm.measure(it.toString(), axisStyle) }.toList()
        val gap = 6.dp.toPx()
        val left = (guides.maxOfOrNull { it.second.size.width } ?: 0) + gap * 2
        val span = (toT - fromT).coerceAtLeast(1L).toFloat()
        fun x(t: Long) = left + ((t - fromT) / span) * (size.width - left)
        fun y(v: Int) = size.height - ((v - minV) / (maxV - minV)).coerceIn(0f, 1f) * size.height
        for ((g, label) in guides) {
            drawLine(grid.copy(alpha = 0.4f), Offset(left, y(g)), Offset(size.width, y(g)), 1f)
            drawText(label, topLeft = Offset(left - gap - label.size.width, y(g) - label.size.height / 2))
        }
        fun line(points: List<Pair<Long, Int?>>, color: Color, width: Float, dashed: Boolean) {
            val path = Path()
            var open = false
            for ((t, v) in points) {
                if (v == null) {
                    open = false
                    continue
                }
                if (open) path.lineTo(x(t), y(v)) else path.moveTo(x(t), y(v))
                open = true
            }
            drawPath(
                path,
                color,
                style = Stroke(
                    width,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 8f)) else null,
                ),
            )
        }
        line(h.servingRsrp, servingColor, 1.5.dp.toPx(), dashed = true)
        val samples = h.servingRsrp.map { it.first }
        line(samples.indices.map { i -> samples[i] to h.points[i]?.rsrp }, cellColor, 2.5.dp.toPx(), dashed = false)
    }
}
