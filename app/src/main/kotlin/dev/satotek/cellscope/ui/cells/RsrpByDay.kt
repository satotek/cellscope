package dev.satotek.cellscope.ui.cells

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.visits.SiteDay
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Fewer readings than this are read faster from the list than from a line. */
private const val MIN_DAYS = 3

/** A longer break than this is time away, not a trend, so the line does not cross it. */
private const val MAX_GAP_DAYS = 7

/**
 * The best RSRP of each day used, on a true time scale. A day's best depends on where the phone was
 * as much as on the site, which is why it is drawn as readings with a thin line rather than a curve.
 */
@Composable
internal fun RsrpByDay(days: List<SiteDay>, modifier: Modifier = Modifier) {
    val readings = days.mapNotNull { d -> d.bestRsrp?.let { d.day to it } }.sortedBy { it.first }
    if (readings.size < MIN_DAYS) return
    val colours = readings.map { Palette.rsrp(it.second) }
    val line = Palette.textDim
    val grid = Palette.outline.copy(alpha = 0.4f)
    val measurer = rememberTextMeasurer()
    val axis = TextStyle(fontFamily = Numeric, fontSize = 10.sp, color = Palette.textDim)
    val low = readings.minOf { it.second }
    val high = readings.maxOf { it.second }
    val date = DateTimeFormatter.ofPattern("M/d")
    val from = LocalDate.ofEpochDay(readings.first().first).format(date)
    val to = LocalDate.ofEpochDay(readings.last().first).format(date)
    val summary = stringResource(R.string.site_rsrp_by_day_summary, from, to, low, high)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.surface).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.site_rsrp_by_day), style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().height(88.dp).semantics { contentDescription = summary }) {
            val top = Math.floorDiv(high, 10) * 10 + 10
            // At least two steps, so a few dB of difference do not look like a cliff.
            val bottom = minOf(Math.floorDiv(low, 10) * 10, top - 20)
            val step = if (top - bottom > 40) 20 else 10
            val labels = (bottom..top step step).map { it to measurer.measure("$it", axis) }
            val left = labels.maxOf { it.second.size.width } + 8.dp.toPx()
            val pad = 6.dp.toPx()
            fun y(v: Int) = pad + (top - v) / (top - bottom).toFloat() * (size.height - 2 * pad)
            val first = readings.first().first
            val span = (readings.last().first - first).toFloat()
            fun x(day: Long) = left + pad + (day - first) / span * (size.width - left - 2 * pad)
            for ((v, text) in labels) {
                drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                drawText(text, topLeft = Offset(left - 8.dp.toPx() - text.size.width, y(v) - text.size.height / 2f))
            }
            val at = readings.map { (day, v) -> Offset(x(day), y(v)) }
            for (i in 1 until at.size) {
                if (readings[i].first - readings[i - 1].first <= MAX_GAP_DAYS) drawLine(line, at[i - 1], at[i], 1.5.dp.toPx())
            }
            at.forEachIndexed { i, o -> drawCircle(colours[i], 4.dp.toPx(), o) }
        }
        Row {
            Text(from, style = MaterialTheme.typography.labelSmall, color = Palette.textDim, modifier = Modifier.weight(1f))
            Text(to, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
        }
    }
}
