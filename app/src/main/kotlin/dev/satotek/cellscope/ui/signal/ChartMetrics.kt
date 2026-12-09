package dev.satotek.cellscope.ui.signal

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.ui.components.Series
import dev.satotek.cellscope.ui.components.fmtMbps
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette

/**
 * Everything one chartable metric needs in the inspector sheet and the full-screen stack: what it
 * plots, on what scale, and how its value at a moment reads. Keeping these together is what lets
 * both views offer the same metrics instead of each knowing its own three.
 */
internal enum class ChartMetric {
    RSRP,
    RSRQ,
    SINR,
    SPEED,
    RTT,
    NEIGHBOURS,
    ;

    companion object {
        fun of(key: String): ChartMetric = entries.firstOrNull { it.name == key } ?: RSRP
    }
}

internal class MetricPlot(
    val series: List<Series>,
    val yMin: Int,
    val yMax: Int,
    val yStep: Int,
    val yFormat: (Int) -> String = { it.toString() },
)

@Composable
internal fun ChartMetric.label(): String = when (this) {
    ChartMetric.SPEED -> stringResource(R.string.stats_throughput)
    ChartMetric.NEIGHBOURS -> stringResource(R.string.signal_neighbours_short)
    else -> name
}

/** Identity-derived, so a neighbour keeps its colour when the window's ranking changes. */
@Composable
internal fun neighbourColor(key: String): Color {
    val colors = listOf(Palette.wcdma, Color(0xFFB39DFF), Color(0xFFFF8AD8), Color(0xFF6EE7F0), Color(0xFFFFA36E), Color(0xFFC7F464))
    return colors[Math.floorMod(key.hashCode(), colors.size)]
}

/** The neighbours heard most often in [visible], strongest presence first. */
internal fun topNeighbours(visible: List<SignalSample>, limit: Int): List<String> {
    val counts = HashMap<String, Int>()
    visible.forEach { smp -> smp.neighbours.forEach { nb -> if (nb.rsrp != null) counts[nb.key] = (counts[nb.key] ?: 0) + 1 } }
    return counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(limit).map { it.key }
}

private fun fixedScale(metric: ChartMetric) = when (metric) {
    ChartMetric.RSRQ -> Triple(-25, 0, 5)
    ChartMetric.SINR -> Triple(-10, 40, 10)
    else -> Triple(-140, -40, 20)
}

/** Fits the values on screen; for panels too short to spend on the empty part of the full range. */
private fun fittedScale(metric: ChartMetric, values: List<Int>): Triple<Int, Int, Int> {
    val bounds = fixedScale(metric)
    if (values.isEmpty()) return bounds
    val step = if (metric == ChartMetric.RSRQ || metric == ChartMetric.SINR) 5 else 10
    val lo = (Math.floorDiv(values.min() - step / 2, step) * step).coerceAtLeast(bounds.first)
    val hi = (-Math.floorDiv(-(values.max() + step / 2), step) * step).coerceAtMost(bounds.second)
    return Triple(lo, maxOf(hi, lo + step * 2), step)
}

private fun servingPick(metric: ChartMetric): (SignalSample) -> Int? = when (metric) {
    ChartMetric.RSRQ -> { s -> s.rsrq }
    ChartMetric.SINR -> { s -> s.sinr }
    else -> { s -> s.rsrp }
}

private fun nrPick(metric: ChartMetric): (SignalSample) -> Int? = when (metric) {
    ChartMetric.RSRQ -> { s -> s.nrRsrq }
    ChartMetric.SINR -> { s -> s.nrSinr }
    else -> { s -> s.nrRsrp }
}

/** [fitted] fits the y range to [visible]; otherwise radio metrics keep their full fixed range. */
@Composable
internal fun ChartMetric.plot(visible: List<SignalSample>, servingColor: Color, fitted: Boolean): MetricPlot = when (this) {
    ChartMetric.RSRP, ChartMetric.RSRQ, ChartMetric.SINR -> {
        val pick = servingPick(this)
        val nr = nrPick(this)
        val hasNr = visible.any { nr(it) != null }
        val (lo, hi, step) = if (fitted) {
            fittedScale(this, visible.flatMap { listOfNotNull(pick(it), if (hasNr) nr(it) else null) })
        } else {
            fixedScale(this)
        }
        MetricPlot(listOfNotNull(Series("serving", servingColor, pick), if (hasNr) Series("NR SCC", Palette.nr, nr) else null), lo, hi, step)
    }

    ChartMetric.SPEED -> {
        // Tenths of a megabit, so a slow link still draws a line rather than a flat zero.
        val maxMbps = (visible.maxOfOrNull { maxOf(it.rxBps ?: 0, it.txBps ?: 0) } ?: 0L) / 1_000_000.0
        val top = listOf(1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000).firstOrNull { it > maxMbps } ?: 4000
        MetricPlot(
            listOf(
                Series("rx", Palette.nr) { it.rxBps?.let { b -> (b / 100_000).toInt() } },
                Series("tx", Palette.wcdma) { it.txBps?.let { b -> (b / 100_000).toInt() } },
            ),
            0,
            top * 10,
            top * 10 / 5,
            yFormat = { if (top < 5) String.format(java.util.Locale.US, "%.1f", it / 10.0) else (it / 10).toString() },
        )
    }

    ChartMetric.RTT -> {
        val max = visible.mapNotNull { it.rttMs?.takeIf { r -> r >= 0 } }.maxOrNull() ?: 0.0
        val top = listOf(50, 100, 200, 500, 1000, 2000).firstOrNull { it > max } ?: 5000
        MetricPlot(listOf(Series("rtt", Palette.nr) { it.rttMs?.takeIf { r -> r >= 0 }?.toInt() }), 0, top, top / 5)
    }

    ChartMetric.NEIGHBOURS -> {
        val keys = topNeighbours(visible, 4)
        val series = listOf(Series("serving", servingColor) { it.rsrp }) + keys.map { k ->
            Series(k, neighbourColor(k)) { smp -> smp.neighbours.firstOrNull { it.key == k }?.rsrp }
        }
        val (lo, hi, step) = if (fitted) fittedScale(this, visible.flatMap { s -> series.mapNotNull { it.pick(s) } }) else fixedScale(this)
        MetricPlot(series, lo, hi, step)
    }
}

/** The metric's value at [smp], as the panel headline. */
@Composable
internal fun MetricReadout(metric: ChartMetric, smp: SignalSample?, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        @Composable fun big(text: String, color: Color, unit: String) {
            Text(text, fontFamily = Numeric, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, color = color)
            Text(" $unit", style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
        }

        @Composable fun small(label: String, text: String, color: Color) {
            Text("$label ", style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            Text(text, fontFamily = Numeric, style = MaterialTheme.typography.titleMedium, color = color)
            Spacer(Modifier.width(14.dp))
        }
        when (metric) {
            ChartMetric.RSRP, ChartMetric.RSRQ, ChartMetric.SINR -> {
                val v = smp?.let(servingPick(metric))
                val nr = smp?.let(nrPick(metric))
                val color: @Composable (Int?) -> Color = { x ->
                    when (metric) {
                        ChartMetric.RSRQ -> Palette.rsrq(x)
                        ChartMetric.SINR -> Palette.sinr(x)
                        else -> Palette.rsrp(x)
                    }
                }
                if (nr != null) small("NR", nr.toString(), color(nr))
                big(v?.toString() ?: "—", color(v), if (metric == ChartMetric.RSRP) "dBm" else "dB")
            }

            ChartMetric.SPEED -> {
                small("▲", fmtMbps(smp?.txBps), Palette.wcdma)
                Text("▼ ", style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                big(fmtMbps(smp?.rxBps), Palette.nr, "Mbps")
            }

            ChartMetric.RTT -> {
                val r = smp?.rttMs
                big(
                    if (r == null) {
                        "—"
                    } else if (r < 0) {
                        "LOST"
                    } else {
                        r.toInt().toString()
                    },
                    Palette.rtt(r),
                    "ms",
                )
            }

            ChartMetric.NEIGHBOURS -> {
                val best = smp?.neighbours?.filter { it.rsrp != null }?.maxByOrNull { it.rsrp!! }
                if (best != null) small("${best.band}·${best.pci ?: "—"}", best.rsrp.toString(), Palette.rsrp(best.rsrp))
                big(smp?.rsrp?.toString() ?: "—", Palette.rsrp(smp?.rsrp), "dBm")
            }
        }
    }
}
