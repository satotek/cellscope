package dev.satotek.cellscope.ui.cells

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteDay
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.ui.LocalFabClearance
import dev.satotek.cellscope.ui.components.KeyValueRow
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.TrackMap
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.components.groupItemShape
import dev.satotek.cellscope.ui.components.plmnWithCarrier
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Close enough to read the streets, however sure the estimate. */
private const val MINI_MAP_MIN_RADIUS_M = 250.0

/** Days a page lists before the rest is behind a button; a site at home has one for every day. */
private const val DAYS_SHOWN = 10

/** Everything known about one site: where it is, its cells, and the days it was used. */
@Composable
internal fun SitePage(
    vm: MainViewModel,
    site: SiteSummary,
    cells: List<VisitedCell>,
    here: Pair<Double, Double>?,
    onBack: () -> Unit,
    onOpenCell: (String) -> Unit,
    onShowOnSiteMap: () -> Unit,
    canOpenDay: (Long) -> Boolean,
    onOpenDay: (Long) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var resetting by rememberSaveable { mutableStateOf(false) }
    var allDays by rememberSaveable { mutableStateOf(false) }
    val cellKeys = cells.map { it.key }
    val days by produceState(emptyList<SiteDay>(), cellKeys.toSet()) { value = SiteDay.of(vm.cellDays(cellKeys)) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), tint = Palette.text) }
            Column(Modifier.weight(1f)) {
                Text(site.title, style = MaterialTheme.typography.titleLarge, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (site.name.isNotBlank()) Text(site.label, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, stringResource(R.string.site_edit), tint = Palette.textDim) }
            RecordMenu(
                onReset = { resetting = true }.takeIf { site.site != null },
                onDelete = { deleting = true },
            )
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp + LocalFabClearance.current),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "facts") {
                Panel(Modifier.padding(bottom = 10.dp)) {
                    if (site.note.isNotBlank()) {
                        Text(site.note, style = MaterialTheme.typography.bodyMedium, color = Palette.text)
                        Spacer(Modifier.height(8.dp))
                    }
                    KeyValueRow(stringResource(R.string.site_carrier), plmnWithCarrier(site.plmn))
                    KeyValueRow(stringResource(R.string.site_radio), (listOf(site.rat) + site.bands).joinToString(" · "))
                    KeyValueRow(stringResource(R.string.visits_best_rsrp), site.bestRsrp?.let { "$it dBm" } ?: "—", vColor = Palette.rsrp(site.bestRsrp))
                    KeyValueRow(stringResource(R.string.visits_count), site.visits.toString())
                    if (site.simLabels.isNotEmpty()) KeyValueRow("SIM", site.simLabels.joinToString())
                    Seen(site.firstSeen, site.lastSeen)
                }
            }
            item(key = "place") { PlacePanel(site, here, onShowOnSiteMap) }
            if (cells.isNotEmpty()) {
                item(key = "cells") { Heading("${stringResource(R.string.cells_section_cells)} · ${cells.size}") }
                itemsIndexed(cells, key = { _, c -> c.key }) { i, c ->
                    val sector = c.sectorId?.let { stringResource(R.string.site_sector, it) }
                    RecordRow(
                        title = "${c.band} · PCI ${fmt(c.pci)}",
                        sub = listOfNotNull(sector, shortWhen(c.lastSeen), c.note.takeIf { it.isNotBlank() }).joinToString(" · "),
                        rsrp = c.bestRsrp,
                        shape = groupItemShape(i, cells.size),
                        onClick = { onOpenCell(c.key) },
                    )
                }
            }
            if (days.isNotEmpty()) {
                val shown = if (allDays) days else days.take(DAYS_SHOWN)
                item(key = "days") {
                    Column {
                        Heading("${stringResource(R.string.site_days)} · ${days.size}")
                        RsrpByDay(days, Modifier.padding(bottom = 8.dp))
                    }
                }
                itemsIndexed(shown, key = { _, d -> "day:${d.day}" }) { i, d ->
                    DayRow(d, groupItemShape(i, shown.size), showCells = true, canOpen = canOpenDay(d.firstT)) { onOpenDay(d.firstT) }
                }
                if (days.size > shown.size) {
                    item(key = "more") { TextButton(onClick = { allDays = true }) { Text(stringResource(R.string.site_days_all)) } }
                }
            }
        }
    }

    if (editing) {
        NoteDialog(
            title = stringResource(R.string.site_edit),
            name = site.name,
            note = site.note,
            namePlaceholder = site.label,
            onDismiss = { editing = false },
        ) { name, note ->
            vm.setSiteLabel(site.key, name.orEmpty(), note)
            editing = false
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(R.string.site_delete_title),
            body = pluralStringResource(R.plurals.site_delete_body, cells.size, cells.size),
            action = stringResource(R.string.ledger_delete),
            onDismiss = { deleting = false },
        ) {
            deleting = false
            vm.deleteVisited(cellKeys.toSet(), site.key)
            onBack()
        }
    }
    if (resetting) {
        ConfirmDialog(
            title = stringResource(R.string.site_reset),
            body = stringResource(R.string.site_reset_body),
            action = stringResource(R.string.site_reset),
            onDismiss = { resetting = false },
        ) {
            resetting = false
            vm.resetSiteEstimate(site.key)
        }
    }
}

@Composable
private fun Seen(first: Long, last: Long) {
    val date = SimpleDateFormat("yyyy/MM/dd HH:mm", LocalConfiguration.current.locales[0])
    KeyValueRow(stringResource(R.string.cell_sheet_first_seen), date.format(Date(first)))
    KeyValueRow(stringResource(R.string.site_last_seen), date.format(Date(last)))
}

@Composable
private fun PlacePanel(site: SiteSummary, here: Pair<Double, Double>?, onShowOnMap: () -> Unit) {
    val est = site.estimate
    Panel(title = stringResource(R.string.visits_site_coords)) {
        if (est == null) {
            val need = SiteLocationEstimator.MIN_OBSERVATIONS
            LinearProgressIndicator(progress = { site.observationCount / need.toFloat() }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(
                if (site.observationsLeft > 0) {
                    pluralStringResource(R.plurals.site_observations_left, site.observationsLeft, site.observationsLeft)
                } else {
                    stringResource(R.string.site_no_estimate)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.textDim,
            )
        } else {
            SiteMiniMap(site, onShowOnMap)
            Spacer(Modifier.height(8.dp))
            if (here != null) {
                KeyValueRow(
                    stringResource(R.string.map_site_distance),
                    SiteMapGeoJson.formatDistance(SiteLocationEstimator.distanceMeters(here.first, here.second, est.lat, est.lon)),
                )
            }
            KeyValueRow(stringResource(R.string.site_coordinates), String.format(Locale.US, "%.5f, %.5f", est.lat, est.lon))
            KeyValueRow(stringResource(R.string.visits_site_confidence), "±${est.confidenceRadiusM.roundToInt()} m")
            KeyValueRow(
                stringResource(R.string.visits_site_method),
                stringResource(if (est.method == EstimationMethod.TA_MULTILATERATION) R.string.visits_method_ta else R.string.visits_method_centroid),
            )
            KeyValueRow(
                stringResource(R.string.visits_site_observations),
                if (est.taSampleCount > 0) "${est.observationCount} (TA: ${est.taSampleCount})" else "${est.observationCount}",
            )
        }
    }
}

/** Delete sits a step away from the edit button beside it, where a slip would cost a record. */
@Composable
private fun RecordMenu(onReset: (() -> Unit)?, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.ledger_menu), tint = Palette.textDim) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            if (onReset != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.site_reset)) },
                    leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                    onClick = {
                        open = false
                        onReset()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ledger_delete), color = Palette.poor) },
                leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = Palette.poor) },
                onClick = {
                    open = false
                    onDelete()
                },
            )
        }
    }
}

/** The site and its margin of error, as a picture: a tap opens the map that can be moved. */
@Composable
private fun SiteMiniMap(site: SiteSummary, onOpen: () -> Unit) {
    val est = site.estimate ?: return
    val around = remember(est) { SiteLocationEstimator.circlePolygon(est.lat, est.lon, est.confidenceRadiusM.coerceAtLeast(MINI_MAP_MIN_RADIUS_M)) }
    val open = stringResource(R.string.visits_site_show_on_map)
    Box(Modifier.fillMaxWidth().height(160.dp)) {
        TrackMap(
            points = emptyList(),
            events = emptyList(),
            selectedT = null,
            onSelect = {},
            modifier = Modifier.fillMaxSize(),
            resetKey = site.key,
            sites = listOf(site),
            selectedSiteKey = site.key,
            fitAlso = around,
            focus = est.lat to est.lon,
        )
        // Over the map, so a drag starting on it scrolls the page.
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = open, onClick = onOpen).semantics { contentDescription = open })
        Icon(
            Icons.Outlined.OpenInFull,
            null,
            Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Palette.surfaceHi).padding(6.dp).size(18.dp),
            tint = Palette.text,
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.textDim, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
}

@Composable
private fun RecordRow(title: String, sub: String, rsrp: Int?, shape: Shape, onClick: (() -> Unit)?, trailing: @Composable () -> Unit = {}) {
    val click = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Palette.surface).then(click).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontFamily = Numeric, fontWeight = FontWeight.SemiBold, color = Palette.text, maxLines = 1)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Palette.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(fmt(rsrp), fontFamily = Numeric, fontWeight = FontWeight.SemiBold, color = Palette.rsrp(rsrp))
        trailing()
    }
}

/** A day the site or cell was used; with a track still stored, the way to that day on the map. */
@Composable
private fun DayRow(d: SiteDay, shape: Shape, showCells: Boolean, canOpen: Boolean, onOpen: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val time = SimpleDateFormat("HH:mm", locale)
    val from = time.format(Date(d.firstT))
    val to = time.format(Date(d.lastT))
    val count = if (showCells) pluralStringResource(R.plurals.site_day_cells, d.cells, d.cells) else null
    RecordRow(
        title = LocalDate.ofEpochDay(d.day).format(DateTimeFormatter.ofPattern("yyyy/M/d (E)", locale)),
        sub = listOfNotNull(if (from == to) from else "$from – $to", count).joinToString(" · "),
        rsrp = d.bestRsrp,
        shape = shape,
        onClick = onOpen.takeIf { canOpen },
    ) {
        // Held open without the icon too, so the readings stay in one column.
        Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterEnd) {
            if (canOpen) Icon(Icons.Outlined.Map, stringResource(R.string.site_day_open), Modifier.size(20.dp), tint = Palette.accent)
        }
    }
}

/** One cell of the ledger: its identity, note and days. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CellRecordSheet(
    vm: MainViewModel,
    cell: VisitedCell,
    site: SiteSummary?,
    onOpenSite: (() -> Unit)?,
    canOpenDay: (Long) -> Boolean,
    onOpenDay: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val days by produceState(emptyList<SiteDay>(), cell.key) { value = SiteDay.of(vm.cellDays(listOf(cell.key))) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = Palette.bg,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${cell.band} · PCI ${fmt(cell.pci)}",
                    fontFamily = Numeric,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.headlineSmall,
                    color = ratColour(cell.rat),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, stringResource(R.string.visits_note), tint = Palette.textDim) }
                RecordMenu(onReset = null, onDelete = { deleting = true })
            }
            if (cell.note.isNotBlank()) Text(cell.note, color = Palette.text, modifier = Modifier.padding(bottom = 8.dp))
            KeyValueRow(stringResource(R.string.site_carrier), plmnWithCarrier(cell.plmn))
            KeyValueRow(if (cell.rat == "NR") "NCI" else "Cell ID", "${cell.cellId}")
            KeyValueRow("ARFCN", cell.arfcn?.toString() ?: "—")
            site?.let { KeyValueRow(stringResource(R.string.cell_sheet_site), it.title) }
            KeyValueRow(stringResource(R.string.visits_best_rsrp), cell.bestRsrp?.let { "$it dBm" } ?: "—", vColor = Palette.rsrp(cell.bestRsrp))
            KeyValueRow(stringResource(R.string.visits_count), cell.visits.toString())
            KeyValueRow("SIM", cell.simLabels.joinToString())
            Seen(cell.firstSeen, cell.lastSeen)
            if (onOpenSite != null) {
                OutlinedButton(onClick = onOpenSite, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.site_open)) }
            }
            if (days.isNotEmpty()) {
                Heading("${stringResource(R.string.site_days)} · ${days.size}")
                RsrpByDay(days, Modifier.padding(bottom = 8.dp))
                val shown = days.take(DAYS_SHOWN)
                shown.forEachIndexed { i, d ->
                    DayRow(d, groupItemShape(i, shown.size), showCells = false, canOpen = canOpenDay(d.firstT)) { onOpenDay(d.firstT) }
                }
            }
        }
    }
    if (editing) {
        NoteDialog(stringResource(R.string.visits_note), name = null, note = cell.note, onDismiss = { editing = false }) { _, note ->
            vm.setVisitNote(cell.key, note)
            editing = false
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(R.string.cell_delete_title),
            body = stringResource(R.string.cell_delete_body),
            action = stringResource(R.string.ledger_delete),
            onDismiss = { deleting = false },
        ) {
            deleting = false
            vm.deleteVisited(setOf(cell.key))
            onDismiss()
        }
    }
}

/** Edits a note and, unless [name] is null, a name above it. */
@Composable
private fun NoteDialog(
    title: String,
    name: String?,
    note: String,
    namePlaceholder: String = "",
    onDismiss: () -> Unit,
    onSave: (String?, String) -> Unit,
) {
    var newName by rememberSaveable { mutableStateOf(name) }
    var newNote by rememberSaveable { mutableStateOf(note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                newName?.let {
                    OutlinedTextField(
                        it,
                        { v -> newName = v },
                        singleLine = true,
                        label = { Text(stringResource(R.string.site_name)) },
                        placeholder = { Text(namePlaceholder) },
                    )
                }
                OutlinedTextField(newNote, { newNote = it }, minLines = 3, label = { Text(stringResource(R.string.site_note)) })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(newName, newNote) }) { Text(stringResource(R.string.visits_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ConfirmDialog(title: String, body: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(action, color = Palette.poor) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
