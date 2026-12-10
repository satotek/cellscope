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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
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
import dev.satotek.cellscope.monitor.MonitorFormatter
import dev.satotek.cellscope.ui.components.CellFreshness
import dev.satotek.cellscope.ui.components.GroupInner
import dev.satotek.cellscope.ui.components.MeasurementGrid
import dev.satotek.cellscope.ui.components.MeasurementValue
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.RatChip
import dev.satotek.cellscope.ui.components.RollingNumber
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.cellAgeSeconds
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.components.fmtBw
import dev.satotek.cellscope.ui.components.fmtMhz
import dev.satotek.cellscope.ui.components.groupShape
import dev.satotek.cellscope.ui.components.noServiceLabel
import dev.satotek.cellscope.ui.components.nrStatusLabel
import dev.satotek.cellscope.ui.theme.Code
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import dev.satotek.cellscope.ui.theme.Readout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TREND_WINDOW_MS = 5 * 60_000L

/**
 * The serving cell as one group of blocks: the reading and its band, five minutes of trend, every
 * figure the modem reported as a tile, and the identity folded away last. Identity numbers (NCI,
 * TAC, …) answer "which cell", not "how good"; values the modem never reported are left out instead
 * of filling the card with dashes, since which ones exist differs a lot between chipsets.
 */
@Composable
internal fun ServingHero(c: CellEntry?, s: Snapshot, history: HistoryWindow = HistoryWindow.EMPTY, pattern: Boolean = true, options: HomeCardOptions = HomeCardOptions.DEFAULT) {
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
        val tiles = reportedDetails(c, s, options.servingTiles)
        ReadingBlock(c, s, history, pattern, trend = options.servingTrend, closed = tiles.isEmpty() && !options.servingIdentity)
        MetricTiles(tiles, last = !options.servingIdentity)
        if (options.servingIdentity) {
            Column(Modifier.fillMaxWidth().clip(groupShape(top = false, bottom = true)).background(Palette.surface).padding(horizontal = 18.dp)) {
                IdentitySection(c, c.rat)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReadingBlock(c: CellEntry, s: Snapshot, history: HistoryWindow, pattern: Boolean, trend: Boolean, closed: Boolean) {
    val rat = c.rat
    val quality = c.rsrp?.let { LocalSignalThresholds.current.rsrpQuality(it) }
    // A breath of the quality colour, enough to tell good from poor across a room and not so much
    // that the reading on top of it has to compete with its own background.
    val ground = quality?.let { lerp(Palette.surface, Palette.quality(it), 0.07f) } ?: Palette.surface
    Box(Modifier.fillMaxWidth().clip(groupShape(top = true, bottom = closed)).background(ground)) {
        Column(Modifier.padding(18.dp)) {
            // The RAT chip names what this block is, so it takes the header's place instead of a
            // "Serving cell" caption on a line of its own.
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                RatChip(rat)
                val override = s.network.overrideNetworkType
                if (override != "NONE") {
                    Spacer(Modifier.width(8.dp))
                    Tag(override.replace("_", " "), Palette.accent)
                }
            }
            Spacer(Modifier.height(6.dp))
            // Unit and quality sit beside the number rather than under it, filling the gap that
            // used to run between the reading and the badge.
            Row(verticalAlignment = Alignment.CenterVertically) {
                RollingNumber(
                    value = c.rsrp,
                    text = fmt(c.rsrp),
                    style = TextStyle(fontFamily = Readout, fontWeight = FontWeight.SemiBold, fontSize = 72.sp, lineHeight = 72.sp),
                    color = Palette.rsrp(c.rsrp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("RSRP dBm", style = MaterialTheme.typography.bodySmall, color = Palette.textDim, maxLines = 1)
                    quality?.let { QualityPill(it) }
                    // Only an old or undated sample earns a caption, next to the figure it qualifies;
                    // the top-right corner belongs to the badge's arcs.
                    val age = cellAgeSeconds(c)
                    if (age == null || age >= 30) CellFreshness(c, standby = s.sim?.isDds == false, compact = true, noService = s.network.noService)
                }
                BandBadge(c, arcs = if (pattern) MonitorFormatter.signalLevel(c.rsrp, LocalSignalThresholds.current) else null)
            }
            // The trend under the reading instead of a gauge: the quality bands behind the line
            // already show where the value sits, and the line adds where it has been.
            if (trend) {
                Spacer(Modifier.height(10.dp))
                RsrpTrend(history.samples, Modifier.fillMaxWidth().height(64.dp))
            }
        }
    }
}

/**
 * Band and PCI in a scalloped badge: the one playful shape on the card, on the one thing that names
 * the cell. With [arcs] set, the badge stands for the site and four arcs fan out above it, as many
 * lit as the signal level, the way a phone's bars are read.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BandBadge(c: CellEntry, arcs: Int? = null) {
    val color = Palette.rat(c.rat)
    val lit = Palette.rsrp(c.rsrp).copy(alpha = 0.38f)
    val unlit = Palette.text.copy(alpha = 0.08f)
    Box(
        Modifier.size(84.dp).drawBehind {
            // Drawn past the badge's bounds on purpose; the card's own clip keeps it inside.
            if (arcs == null) return@drawBehind
            val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            repeat(4) { i ->
                val r = (50 + i * 8).dp.toPx()
                drawArc(
                    color = if (i < arcs) lit else unlit,
                    startAngle = -125f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2, r * 2),
                    style = stroke,
                )
            }
        }.clip(MaterialShapes.Cookie9Sided.toShape()).background(color.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(c.bandLabel, fontFamily = Numeric, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, color = color)
            Text("PCI ${fmt(c.pci)}", fontFamily = Numeric, style = MaterialTheme.typography.labelSmall, color = color)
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
 * Every reported figure the card is set to show as a tile, three to a row (two at large font scales). Tiles are the middle
 * of the serving group, so all their corners stay tight.
 */
@Composable
internal fun MetricTiles(values: List<MeasurementValue>, last: Boolean = false) {
    if (values.isEmpty()) return
    // With the identity section switched off the tiles end the card, so they take its round bottom.
    BoxWithConstraints(if (last) Modifier.clip(groupShape(top = false, bottom = true)) else Modifier) {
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
 * Five minutes of serving RSRP against the active thresholds, drawn as two quiet lines with their
 * values rather than tinted bands, which blur into one muddy colour on a dark card. Gaps (no
 * reading) break the line instead of joining across them. Until five minutes have been recorded,
 * a dotted lead-in fills the time before the first reading so the chart does not look empty.
 */
@Composable
private fun RsrpTrend(history: List<SignalSample>, modifier: Modifier) {
    val thresholds = LocalSignalThresholds.current
    val guide = Palette.textDim
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Palette.textDim, fontFamily = Numeric)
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
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            // Fit the range to the readings but always keep both thresholds in view, so the lines
            // stay meaningful whether the phone sits at -60 or -120.
            val values = points.mapNotNull { it.second }
            val minV = (minOf(values.minOrNull() ?: thresholds.rsrpFair, thresholds.rsrpFair) - 8).toFloat()
            val maxV = (maxOf(values.maxOrNull() ?: thresholds.rsrpGood, thresholds.rsrpGood) + 8).toFloat()
            fun y(v: Float) = size.height - ((v - minV) / (maxV - minV)).coerceIn(0f, 1f) * size.height
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            val labels = listOf(thresholds.rsrpGood, thresholds.rsrpFair).map { it to measurer.measure(fmt(it), labelStyle) }
            // The threshold values get a gutter of their own so the newest reading never sits on them.
            val plotWidth = size.width - (labels.maxOf { it.second.size.width } + 8.dp.toPx())
            var lastLabelY: Float? = null
            for ((t, label) in labels) {
                val ty = y(t.toFloat())
                drawLine(guide.copy(alpha = 0.35f), Offset(0f, ty), Offset(plotWidth, ty), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                // At large font scales the two values can meet; the line still shows, the lower value goes.
                if (lastLabelY != null && ty - lastLabelY < label.size.height * 0.85f) continue
                drawText(label, topLeft = Offset(size.width - label.size.width, ty - label.size.height / 2))
                lastLabelY = ty
            }
            if (lastT == null) return@Canvas
            val t0 = lastT - TREND_WINDOW_MS
            fun x(t: Long) = ((t - t0).toFloat() / TREND_WINDOW_MS) * plotWidth
            // Each unbroken run becomes a line and a fill that fades to nothing at the bottom.
            val runs = mutableListOf<MutableList<Offset>>()
            var open = false
            for ((t, v) in points) {
                if (v == null) {
                    open = false
                    continue
                }
                if (!open) runs += mutableListOf<Offset>()
                runs.last() += Offset(x(t), y(v.toFloat()))
                open = true
            }
            val first = runs.firstOrNull()?.firstOrNull()
            if (first != null && first.x > 8.dp.toPx()) {
                drawLine(guide.copy(alpha = 0.4f), Offset(0f, first.y), first, strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 5.dp.toPx())))
            }
            val fill = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0f)))
            for (run in runs) {
                val line = Path().apply { run.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                if (run.size > 1) {
                    val area = Path().apply {
                        addPath(line)
                        lineTo(run.last().x, size.height)
                        lineTo(run.first().x, size.height)
                        close()
                    }
                    drawPath(area, fill)
                }
                drawPath(line, lineColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            runs.lastOrNull()?.lastOrNull()?.let { drawCircle(lineColor, radius = 3.5.dp.toPx(), center = it) }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            val values = points.mapNotNull { it.second }
            val span = if (points.size > 1) points.last().first - points.first().first else 0L
            Text(
                when {
                    values.isEmpty() -> stringResource(R.string.home_trend_window)

                    // Say how long the figures cover until they cover the whole window.
                    span < TREND_WINDOW_MS - 10_000L -> stringResource(R.string.home_trend_summary_since, (span / 1000).toInt(), values.average().roundToInt(), values.min())

                    else -> stringResource(R.string.home_trend_summary, values.average().roundToInt(), values.min())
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
private fun reportedDetails(c: CellEntry, s: Snapshot, shown: Set<ServingTile>): List<MeasurementValue> {
    val rat = c.rat
    val bw = c.bandwidthKhz ?: s.network.cellBandwidthsKhz.firstOrNull()
    fun <T> T?.ifShown(tile: ServingTile): T? = this?.takeIf { tile in shown }
    return listOfNotNull(
        c.rsrq.ifShown(ServingTile.RSRQ)?.let { MeasurementValue("RSRQ", fmt(it), "dB", Palette.rsrq(it)) },
        c.sinr.ifShown(ServingTile.SINR)?.let { MeasurementValue(if (rat == Rat.LTE) "RSSNR" else "SINR", fmt(it), "dB", Palette.sinr(it)) },
        c.rssi.ifShown(ServingTile.RSSI)?.let { MeasurementValue("RSSI", fmt(it), "dBm") },
        c.dlMhz.ifShown(ServingTile.FREQUENCY)?.let { MeasurementValue(stringResource(R.string.dashboard_frequency), fmtMhz(it), "MHz") },
        bw.ifShown(ServingTile.BANDWIDTH)?.let { MeasurementValue(stringResource(R.string.dashboard_bandwidth), fmtBw(it).removeSuffix(" MHz"), "MHz") },
        c.taDistanceMeters.ifShown(ServingTile.DISTANCE)?.let {
            MeasurementValue(
                listOfNotNull(stringResource(R.string.dashboard_distance), c.ta?.let { ta -> "TA $ta" }).joinToString(" · "),
                if (it >= 1000) String.format(Locale.US, "%.2f", it / 1000) else it.toInt().toString(),
                if (it >= 1000) "km" else "m",
            )
        },
        c.cqi.ifShown(ServingTile.CQI)?.let { MeasurementValue("CQI", fmt(it)) },
        c.csiRsrp.ifShown(ServingTile.CSI)?.let { MeasurementValue("CSI-RSRP", fmt(it), "dBm") },
        c.csiRsrq.ifShown(ServingTile.CSI)?.let { MeasurementValue("CSI-RSRQ", fmt(it), "dB") },
        c.csiSinr.ifShown(ServingTile.CSI)?.let { MeasurementValue("CSI-SINR", fmt(it), "dB") },
        // Without a distance estimate, TA still deserves its own tile.
        c.ta?.takeIf { c.taDistanceMeters == null }.ifShown(ServingTile.DISTANCE)?.let { MeasurementValue("TA", fmt(it), if (rat == Rat.NR) "µs" else null) },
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
internal fun NetworkChips(s: Snapshot, shown: Set<NetworkChip> = NetworkChip.entries.toSet()) {
    val n = s.network
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        n.noService?.let {
            StatusChip(noServiceLabel(it, compact = true), on = false, warn = true)
            return@FlowRow
        }
        // The NR chip already says "NR SA" or "NR NSA"; the data RAT only adds something otherwise.
        n.dataNetworkType.takeIf { it != "—" && it != "NR" && NetworkChip.DATA_RAT in shown }?.let { StatusChip(it, on = null) }
        if (NetworkChip.NR in shown) StatusChip("NR ${nrStatusLabel(n.nrState, short = true)}", on = n.nrState == "CONNECTED" || n.nrState == "SA")
        n.usingCarrierAggregation?.takeIf { NetworkChip.CA in shown }?.let { StatusChip("CA", on = it) }
        n.isEnDcAvailable?.takeIf { NetworkChip.ENDC in shown }?.let { StatusChip("EN-DC", on = it) }
        n.vopsSupported?.takeIf { NetworkChip.VOPS in shown }?.let { StatusChip("VoPS", on = it) }
        n.imsRegistered?.takeIf { NetworkChip.IMS in shown }?.let { reg -> StatusChip(listOfNotNull("IMS", n.imsTransport.takeIf { reg }).joinToString(" · "), on = reg) }
        n.voNrEnabled?.takeIf { NetworkChip.VONR in shown }?.let { StatusChip("VoNR", on = it) }
        n.cellBandwidthsKhz.takeIf { it.isNotEmpty() && NetworkChip.BANDWIDTH in shown }?.let { bws ->
            StatusChip("${bws.joinToString("+") { fmtBw(it).removeSuffix(" MHz") }} MHz", on = null)
        }
        // Root and priv-app only; without them there is no chip rather than a permanent dash.
        n.nrAnchorPci?.takeIf { NetworkChip.ANCHOR in shown }?.let { StatusChip("${stringResource(R.string.dashboard_nr_anchor)} $it", on = null) }
        if (n.dataState != "CONNECTED" && n.dataState != "—") StatusChip(stringResource(R.string.dashboard_disconnected), on = false, warn = true)
        if (n.roaming && NetworkChip.ROAMING in shown) StatusChip(stringResource(R.string.home_roaming), on = null)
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
internal fun NeighboursCard(s: Snapshot, onShowAll: () -> Unit, count: Int = 3) {
    val top = s.neighbours.filter { it.rsrp != null }.sortedByDescending { it.rsrp }.take(count)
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
