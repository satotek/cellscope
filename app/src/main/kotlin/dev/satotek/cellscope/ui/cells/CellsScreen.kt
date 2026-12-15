package dev.satotek.cellscope.ui.cells

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import dev.satotek.cellscope.ui.LocalFabClearance
import dev.satotek.cellscope.ui.components.CellFreshness
import dev.satotek.cellscope.ui.components.KeyValueRow
import dev.satotek.cellscope.ui.components.LevelBar
import dev.satotek.cellscope.ui.components.MeasurementGrid
import dev.satotek.cellscope.ui.components.MeasurementValue
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.carrierName
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.components.fmtBw
import dev.satotek.cellscope.ui.components.fmtMhz
import dev.satotek.cellscope.ui.components.groupItemShape
import dev.satotek.cellscope.ui.components.standbyDdsLabel
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date

private fun cellKey(c: CellEntry) = "${c.rat}-${c.mcc}-${c.mnc}-${c.cellId}-${c.arfcn}-${c.pci}"

/** Matches [dev.satotek.cellscope.data.model.NbSample.key], so live cells can be found in history. */
private fun historyKey(c: CellEntry) = "${c.bandLabel}/${c.pci}"

private const val LOST_WINDOW_MS = 60_000L
private const val WEAK_DBM = -120

/** Within this margin of the serving cell a neighbour is a plausible next handover target. */
private const val CANDIDATE_DB = 3

/** Strength order in 3 dB steps, so a cell only moves when it really overtakes another. */
private const val SORT_STEP_DB = 3

private data class LostCell(val rat: Rat, val band: String, val pci: Int?, val rsrp: Int?, val lastSeen: Long)

/** Neighbours (and earlier serving cells) seen in the last minute that are no longer reported. */
private fun lostCells(history: List<SignalSample>, present: Set<String>): List<LostCell> {
    val lastT = history.lastOrNull()?.t ?: return emptyList()
    val seen = LinkedHashMap<String, LostCell>()
    for (sample in history.asReversed()) {
        if (sample.t < lastT - LOST_WINDOW_MS) break
        if (sample.passive) continue
        val serving = "${sample.band}/${sample.pci}"
        if (serving !in present && serving !in seen && sample.pci != null) {
            seen[serving] = LostCell(sample.rat, sample.band, sample.pci, sample.rsrp ?: sample.nrRsrp, sample.t)
        }
        for (nb in sample.neighbours) {
            if (nb.key !in present && nb.key !in seen && nb.pci != null) {
                seen[nb.key] = LostCell(nb.rat, nb.band, nb.pci, nb.rsrp, sample.t)
            }
        }
    }
    return seen.values.toList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CellsScreen(
    s: Snapshot,
    history: HistoryWindow = HistoryWindow.EMPTY,
    visitedCells: List<VisitedCell> = emptyList(),
    visitedSites: List<VisitedSite> = emptyList(),
    gnbBits: Int = 24,
) {
    // Held as state objects and read only inside CellSheetHost, so opening or closing the sheet
    // does not recompose the whole list in the frame the sheet's window goes away.
    val sheetKey = rememberSaveable { mutableStateOf<String?>(null) }
    val mapFocus = rememberSaveable { mutableStateOf<String?>(null) }
    val sites = remember(visitedCells, visitedSites, gnbBits) { SiteSummaries.build(visitedCells, visitedSites, gnbBits) }
    var band by rememberSaveable { mutableStateOf<String?>(null) }
    var hideWeak by rememberSaveable { mutableStateOf(false) }
    var byStrength by rememberSaveable { mutableStateOf(true) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Strength order moves rows as values change; pausing holds one scan still to read or compare.
    var frozen by remember { mutableStateOf<Pair<Snapshot, HistoryWindow>?>(null) }
    val view = frozen?.first ?: s
    val viewHistory = frozen?.second ?: history

    val standby = standbyDdsLabel(view) != null
    val secondary = view.secondaries.toSet()
    fun role(c: CellEntry) = when {
        c.isPrimary || (c.registered && c !in secondary) -> 0
        c in secondary -> 1
        else -> 2
    }
    val all = view.cells.distinctBy(::cellKey)
    val bands = all.flatMap { c ->
        c.bands.map {
            if (c.rat == Rat.NR) {
                "n$it"
            } else if (c.rat == Rat.LTE) {
                "B$it"
            } else {
                c.rat.label
            }
        }
    }
        .distinct().sortedWith(compareBy({ !it.startsWith("n") }, { it.drop(1).toIntOrNull() ?: Int.MAX_VALUE }))
    fun matches(bandLabel: String, pci: Int?, rsrp: Int?, keepAlways: Boolean): Boolean =
        (band == null || bandLabel.split("/").contains(band)) &&
            (query.isBlank() || pci?.toString()?.contains(query.trim()) == true) &&
            (keepAlways || !hideWeak || rsrp == null || rsrp >= WEAK_DBM)
    val visible = all.filter { matches(it.bandLabel, it.pci, it.rsrp, keepAlways = role(it) == 0) }
    val servingRsrp = view.serving?.rsrp
    val stable = compareBy<CellEntry> { it.rat.ordinal }.thenBy { it.arfcn ?: Int.MAX_VALUE }
        .thenBy { it.pci ?: Int.MAX_VALUE }.thenBy { it.cellId ?: Long.MAX_VALUE }
    val strongest = compareByDescending<CellEntry> { c -> c.rsrp?.let { Math.floorDiv(it, SORT_STEP_DB) } ?: Int.MIN_VALUE }
        .then(stable)
    val lost = lostCells(viewHistory.samples, all.map(::historyKey).toSet())
        .filter { matches(it.band, it.pci, it.rsrp, keepAlways = false) }
    val lastT = viewHistory.lastSample?.t

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalFabClearance.current),
        // Rows in a section join with tight seams; the section labels carry the space between groups.
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.tab_cells), style = MaterialTheme.typography.headlineLarge, color = Palette.text)
                    Text(
                        listOfNotNull(view.sim?.label, pluralStringResource(R.plurals.cells_count, all.size, visible.size, all.size)).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.textDim,
                    )
                }
                IconButton(onClick = {
                    searching = !searching
                    if (!searching) query = ""
                }) {
                    Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, stringResource(R.string.cells_search), tint = Palette.textDim)
                }
                IconButton(onClick = { frozen = if (frozen == null) s to history else null }) {
                    Icon(
                        if (frozen == null) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        stringResource(if (frozen == null) R.string.cells_pause else R.string.cells_resume),
                        tint = if (frozen == null) Palette.textDim else Palette.accent,
                    )
                }
            }
        }
        frozen?.let { (f, _) ->
            item(key = "paused") {
                val at = SimpleDateFormat("HH:mm:ss", LocalConfiguration.current.locales[0]).format(Date(f.lastUpdate))
                Text(
                    stringResource(R.string.cells_paused_at, at),
                    style = MaterialTheme.typography.labelLarge,
                    color = Palette.accent,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.accent.copy(alpha = 0.12f))
                        .clickable { frozen = null }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        if (searching) {
            item(key = "search") {
                OutlinedTextField(
                    query,
                    { v -> query = v.filter(Char::isDigit).take(4) },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.cells_search)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }
        item(key = "filter") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = band == null, onClick = { band = null }, label = { Text(stringResource(R.string.cells_all)) })
                bands.forEach { b -> FilterChip(selected = band == b, onClick = { band = if (band == b) null else b }, label = { Text(b) }) }
                FilterChip(selected = byStrength, onClick = { byStrength = !byStrength }, label = { Text(stringResource(R.string.cells_sort_strength)) })
                FilterChip(selected = hideWeak, onClick = { hideWeak = !hideWeak }, label = { Text(stringResource(R.string.cells_hide_weak, -WEAK_DBM)) })
            }
        }
        if (standby) {
            item(key = "standby") {
                Text(stringResource(R.string.sim_standby), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
        }
        listOf(R.string.cells_connected, R.string.cells_secondary, R.string.cell_neighbour).forEachIndexed { index, title ->
            val cells = visible.filter { role(it) == index }.sortedWith(if (byStrength && index == 2) strongest else stable)
            if (cells.isNotEmpty()) {
                item(key = "section-$index") {
                    SectionLabel(
                        "${stringResource(title)} · ${cells.size}",
                        trailing = if (index == 2 && servingRsrp != null) stringResource(R.string.cells_delta_hint) else null,
                        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    )
                }
                // Slide only: neighbours come and go on every scan, and fading each one in would make
                // the list shimmer, while a cell moving up the ranking is worth seeing move.
                itemsIndexed(cells, key = { _, c -> cellKey(c) }) { i, c ->
                    Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                        CellRow(
                            c,
                            shape = groupItemShape(i, cells.size),
                            role = index,
                            guessed = c in view.guessedSecondaries,
                            delta = if (index == 2) c.rsrp?.let { v -> servingRsrp?.let { v - it } } else null,
                            onOpen = { sheetKey.value = historyKey(c) },
                        )
                    }
                }
            }
        }
        if (lost.isNotEmpty() && lastT != null) {
            item(key = "lost-label") { SectionLabel("${stringResource(R.string.cells_lost)} · ${lost.size}") }
            itemsIndexed(lost, key = { _, it -> "lost-${it.band}/${it.pci}" }) { i, l ->
                LostRow(
                    l,
                    shape = groupItemShape(i, lost.size),
                    ageS = ((lastT - l.lastSeen) / 1000).toInt(),
                    onOpen = { sheetKey.value = "${l.band}/${l.pci}" },
                    modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                )
            }
        }
        if (visible.isEmpty()) {
            item(key = "empty") {
                if (all.isEmpty()) {
                    CellFreshness(null, standby, noService = view.network.noService)
                } else {
                    Text(stringResource(R.string.cells_filter_empty), color = Palette.textDim)
                }
            }
        }
    }
    CellSheetHost(sheetKey, mapFocus, viewHistory, all, lost, visitedCells, sites, gnbBits)
}

@Composable
private fun CellSheetHost(
    sheetKey: MutableState<String?>,
    mapFocus: MutableState<String?>,
    viewHistory: HistoryWindow,
    all: List<CellEntry>,
    lost: List<LostCell>,
    visitedCells: List<VisitedCell>,
    sites: List<SiteSummary>,
    gnbBits: Int,
) {
    sheetKey.value?.let { key ->
        val cell = all.firstOrNull { historyKey(it) == key }
        val rat = cell?.rat ?: lost.firstOrNull { "${it.band}/${it.pci}" == key }?.rat
            ?: if (key.startsWith("n")) Rat.NR else Rat.LTE
        val plmn = cell?.let { c -> if (c.mcc != null && c.mnc != null) "${c.mcc}-${c.mnc}" else null }
        val visit = if (cell?.cellId != null && plmn != null) visitedCells.firstOrNull { it.key == "$plmn:${cell.rat.name}:${cell.cellId}" } else null
        val siteId = cell?.gnbOrEnb ?: visit?.resolvedSiteId(gnbBits)
        val site = if (plmn != null && siteId != null) sites.firstOrNull { it.key == VisitedSite.keyOf(plmn, rat.name, siteId) } else null
        CellSheet(
            key = key,
            rat = rat,
            cell = cell,
            history = viewHistory,
            visit = visit,
            site = site,
            onShowSite = site?.takeIf { it.estimate != null }?.let { found ->
                {
                    sheetKey.value = null
                    mapFocus.value = found.key
                }
            },
            onDismiss = { sheetKey.value = null },
        )
    }
    mapFocus.value?.let { focus ->
        SitesMapDialog(sites = sites.filter { it.estimate != null }, initialSiteKey = focus, onDismiss = { mapFocus.value = null })
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.textDim, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Palette.textDim) }
    }
}

/**
 * One line per cell so a dozen neighbours fit on a screen and compare at a glance; a tap opens
 * the cell's record in a sheet. For neighbours the trailing figure is the gap to the serving cell, since that,
 * not the absolute value, decides whether a handover is near.
 */
@Composable
private fun CellRow(c: CellEntry, shape: Shape, role: Int, guessed: Boolean, delta: Int?, onOpen: () -> Unit) {
    val action = stringResource(R.string.cells_open_details)
    val candidate = delta != null && delta >= -CANDIDATE_DB
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (role == 0) Palette.surfaceHi else Palette.surface)
            .clickable(role = Role.Button, onClickLabel = action, onClick = onOpen)
            .padding(start = 0.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(28.dp).clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp)).background(Palette.rat(c.rat)))
            Spacer(Modifier.width(12.dp))
            Text(
                c.bandLabel,
                Modifier.width(64.dp),
                fontFamily = Numeric,
                fontWeight = FontWeight.Bold,
                color = Palette.rat(c.rat),
                maxLines = 1,
            )
            Text(
                "PCI ${fmt(c.pci)}",
                Modifier.width(76.dp),
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
                maxLines = 1,
            )
            LevelBar(c.rsrp, -140, -44, Palette.rsrp(c.rsrp), Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            Text(fmt(c.rsrp), fontFamily = Numeric, fontWeight = FontWeight.SemiBold, color = Palette.rsrp(c.rsrp))
            Box(Modifier.width(60.dp), contentAlignment = Alignment.CenterEnd) {
                when {
                    c.isPrimary -> Tag("PCC", Palette.nr)

                    role == 0 -> Tag(stringResource(R.string.cells_serving_tag), Palette.nr)

                    role == 1 -> Tag(if (guessed) "SCC?" else "SCC", Palette.lte)

                    delta != null -> Text(
                        signedDb(delta),
                        fontFamily = Numeric,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (candidate) FontWeight.Bold else FontWeight.Normal,
                        color = if (candidate) Palette.accent else Palette.textDim,
                    )
                }
            }
        }
    }
}

private fun signedDb(v: Int) = when {
    v > 0 -> "+$v dB"
    v < 0 -> "−${-v} dB"
    else -> "±0 dB"
}

/** Only what the modem reported, so a neighbour's details are not a column of dashes. */
@Composable
internal fun CellDetails(c: CellEntry, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val sinrLabel = if (c.rat == Rat.LTE) "RSSNR" else "SINR"
    val cellIdLabel = if (c.rat == Rat.NR) {
        "NCI"
    } else if (c.rat == Rat.LTE) {
        "ECI"
    } else {
        "CID"
    }
    val nodeLabel = if (c.rat == Rat.NR) "gNB" else "eNB"
    val plmn = if (c.mcc != null && c.mnc != null) "${c.mcc}-${c.mnc}" else null
    // The cell's own name can be the SIM's label (IIJ on docomo) or the digits again ("44050").
    val network = carrierName(plmn) ?: c.operator?.takeIf { it.isNotBlank() && it != "${c.mcc}${c.mnc}" && it != plmn }
    val identity = listOfNotNull(
        plmn?.let { "PLMN" to listOfNotNull(it, network).joinToString(" ") },
        c.cellId?.let { cellIdLabel to "$it (0x${it.toString(16)})" },
        c.gnbOrEnb?.let { nodeLabel to listOfNotNull("$it", c.sectorId?.let { s -> "/ $s" }).joinToString(" ") },
        c.tac?.let { "TAC" to "$it (0x${it.toString(16)})" },
        c.arfcn?.let {
            (
                if (c.rat == Rat.NR) {
                    "NR-ARFCN"
                } else if (c.rat == Rat.LTE) {
                    "EARFCN"
                } else {
                    "ARFCN"
                }
                ) to "$it"
        },
    )
    val copyText = (
        listOf("${c.rat.label} ${c.bandLabel}", "PCI ${fmt(c.pci)}") + identity.map { (k, v) -> "$k $v" } +
            listOfNotNull(c.rsrp?.let { "RSRP $it dBm" }, c.rsrq?.let { "RSRQ $it dB" }, c.sinr?.let { "$sinrLabel $it dB" })
        )
        .joinToString("\n")
    Column(modifier) {
        val measured = listOfNotNull(
            c.rsrq?.let { MeasurementValue("RSRQ", fmt(it), "dB", Palette.rsrq(it)) },
            c.sinr?.let { MeasurementValue(sinrLabel, fmt(it), "dB", Palette.sinr(it)) },
            c.rssi?.let { MeasurementValue("RSSI", fmt(it), "dBm") },
            c.dlMhz?.let { MeasurementValue(stringResource(R.string.dashboard_frequency), fmtMhz(it), "MHz") },
            c.ulMhz?.let { MeasurementValue(stringResource(R.string.cells_ul_frequency), fmtMhz(it), "MHz") },
            c.bandwidthKhz?.let { MeasurementValue(stringResource(R.string.dashboard_bandwidth), fmtBw(it).removeSuffix(" MHz"), "MHz") },
            c.ta?.let { MeasurementValue("TA", fmt(it), if (c.rat == Rat.NR) "µs" else null) },
            c.taDistanceMeters?.let { MeasurementValue(stringResource(R.string.dashboard_distance), it.toInt().toString(), "m") },
            c.cqi?.let { MeasurementValue("CQI", fmt(it)) },
            c.csiRsrp?.let { MeasurementValue("CSI-RSRP", fmt(it), "dBm") },
            c.csiSinr?.let { MeasurementValue("CSI-SINR", fmt(it), "dB") },
        )
        if (measured.isNotEmpty()) MeasurementGrid(measured)
        if (identity.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            identity.forEach { (k, v) -> KeyValueRow(k, v) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CellFreshness(c, compact = true) }
            TextButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("cell", copyText))) } }) {
                Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.cells_copy))
            }
        }
    }
}

@Composable
private fun LostRow(l: LostCell, shape: Shape, ageS: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(shape).background(Palette.surface.copy(alpha = 0.5f))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(20.dp).background(Palette.rat(l.rat).copy(alpha = 0.4f)))
        Spacer(Modifier.width(12.dp))
        Text(l.band, Modifier.width(64.dp), fontFamily = Numeric, color = Palette.textDim, maxLines = 1)
        Text("PCI ${fmt(l.pci)}", Modifier.weight(1f), fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        Text(l.rsrp?.let { "${fmt(it)} dBm" } ?: "—", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        Box(Modifier.width(60.dp), contentAlignment = Alignment.CenterEnd) {
            Text(stringResource(R.string.cells_lost_ago, ageS), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        }
    }
}
