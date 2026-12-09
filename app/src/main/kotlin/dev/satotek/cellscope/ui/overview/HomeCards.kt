package dev.satotek.cellscope.ui.overview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.ui.components.CellFreshness
import dev.satotek.cellscope.ui.components.MeasurementGrid
import dev.satotek.cellscope.ui.components.MeasurementValue
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.RatChip
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.components.fmtBw
import dev.satotek.cellscope.ui.components.fmtMhz
import dev.satotek.cellscope.ui.components.noServiceLabel
import dev.satotek.cellscope.ui.components.nrStatusLabel
import dev.satotek.cellscope.ui.theme.Code
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.util.Locale

private const val TREND_WINDOW_MS = 5 * 60_000L

/**
 * The serving cell with RSRP as the one large figure. Identity numbers (NCI, TAC, …) answer "which
 * cell", not "how good", so they fold away; values the modem never reported are left out instead
 * of filling the card with dashes, since which ones exist differs a lot between chipsets.
 */
@Composable
internal fun ServingHero(c: CellEntry?, s: Snapshot, history: HistoryWindow = HistoryWindow.EMPTY) {
    val rat = c?.rat ?: Rat.UNKNOWN
    Panel(
        accent = Palette.rat(rat),
        title = stringResource(R.string.dashboard_serving),
        titleTrailing = { CellFreshness(c, standby = s.sim?.isDds == false, compact = true, noService = s.network.noService) },
    ) {
        if (c == null) {
            CellFreshness(null, standby = s.sim?.isDds == false, noService = s.network.noService)
            return@Panel
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RatChip(rat)
            Spacer(Modifier.width(8.dp))
            val override = s.network.overrideNetworkType
            if (override != "NONE") Tag(override.replace("_", " "), Palette.accent)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    c.bandLabel,
                    fontFamily = Numeric,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Palette.rat(rat),
                )
                Text("PCI ${fmt(c.pci)}", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
        }
        Spacer(Modifier.height(12.dp))
        RsrpReadout(c)
        Spacer(Modifier.height(12.dp))
        RsrpTrend(history.samples, Modifier.fillMaxWidth().height(64.dp))
        val reported = reportedDetails(c, s)
        if (reported.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            MeasurementGrid(reported)
        }
        Spacer(Modifier.height(12.dp))
        IdentitySection(c, rat)
    }
}

@Composable
private fun RsrpReadout(c: CellEntry) {
    val quality = c.rsrp?.let { LocalSignalThresholds.current.rsrpQuality(it) }
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            fmt(c.rsrp),
            fontFamily = Numeric,
            fontWeight = FontWeight.Bold,
            fontSize = 56.sp,
            lineHeight = 56.sp,
            color = Palette.rsrp(c.rsrp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            quality?.let { QualityPill(it) }
            Text("RSRP dBm", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        }
        Spacer(Modifier.weight(1f))
        // RSRQ and SINR qualify the RSRP rather than compete with it, so they stay small and only
        // appear when the modem reports them.
        Column(Modifier.padding(bottom = 6.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            c.rsrq?.let { SideFigure("RSRQ", it, "dB", Palette.rsrq(it)) }
            c.sinr?.let { SideFigure(if (c.rat == Rat.LTE) "RSSNR" else "SINR", it, "dB", Palette.sinr(it)) }
        }
    }
}

@Composable
private fun QualityPill(q: SignalQuality) {
    val color = Palette.quality(q)
    val label = stringResource(
        when (q) {
            SignalQuality.GOOD -> R.string.quality_good
            SignalQuality.FAIR -> R.string.quality_fair
            SignalQuality.POOR -> R.string.quality_poor
        },
    )
    Text(
        label,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = color,
    )
}

@Composable
private fun SideFigure(label: String, value: Int, unit: String, color: Color) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
        Spacer(Modifier.width(6.dp))
        Text(fmt(value), fontFamily = Numeric, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = color)
        Spacer(Modifier.width(2.dp))
        Text(unit, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
    }
}

/**
 * Five minutes of serving RSRP over bands for the active thresholds, so a glance shows both the
 * trend and which side of "good" it sits on. Gaps (no reading) break the line instead of joining
 * across them.
 */
@Composable
private fun RsrpTrend(history: List<SignalSample>, modifier: Modifier) {
    val thresholds = LocalSignalThresholds.current
    val good = Palette.good
    val fair = Palette.fair
    val poor = Palette.poor
    val lastT = history.lastOrNull()?.t
    val points = if (lastT == null) {
        emptyList()
    } else {
        history
            .filter { it.t >= lastT - TREND_WINDOW_MS }
            .map { it.t to (it.rsrp ?: it.nrRsrp) }
    }
    val lineColor = Palette.rsrp(points.lastOrNull { it.second != null }?.second)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp))) {
            // Fit the range to the readings but always keep both thresholds in view, so the bands
            // stay meaningful whether the phone sits at -60 or -120.
            val values = points.mapNotNull { it.second }
            val minV = (minOf(values.minOrNull() ?: thresholds.rsrpFair, thresholds.rsrpFair) - 8).toFloat()
            val maxV = (maxOf(values.maxOrNull() ?: thresholds.rsrpGood, thresholds.rsrpGood) + 8).toFloat()
            fun y(v: Float) = size.height - ((v - minV) / (maxV - minV)).coerceIn(0f, 1f) * size.height
            val yGood = y(thresholds.rsrpGood.toFloat())
            val yFair = y(thresholds.rsrpFair.toFloat())
            drawRect(good.copy(alpha = 0.08f), Offset.Zero, Size(size.width, yGood))
            drawRect(fair.copy(alpha = 0.08f), Offset(0f, yGood), Size(size.width, yFair - yGood))
            drawRect(poor.copy(alpha = 0.08f), Offset(0f, yFair), Size(size.width, size.height - yFair))
            if (lastT == null) return@Canvas
            val t0 = lastT - TREND_WINDOW_MS
            fun x(t: Long) = ((t - t0).toFloat() / TREND_WINDOW_MS) * size.width
            val path = Path()
            var open = false
            for ((t, v) in points) {
                if (v == null) {
                    open = false
                    continue
                }
                val p = Offset(x(t), y(v.toFloat()))
                if (open) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
                open = true
            }
            drawPath(path, lineColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_trend_window), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.home_trend_now), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
        }
    }
}

@Composable
private fun reportedDetails(c: CellEntry, s: Snapshot): List<MeasurementValue> {
    val rat = c.rat
    val bw = c.bandwidthKhz ?: s.network.cellBandwidthsKhz.firstOrNull()
    return listOfNotNull(
        c.dlMhz?.let { MeasurementValue(stringResource(R.string.dashboard_frequency), fmtMhz(it), "MHz") },
        bw?.let { MeasurementValue(stringResource(R.string.dashboard_bandwidth), fmtBw(it).removeSuffix(" MHz"), "MHz") },
        c.ta?.let { MeasurementValue("TA", fmt(it), if (rat == Rat.NR) "µs" else null) },
        c.taDistanceMeters?.let {
            MeasurementValue(
                stringResource(R.string.dashboard_distance),
                if (it >= 1000) String.format(Locale.US, "%.2f", it / 1000) else it.toInt().toString(),
                if (it >= 1000) "km" else "m",
            )
        },
        c.rssi?.let { MeasurementValue("RSSI", fmt(it), "dBm") },
        c.cqi?.let { MeasurementValue("CQI", fmt(it)) },
        c.csiRsrp?.let { MeasurementValue("CSI-RSRP", fmt(it), "dBm") },
        c.csiRsrq?.let { MeasurementValue("CSI-RSRQ", fmt(it), "dB") },
        c.csiSinr?.let { MeasurementValue("CSI-SINR", fmt(it), "dB") },
    )
}

@Composable
private fun IdentitySection(c: CellEntry, rat: Rat) {
    var open by rememberSaveable { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (open) 180f else 0f, label = "identity-chevron")
    val cellIdLabel = if (rat == Rat.NR) {
        "NCI"
    } else if (rat == Rat.LTE) {
        "ECI"
    } else {
        "CID"
    }
    val arfcnLabel = if (rat == Rat.NR) {
        "NR-ARFCN"
    } else if (rat == Rat.LTE) {
        "EARFCN"
    } else {
        "ARFCN"
    }
    HorizontalDivider(color = Palette.outline.copy(alpha = 0.5f))
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.home_identity), style = MaterialTheme.typography.labelLarge, color = Palette.text)
        Spacer(Modifier.width(8.dp))
        Text(
            listOfNotNull(c.cellId?.let { "$cellIdLabel $it" }, c.tac?.let { "TAC $it" }).joinToString(" · "),
            modifier = Modifier.weight(1f),
            fontFamily = Code,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.textDim,
            maxLines = 1,
        )
        Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp).rotate(rotation), tint = Palette.textDim)
    }
    AnimatedVisibility(open) {
        MeasurementGrid(
            listOfNotNull(
                c.arfcn?.let { MeasurementValue(arfcnLabel, fmt(it)) },
                c.cellId?.let { MeasurementValue(cellIdLabel, fmt(it)) },
                c.gnbOrEnb?.let { MeasurementValue(if (rat == Rat.NR) "gNB" else "eNB", fmt(it)) },
                c.sectorId?.let { MeasurementValue(stringResource(R.string.dashboard_sector), fmt(it)) },
                c.tac?.let { MeasurementValue("TAC", fmt(it)) },
                c.asuLevel?.let { MeasurementValue("ASU", fmt(it)) },
            ),
        )
    }
}

/**
 * Network capabilities as chips instead of a table of words: what is on reads at a glance by
 * colour, and long values such as "Unavailable" no longer wrap. Unknown values are left out.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NetworkChips(s: Snapshot) {
    val n = s.network
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        n.noService?.let {
            StatusChip(noServiceLabel(it, compact = true), on = false, warn = true)
            return@FlowRow
        }
        // The NR chip already says "NR SA" or "NR NSA"; the data RAT only adds something otherwise.
        n.dataNetworkType.takeIf { it != "—" && it != "NR" }?.let { StatusChip(it, on = null) }
        StatusChip("NR ${nrStatusLabel(n.nrState, short = true)}", on = n.nrState == "CONNECTED" || n.nrState == "SA")
        n.usingCarrierAggregation?.let { StatusChip("CA", on = it) }
        n.isEnDcAvailable?.let { StatusChip("EN-DC", on = it) }
        n.vopsSupported?.let { StatusChip("VoPS", on = it) }
        n.imsRegistered?.let { reg -> StatusChip(listOfNotNull("IMS", n.imsTransport.takeIf { reg }).joinToString(" · "), on = reg) }
        n.voNrEnabled?.let { StatusChip("VoNR", on = it) }
        n.cellBandwidthsKhz.takeIf { it.isNotEmpty() }?.let { bws ->
            StatusChip("${bws.joinToString("+") { fmtBw(it).removeSuffix(" MHz") }} MHz", on = null)
        }
        // Root and priv-app only; without them there is no chip rather than a permanent dash.
        n.nrAnchorPci?.let { StatusChip("${stringResource(R.string.dashboard_nr_anchor)} $it", on = null) }
        if (n.dataState != "CONNECTED" && n.dataState != "—") StatusChip(stringResource(R.string.dashboard_disconnected), on = false, warn = true)
        if (n.roaming) StatusChip(stringResource(R.string.home_roaming), on = null)
    }
}

/** [on] null is a plain fact (RAT, bandwidth); true and false are capabilities present or absent. */
@Composable
private fun StatusChip(label: String, on: Boolean?, warn: Boolean = false) {
    val tint = when {
        warn -> Palette.poor
        on == true -> Palette.accent
        else -> Palette.textDim
    }
    val shape = RoundedCornerShape(8.dp)
    val base = Modifier.clip(shape)
    val styled = when {
        warn || on == true -> base.background(tint.copy(alpha = 0.16f))
        on == null -> base.background(Palette.outline.copy(alpha = 0.35f))
        else -> base.border(1.dp, Palette.outline, shape)
    }
    Text(
        label,
        modifier = styled.padding(horizontal = 10.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (on == true || warn) FontWeight.SemiBold else FontWeight.Normal,
        color = if (on == null && !warn) Palette.text else tint,
    )
}

/** The strongest few neighbours fill the space under the cards and hint at the next handover. */
@Composable
internal fun NeighboursCard(s: Snapshot, onShowAll: () -> Unit) {
    val top = s.neighbours.filter { it.rsrp != null }.sortedByDescending { it.rsrp }.take(3)
    Panel(title = stringResource(R.string.home_neighbours)) {
        if (top.isEmpty()) {
            Text(stringResource(R.string.home_neighbours_none), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        } else {
            top.forEach { NeighbourRow(it) }
        }
        TextButton(onClick = onShowAll, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.home_all_cells, s.cells.size))
        }
    }
}
