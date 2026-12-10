package dev.satotek.cellscope.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.NoService
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSummary
import dev.satotek.cellscope.ui.components.CellFreshness
import dev.satotek.cellscope.ui.components.MeasurementValue
import dev.satotek.cellscope.ui.components.cellAgeSeconds
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.components.groupShape
import dev.satotek.cellscope.ui.components.noServiceLabel
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.util.Locale

/**
 * Every SIM but the one on show, each as a smaller copy of the serving card, so both lines of a
 * dual-SIM phone can be watched at once instead of by switching back and forth.
 */
@Composable
internal fun StandbySimCard(s: Snapshot, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        s.sims.filter { it.subId != s.sim?.subId }.forEach { sim -> StandbySim(sim, s.simSummaries[sim.subId], onSelect) }
    }
}

@Composable
private fun StandbySim(sim: SimInfo, sum: SimSummary?, onSelect: (Int) -> Unit) {
    val c = sum?.cell
    val noService = when (sum?.service) {
        "OUT_OF_SERVICE" -> NoService.OUT_OF_SERVICE
        "EMERGENCY_ONLY" -> NoService.EMERGENCY_ONLY
        "POWER_OFF" -> NoService.RADIO_OFF
        else -> null
    }
    val tiles = if (noService != null) emptyList() else standbyTiles(sum)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(groupShape(top = true, bottom = tiles.isEmpty())).background(Palette.surface)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(sim.label, sum?.operator?.takeIf { it != "—" && it != sim.label }).joinToString(" · "),
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onSelect(sim.subId) }) { Text(stringResource(R.string.standby_show)) }
            }
            if (noService != null) {
                Text(noServiceLabel(noService, compact = false), style = MaterialTheme.typography.bodyMedium, color = Palette.poor, modifier = Modifier.padding(end = 12.dp))
                return@Column
            }
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.Bottom) {
                val rsrp = sum?.rsrp
                Text(rsrp?.let { fmt(it) } ?: "—", fontFamily = Numeric, fontWeight = FontWeight.SemiBold, fontSize = 36.sp, lineHeight = 38.sp, color = Palette.rsrp(rsrp))
                Spacer(Modifier.width(4.dp))
                Text("dBm", style = MaterialTheme.typography.labelMedium, color = Palette.textDim, modifier = Modifier.padding(bottom = 6.dp))
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    val rat = Rat.entries.firstOrNull { it.name == sum?.rat } ?: c?.rat ?: Rat.UNKNOWN
                    Text(
                        listOfNotNull(sum?.rat?.takeUnless { it == "UNKNOWN" }, c?.bandLabel?.takeUnless { it == "—" }).joinToString(" ").ifEmpty { "—" },
                        fontFamily = Numeric,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.rat(rat),
                    )
                    c?.pci?.let { Text("PCI $it", fontFamily = Numeric, style = MaterialTheme.typography.labelSmall, color = Palette.textDim) }
                }
            }
            // A registration alone has no sample time: say what is missing rather than "age unknown".
            if (c != null && c.timestampNanos <= 0L) {
                Text(stringResource(R.string.standby_identity_only), style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(top = 4.dp, end = 12.dp))
            } else {
                // Fresh readings need no caption; an empty one would only pad the card.
                val age = cellAgeSeconds(c)
                if (c == null || age == null || age >= 30) CellFreshness(c, standby = true)
            }
        }
        MetricTiles(tiles, last = true)
    }
}

/** What the standby SIM's scan and signal callbacks give beyond RSRP; absent figures are left out. */
@Composable
private fun standbyTiles(sum: SimSummary?): List<MeasurementValue> {
    if (sum == null) return emptyList()
    val c = sum.cell
    val lte = c?.rat == Rat.LTE || sum.rat == "LTE"
    return listOfNotNull(
        sum.rsrq?.let { MeasurementValue("RSRQ", fmt(it), "dB", Palette.rsrq(it)) },
        sum.sinr?.let { MeasurementValue(if (lte) "RSSNR" else "SINR", fmt(it), "dB", Palette.sinr(it)) },
        c?.taDistanceMeters?.let {
            MeasurementValue(
                listOfNotNull(stringResource(R.string.dashboard_distance), c.ta?.let { ta -> "TA $ta" }).joinToString(" · "),
                if (it >= 1000) String.format(Locale.US, "%.2f", it / 1000) else it.toInt().toString(),
                if (it >= 1000) "km" else "m",
            )
        },
        sum.nrRsrp?.takeIf { sum.rat == "LTE" }?.let { MeasurementValue("NR RSRP", fmt(it), "dBm", Palette.rsrp(it)) },
        sum.neighbours.size.takeIf { it > 0 }?.let { MeasurementValue(stringResource(R.string.home_neighbours), "$it") },
    )
}
