package dev.satotek.cellscope.ui.overview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.CellEventKind
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.stats.pingPongRuns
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TREND_WINDOW_MS = 5 * 60_000L

/** Outer corners of a group of blocks; the seams between blocks stay tight so they read as one. */
private val GroupOuter = 28.dp
private val GroupInner = 6.dp

internal fun groupShape(top: Boolean, bottom: Boolean) = RoundedCornerShape(
    topStart = if (top) GroupOuter else GroupInner,
    topEnd = if (top) GroupOuter else GroupInner,
    bottomStart = if (bottom) GroupOuter else GroupInner,
    bottomEnd = if (bottom) GroupOuter else GroupInner,
)

/**
 * The serving cell as one group of blocks: the reading and its band, five minutes of trend, every
 * figure the modem reported as a tile, and the identity folded away last. Identity numbers (NCI,
 * TAC, …) answer "which cell", not "how good"; values the modem never reported are left out instead
 * of filling the card with dashes, since which ones exist differs a lot between chipsets.
 */
@Composable
internal fun ServingHero(c: CellEntry?, s: Snapshot, history: HistoryWindow = HistoryWindow.EMPTY, pattern: Boolean = true) {
    if (c == null) {
        Panel(
            title = stringResource(R.string.dashboard_serving),
            titleTrailing = { CellFreshness(null, standby = s.sim?.isDds == false, compact = true, noService = s.network.noService) },
        ) {
            CellFreshness(null, standby = s.sim?.isDds == false, noService = s.network.noService)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ReadingBlock(c, s, pattern)
        Box(Modifier.fillMaxWidth().clip(groupShape(top = false, bottom = false)).background(Palette.surface).padding(horizontal = 18.dp, vertical = 12.dp)) {
            RsrpTrend(history.samples, Modifier.fillMaxWidth().height(64.dp))
        }
        MetricTiles(reportedDetails(c, s))
        Column(Modifier.fillMaxWidth().clip(groupShape(top = false, bottom = true)).background(Palette.surface).padding(horizontal = 18.dp)) {
            IdentitySection(c, c.rat)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReadingBlock(c: CellEntry, s: Snapshot, pattern: Boolean) {
    val rat = c.rat
    val quality = c.rsrp?.let { LocalSignalThresholds.current.rsrpQuality(it) }
    // A breath of the quality colour, enough to tell good from poor across a room and not so much
    // that the reading on top of it has to compete with its own background.
    val ground = quality?.let { lerp(Palette.surface, Palette.quality(it), 0.07f) } ?: Palette.surface
    Box(Modifier.fillMaxWidth().clip(groupShape(top = true, bottom = false)).background(ground)) {
        if (pattern) SignalPattern(c.pci, s.neighbours.size, quality, Modifier.matchParentSize())
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.rat(rat)))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.dashboard_serving), style = MaterialTheme.typography.labelSmall, color = Palette.textDim, modifier = Modifier.weight(1f))
                CellFreshness(c, standby = s.sim?.isDds == false, compact = true, noService = s.network.noService)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RatChip(rat)
                        val override = s.network.overrideNetworkType
                        if (override != "NONE") {
                            Spacer(Modifier.width(8.dp))
                            Tag(override.replace("_", " "), Palette.accent)
                        }
                    }
                    Text(
                        fmt(c.rsrp),
                        fontFamily = Numeric,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 64.sp,
                        lineHeight = 64.sp,
                        color = Palette.rsrp(c.rsrp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("RSRP dBm", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                        quality?.let {
                            Spacer(Modifier.width(8.dp))
                            QualityPill(it)
                        }
                    }
                }
                BandBadge(c)
            }
            c.rsrp?.let { rsrp ->
                Spacer(Modifier.height(12.dp))
                // Where the reading sits between the weakest and strongest RSRP a modem reports.
                LinearWavyProgressIndicator(
                    progress = { ((rsrp - RSRP_MIN).toFloat() / (RSRP_MAX - RSRP_MIN)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = Palette.rsrp(rsrp),
                    trackColor = Palette.outline,
                )
            }
        }
    }
}

private const val RSRP_MIN = -140
private const val RSRP_MAX = -44

/** Band and PCI in a scalloped badge: the one playful shape on the card, on the one thing that names the cell. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BandBadge(c: CellEntry) {
    val color = Palette.rat(c.rat)
    Box(
        Modifier.size(84.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(color.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(c.bandLabel, fontFamily = Numeric, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, color = color)
            Text("PCI ${fmt(c.pci)}", fontFamily = Numeric, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

/**
 * Decoration drawn from the cell itself, after the circuit art some Material apps use: rings for
 * how strong the signal is and a dot for each neighbour, routed back to the site. Seeded by the PCI
 * so the picture holds still while the readings change, and faint enough to sit under numbers.
 */
@Composable
private fun SignalPattern(pci: Int?, neighbours: Int, quality: SignalQuality?, modifier: Modifier) {
    val ink = Palette.text.copy(alpha = 0.06f)
    val dot = Palette.text.copy(alpha = 0.10f)
    Canvas(modifier) {
        val step = 30.dp.toPx()
        val site = Offset(size.width - 2.6f * step, 1.4f * step)
        val rings = when (quality) {
            SignalQuality.GOOD -> 4
            SignalQuality.FAIR -> 3
            SignalQuality.POOR -> 2
            null -> 1
        }
        val line = Stroke(width = 1.dp.toPx())
        repeat(rings) { drawCircle(ink, radius = step * (it + 1), center = site, style = line) }
        drawCircle(dot, radius = 4.dp.toPx(), center = site)
        val seed = pci ?: 0
        repeat(minOf(neighbours, 8)) { i ->
            val angle = Math.toRadians(((seed * 37 + i * 83) % 360).toDouble())
            val r = step * (1.4f + (i % 3) * 0.9f)
            val p = Offset(site.x + (cos(angle) * r).toFloat(), site.y + (sin(angle) * r).toFloat())
            // Right-angled runs, like traces on a board, rather than straight spokes.
            val bend = Offset(p.x, site.y)
            drawLine(ink, site, bend, strokeWidth = line.width)
            drawLine(ink, bend, p, strokeWidth = line.width)
            drawCircle(dot, radius = 3.dp.toPx(), center = p)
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

/**
 * Every reported figure as a tile, three to a row (two at large font scales). Tiles are the middle
 * of the serving group, so all their corners stay tight.
 */
@Composable
private fun MetricTiles(values: List<MeasurementValue>) {
    if (values.isEmpty()) return
    BoxWithConstraints {
        // Three tiles need about 110dp each for "1815.0 MHz"; below that, or at large font scales,
        // two wider tiles read better than three clipped ones.
        val columns = if (maxWidth / LocalDensity.current.fontScale >= 340.dp) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            values.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    row.forEach { v -> MetricTile(v, Modifier.weight(1f).fillMaxHeight()) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(v: MeasurementValue, modifier: Modifier) {
    val unitStyle = MaterialTheme.typography.labelSmall
    // Value and unit in one Text so the unit never wraps away from its number on its own line.
    val text = buildAnnotatedString {
        append(v.value)
        v.unit?.let { withStyle(SpanStyle(fontSize = unitStyle.fontSize, fontWeight = FontWeight.Normal, color = Palette.textDim)) { append(" $it") } }
    }
    Column(
        modifier.clip(RoundedCornerShape(GroupInner)).background(Palette.surface)
            .semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(v.label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text,
            fontFamily = Numeric,
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            color = if (v.color == Color.Unspecified) Palette.text else v.color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
            val values = points.mapNotNull { it.second }
            Text(
                if (values.isEmpty()) {
                    stringResource(R.string.home_trend_window)
                } else {
                    stringResource(R.string.home_trend_summary, values.average().roundToInt(), values.min())
                },
                style = MaterialTheme.typography.labelSmall,
                color = Palette.textDim,
            )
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
        c.rsrq?.let { MeasurementValue("RSRQ", fmt(it), "dB", Palette.rsrq(it)) },
        c.sinr?.let { MeasurementValue(if (rat == Rat.LTE) "RSSNR" else "SINR", fmt(it), "dB", Palette.sinr(it)) },
        c.rssi?.let { MeasurementValue("RSSI", fmt(it), "dBm") },
        c.dlMhz?.let { MeasurementValue(stringResource(R.string.dashboard_frequency), fmtMhz(it), "MHz") },
        bw?.let { MeasurementValue(stringResource(R.string.dashboard_bandwidth), fmtBw(it).removeSuffix(" MHz"), "MHz") },
        c.taDistanceMeters?.let {
            MeasurementValue(
                listOfNotNull(stringResource(R.string.dashboard_distance), c.ta?.let { ta -> "TA $ta" }).joinToString(" · "),
                if (it >= 1000) String.format(Locale.US, "%.2f", it / 1000) else it.toInt().toString(),
                if (it >= 1000) "km" else "m",
            )
        },
        c.cqi?.let { MeasurementValue("CQI", fmt(it)) },
        c.csiRsrp?.let { MeasurementValue("CSI-RSRP", fmt(it), "dBm") },
        c.csiRsrq?.let { MeasurementValue("CSI-RSRQ", fmt(it), "dB") },
        c.csiSinr?.let { MeasurementValue("CSI-SINR", fmt(it), "dB") },
        // Without a distance estimate, TA still deserves its own tile.
        c.ta?.takeIf { c.taDistanceMeters == null }?.let { MeasurementValue("TA", fmt(it), if (rat == Rat.NR) "µs" else null) },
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
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 12.dp),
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
    val servingRsrp = s.serving?.rsrp
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(groupShape(top = true, bottom = false)).background(Palette.surface)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.home_neighbours), style = MaterialTheme.typography.titleSmall, color = Palette.text, modifier = Modifier.weight(1f))
            TextButton(onClick = onShowAll) { Text(stringResource(R.string.home_all_cells, s.cells.size)) }
        }
        if (top.isEmpty()) {
            Text(
                stringResource(R.string.home_neighbours_none),
                modifier = Modifier.fillMaxWidth().clip(groupShape(top = false, bottom = true)).background(Palette.surface).padding(18.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
            return@Column
        }
        top.forEachIndexed { i, c ->
            Box(Modifier.fillMaxWidth().clip(groupShape(top = false, bottom = i == top.lastIndex)).background(Palette.surface).padding(horizontal = 18.dp, vertical = 6.dp)) {
                NeighbourRow(c, delta = servingRsrp?.let { c.rsrp?.minus(it) })
            }
        }
    }
}

/**
 * The latest cell change in one line, so a handover shows up on Home without opening Stats. A burst
 * of back-and-forth changes folds into one entry with its count, the same as on the Stats tab.
 */
@Composable
internal fun EventTicker(history: HistoryWindow) {
    val run = remember(history) { pingPongRuns(history.events.asReversed()).firstOrNull() } ?: return
    val e = run.latest
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.surface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tag(
            e.kind.code,
            when (e.kind) {
                CellEventKind.RAT -> Palette.wcdma
                CellEventKind.BAND -> Palette.lte
                else -> Palette.textDim
            },
        )
        Spacer(Modifier.width(10.dp))
        // One line whatever the width: the cells keep their place and the PCIs give way.
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = Palette.rat(e.from.rat))) { append("${e.from.band} ${fmt(e.from.pci)}") }
                withStyle(SpanStyle(color = Palette.textDim)) { append(if (run.count > 1) "  ⇄  " else "  →  ") }
                withStyle(SpanStyle(color = Palette.rat(e.to.rat), fontWeight = FontWeight.SemiBold)) { append("${e.to.band} ${fmt(e.to.pci)}") }
            },
            fontFamily = Numeric,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (run.count > 1) {
            Tag("×${run.count}", Palette.poor)
            Spacer(Modifier.width(8.dp))
        }
        Text(SimpleDateFormat("HH:mm", LocalLocale.current.platformLocale).format(Date(e.t)), fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}
