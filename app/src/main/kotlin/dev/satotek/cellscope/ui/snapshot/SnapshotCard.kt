package dev.satotek.cellscope.ui.snapshot

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.model.ccLong
import dev.satotek.cellscope.data.model.ccSplit
import dev.satotek.cellscope.ui.components.fmtBw
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 4:5 is the tallest ratio feeds show uncropped, so the whole card survives being posted. */
const val SNAPSHOT_WIDTH_PX = 1080
const val SNAPSHOT_HEIGHT_PX = 1350

private val Pad = 48.dp
private val Gap = 28.dp
private val ChipShape = RoundedCornerShape(16.dp)
private val TileShape = RoundedCornerShape(24.dp)
private val OnColour = Color(0xFF04110B)

/**
 * The shareable card. The serving cell's strength is the headline; everything else is only drawn
 * when the modem reported it, because a grid of "—" reads as a broken app rather than a quiet
 * cell. The map takes whatever height is left, so optional rows push it smaller instead of
 * changing the image size.
 */
@Composable
fun SnapshotCard(
    s: Snapshot,
    map: ImageBitmap?,
    takenAt: Long,
    includeLocation: Boolean = true,
    includeDetails: Boolean = false,
    includeDevice: Boolean = true,
    lastSample: SignalSample? = null,
) {
    Column(
        Modifier.size(SNAPSHOT_WIDTH_PX.dp, SNAPSHOT_HEIGHT_PX.dp).background(Palette.bg).padding(Pad),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        Header(s, takenAt)
        Hero(s)
        IdentityChips(s)
        // One run of tiles, so a lone SINR does not leave a mostly empty row above the details.
        Tiles(primaryTiles(s, lastSample) + if (includeDetails) detailTiles(s, lastSample) else emptyList())
        CaBar(s)
        if (includeLocation) MapArea(s, map) else Spacer(Modifier.weight(1f))
        Footer(includeDevice)
    }
}

@Composable
private fun Header(s: Snapshot, takenAt: Long) {
    val n = s.network
    val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(takenAt))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(
                n.operatorName.takeIf { it != "—" } ?: n.simOperator,
                fontSize = 60.sp,
                fontWeight = FontWeight.Bold,
                color = Palette.text,
                lineHeight = 66.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(n.plmn.takeIf { it != "—" }, ts).joinToString(" · "),
                fontFamily = Numeric,
                fontSize = 28.sp,
                color = Palette.textDim,
            )
        }
        val (label, colour) = ratBadge(s)
        Text(
            label,
            fontSize = 34.sp,
            fontWeight = FontWeight.ExtraBold,
            color = OnColour,
            modifier = Modifier.padding(top = 8.dp).clip(CircleShape).background(colour).padding(horizontal = 28.dp, vertical = 10.dp),
        )
    }
}

/** NSA rides an LTE anchor, so the serving cell alone would call it "LTE"; the NR state knows better. */
@Composable
private fun ratBadge(s: Snapshot): Pair<String, Color> = when {
    s.network.nrState == "SA" -> "5G SA" to Palette.nr

    s.network.nrState == "CONNECTED" -> "5G NSA" to Palette.nr

    else -> when (val rat = s.serving?.rat ?: Rat.UNKNOWN) {
        Rat.LTE -> "4G LTE"
        Rat.NR -> "5G"
        Rat.WCDMA, Rat.TDSCDMA -> "3G"
        Rat.GSM -> "2G"
        Rat.UNKNOWN -> "—"
    }.let { it to Palette.rat(s.serving?.rat ?: Rat.UNKNOWN) }
}

@Composable
private fun Hero(s: Snapshot) {
    val rsrp = s.serving?.rsrp
    val quality = rsrp?.let { LocalSignalThresholds.current.rsrpQuality(it) }
    val colour = Palette.rsrp(rsrp)
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            // Proportional face and a real minus: in the mono face "-" is a full cell wide and
            // the number reads as "- 92".
            rsrp?.let { if (it < 0) "\u2212${-it}" else "$it" } ?: "—",
            fontSize = 190.sp,
            fontWeight = FontWeight.ExtraBold,
            color = colour,
            lineHeight = 170.sp,
            letterSpacing = (-6).sp,
        )
        Spacer(Modifier.width(28.dp))
        Column(Modifier.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("dBm RSRP", fontFamily = Numeric, fontSize = 30.sp, color = Palette.textDim)
            if (quality != null) {
                Text(
                    stringResource(quality.labelRes),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = colour,
                    modifier = Modifier.border(3.dp, colour, CircleShape).padding(horizontal = 22.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private val SignalQuality.labelRes: Int get() = when (this) {
    SignalQuality.GOOD -> R.string.quality_good
    SignalQuality.FAIR -> R.string.quality_fair
    SignalQuality.POOR -> R.string.quality_poor
}

@Composable
private fun IdentityChips(s: Snapshot) {
    val c = s.serving ?: return
    val bw = c.bandwidthKhz ?: s.root.physicalChannels.firstOrNull { it.isPrimary }?.dlKhz
    val chips = listOfNotNull(
        c.arfcn?.let { (if (c.rat == Rat.NR) "NR-ARFCN " else "EARFCN ") + it },
        c.pci?.let { "PCI $it" },
        c.tac?.let { "TAC $it" },
        bw?.let { fmtBw(it) },
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (c.bands.isNotEmpty()) Chip(c.bandLabel, Palette.rat(c.rat), bold = true)
        chips.forEach { Chip(it, Palette.text) }
    }
}

@Composable
private fun Chip(text: String, colour: Color, bold: Boolean = false) {
    Text(
        text,
        fontFamily = Numeric,
        fontSize = 30.sp,
        color = colour,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier.clip(ChipShape).background(Palette.surface).padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

private data class Tile(val label: String, val value: String, val colour: @Composable () -> Color)

private fun mbps(bps: Long?): String? = bps?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it / 1e6) }

private fun primaryTiles(s: Snapshot, last: SignalSample?): List<Tile> {
    val c = s.serving
    val rtt = last?.rttMs
    return listOfNotNull(
        c?.sinr?.let { v -> Tile("SINR", "$v dB") { Palette.sinr(v) } },
        mbps(last?.rxBps)?.let { Tile("↓ Mbps", it) { Palette.nr } },
        rtt?.let { v -> Tile("RTT", if (v < 0) "LOST" else "${v.toInt()} ms") { Palette.rtt(v, missing = Palette.text) } },
    )
}

private fun detailTiles(s: Snapshot, last: SignalSample?): List<Tile> {
    val c = s.serving
    val n = s.network
    return listOfNotNull(
        c?.rsrq?.let { v -> Tile("RSRQ", "$v dB") { Palette.rsrq(v) } },
        c?.cqi?.let { Tile("CQI", "$it") { Palette.text } },
        c?.ta?.let { ta ->
            val km = c.taDistanceMeters?.let { String.format(Locale.US, " · %.1f km", it / 1000) } ?: ""
            Tile("TA", "$ta$km") { Palette.text }
        },
        c?.gnbOrEnb?.let { Tile(if (c.rat == Rat.NR) "gNB" else "eNB", "$it") { Palette.text } },
        mbps(last?.txBps)?.let { Tile("↑ Mbps", it) { Palette.wcdma } },
        n.imsRegistered?.let { reg ->
            Tile("IMS", if (reg) listOfNotNull("REG", n.imsTransport).joinToString(" · ") else "no") { if (reg) Palette.good else Palette.text }
        },
        n.voNrEnabled?.let { Tile("VoNR", if (it) "on" else "off") { Palette.text } },
        s.neighbours.size.takeIf { it > 0 }?.let { Tile("Neighbours", "$it") { Palette.text } },
    )
}

/** Three to a row so the values stay big enough to read in a feed thumbnail. */
@Composable
private fun Tiles(tiles: List<Tile>) {
    if (tiles.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { t ->
                    Column(Modifier.weight(1f).clip(TileShape).background(Palette.surface).padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text(t.label, fontFamily = Numeric, fontSize = 24.sp, color = Palette.textDim)
                        Text(t.value, fontFamily = Numeric, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = t.colour(), maxLines = 1)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private data class Carrier(val rat: Rat, val band: String, val khz: Int?)

/**
 * Carrier aggregation drawn as one bar split by bandwidth, so "how much of my spectrum is n78" is
 * visible at a glance. A single carrier is the normal case and needs no bar.
 */
@Composable
private fun CaBar(s: Snapshot) {
    val pcc = s.root.physicalChannels
    val carriers = if (pcc.isNotEmpty()) {
        pcc.sortedByDescending { it.isPrimary }.map { Carrier(it.rat, it.bandLabel, it.dlKhz) }
    } else {
        (listOfNotNull(s.serving) + s.secondaries).map { Carrier(it.rat, it.bandLabel, it.bandwidthKhz) }
    }
    if (carriers.size < 2) return
    val (nLte, nNr) = if (pcc.isNotEmpty()) ccSplit(pcc) else carriers.count { it.rat != Rat.NR } to carriers.count { it.rat == Rat.NR }
    val total = carriers.sumOf { it.khz ?: 0 }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            listOfNotNull("CA", ccLong(nLte, nNr), total.takeIf { it > 0 }?.let { fmtBw(it) }).joinToString(" · "),
            fontFamily = Numeric,
            fontSize = 26.sp,
            color = Palette.textDim,
        )
        Row(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // Unknown widths share equally rather than vanishing; the carrier still exists.
            val fallback = (total / carriers.size).coerceAtLeast(1)
            carriers.forEach { c ->
                Box(Modifier.weight((c.khz ?: fallback).toFloat()).fillMaxHeight().background(Palette.rat(c.rat)), contentAlignment = Alignment.Center) {
                    Text(
                        listOfNotNull(c.band.takeIf { it != "—" }, c.khz?.let { "${it / 1000}" }).joinToString(" "),
                        fontFamily = Numeric,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = OnColour,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.MapArea(s: Snapshot, map: ImageBitmap?) {
    val box = Modifier.weight(1f).fillMaxWidth().clip(TileShape).background(Palette.surface)
    val coords = formatLocation(s.location, s.locationAccuracyM)
    Box(box) {
        if (map != null) {
            Image(map, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(
                Modifier.align(Alignment.Center).size(64.dp).clip(CircleShape).background(Palette.accent.copy(alpha = 0.25f)),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).border(5.dp, Palette.bg, CircleShape).clip(CircleShape).background(Palette.accent))
            }
            Overlay(coords, 26.sp, Modifier.align(Alignment.BottomStart))
            // Top corner: at the bottom it collides with the coordinates on a narrow map.
            Overlay(stringResource(R.string.map_attribution), 18.sp, Modifier.align(Alignment.TopEnd))
        } else {
            Text(coords, fontFamily = Numeric, fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Palette.textDim, modifier = Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun Overlay(text: String, size: TextUnit, modifier: Modifier) {
    Text(
        text,
        fontFamily = Numeric,
        fontSize = size,
        color = Color.White,
        modifier = modifier.padding(16.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
private fun Footer(includeDevice: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BrandMark(Modifier.size(40.dp))
        Spacer(Modifier.width(14.dp))
        Text("CellScope", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Palette.text)
        Spacer(Modifier.weight(1f))
        if (includeDevice) Text(Build.MODEL, fontFamily = Numeric, fontSize = 26.sp, color = Palette.textDim)
    }
}

/** A dot under two signal arcs, in the NR and LTE colours the rest of the app uses. */
@Composable
private fun BrandMark(modifier: Modifier) {
    val nr = Palette.nr
    val lte = Palette.lte
    Canvas(modifier) {
        val w = size.width
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
        val centre = Offset(w / 2, w * 0.72f)
        drawCircle(nr, radius = w * 0.1f, center = centre)
        listOf(0.27f to nr, 0.46f to lte).forEach { (r, colour) ->
            val rad = w * r
            drawArc(colour, 225f, 90f, false, Offset(centre.x - rad, centre.y - rad), Size(rad * 2, rad * 2), style = stroke)
        }
    }
}

internal fun formatLocation(loc: Pair<Double, Double>?, accuracyM: Float?): String {
    if (loc == null) return "—"
    val coord = String.format(Locale.US, "%.4f, %.4f", loc.first, loc.second)
    val acc = accuracyM?.takeIf { it > 0f }?.let { String.format(Locale.US, " · ±%.0f m", it) } ?: ""
    return coord + acc
}

/** Off-screen capture of [SnapshotCard] at its fixed pixel size. Density(1f) so 1 dp = 1 px. */
@Composable
fun SnapshotCaptureHost(
    snapshot: Snapshot,
    map: ImageBitmap?,
    takenAt: Long,
    includeLocation: Boolean = true,
    includeDetails: Boolean = false,
    includeDevice: Boolean = true,
    lastSample: SignalSample? = null,
    onCaptured: (ImageBitmap) -> Unit,
    onFailed: (String) -> Unit,
) {
    val graphicsLayer = rememberGraphicsLayer()
    val failed = stringResource(R.string.snapshot_failed)
    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1f)) {
        Box(
            Modifier
                .size(SNAPSHOT_WIDTH_PX.dp, SNAPSHOT_HEIGHT_PX.dp)
                .alpha(0.01f)
                .drawWithContent {
                    graphicsLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(graphicsLayer)
                },
        ) {
            CellScopeTheme(darkTheme = true) {
                SnapshotCard(snapshot, map, takenAt, includeLocation, includeDetails, includeDevice, lastSample)
            }
        }
    }
    LaunchedEffect(snapshot, map, takenAt, includeLocation, includeDetails, includeDevice, lastSample) {
        repeat(8) { withFrameNanos { } }
        runCatching {
            val img = graphicsLayer.toImageBitmap()
            if (img.width < 100 || img.height < 100) error(failed)
            img
        }.onSuccess(onCaptured).onFailure { onFailed(it.message ?: failed) }
    }
}
