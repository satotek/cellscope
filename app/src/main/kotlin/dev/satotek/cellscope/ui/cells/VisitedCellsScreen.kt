package dev.satotek.cellscope.ui.cells

import dev.satotek.cellscope.data.telephony.Carriers
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteExporter
import dev.satotek.cellscope.data.visits.SiteLocationEstimate
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import dev.satotek.cellscope.ui.components.KeyValueRow
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.StructuredMigrationWarningPanel
import dev.satotek.cellscope.ui.components.plmnWithCarrier
import dev.satotek.cellscope.ui.components.shareFiles
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class VisitsView { CELLS, SITES }

@Composable
fun VisitedCellsScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by vm.visitedCells.collectAsStateWithLifecycle()
    val rawSites by vm.visitedSites.collectAsStateWithLifecycle()
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()
    val failed by vm.visitStoreFailed.collectAsStateWithLifecycle()
    val structuredMigration by vm.structuredMigrationState.collectAsStateWithLifecycle()

    var view by rememberSaveable { mutableStateOf(VisitsView.SITES) }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var showMap by rememberSaveable { mutableStateOf(false) }
    var mapFocusKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showExport by rememberSaveable { mutableStateOf(false) }
    var includeCircles by rememberSaveable { mutableStateOf(true) }

    val allSites = remember(all, rawSites, gnbBits) { SiteSummaries.build(all, rawSites, gnbBits) }
    val estimatedSites = remember(allSites) { allSites.filter { it.estimate != null } }
    val estimateBySiteKey = remember(allSites) {
        allSites.mapNotNull { s -> s.estimate?.let { s.key to it } }.toMap()
    }

    val trimmed = query.trim()
    val cellRows = remember(all, trimmed, gnbBits) {
        if (trimmed.isEmpty()) {
            all
        } else {
            all.filter { e ->
                listOf(
                    e.plmn, e.rat, e.cellId.toString(), e.resolvedSiteId(gnbBits)?.toString().orEmpty(),
                    e.band, e.pci?.toString().orEmpty(), e.arfcn?.toString().orEmpty(),
                    e.note, e.simLabels.joinToString(),
                ).any { it.contains(trimmed, ignoreCase = true) }
            }
        }
    }
    val siteRows = remember(allSites, trimmed) {
        if (trimmed.isEmpty()) {
            allSites
        } else {
            allSites.filter { s ->
                listOfNotNull(
                    s.label,
                    s.plmn,
                    // Searching "au" or "docomo" should find the carrier's sites, not only "440-50".
                    Carriers.peek(s.plmn)?.name,
                    s.rat,
                    s.siteId.toString(),
                    s.bands.joinToString(),
                    s.pcis.joinToString(),
                    s.cellIds.joinToString(),
                    s.simLabels.joinToString(),
                ).any { it.contains(trimmed, ignoreCase = true) }
            }
        }
    }

    val date = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }
    val exportFailedMsg = stringResource(R.string.visits_export_failed)

    fun exportSites(mode: ExportMode) {
        val target = estimatedSites
        if (target.isEmpty()) return
        val circles = includeCircles
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "exports")
                    val stamp = SiteExporter.timestamp()
                    when (mode) {
                        ExportMode.KML -> listOf(SiteExporter.writeKml(dir, target, circles, stamp)) to SiteExporter.MIME_KML

                        ExportMode.GEOJSON -> listOf(SiteExporter.writeGeoJson(dir, target, stamp)) to SiteExporter.MIME_GEOJSON

                        ExportMode.BOTH -> listOf(
                            SiteExporter.writeKml(dir, target, circles, stamp),
                            SiteExporter.writeGeoJson(dir, target, stamp),
                        ) to "*/*"
                    }
                }
            }
            result.fold(
                onSuccess = { (files, mime) -> shareFiles(context, files, mime) },
                onFailure = { Toast.makeText(context, exportFailedMsg, Toast.LENGTH_SHORT).show() },
            )
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (view == VisitsView.SITES) R.string.visits_sites_disclaimer else R.string.visits_scope),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = view == VisitsView.SITES,
                        onClick = { view = VisitsView.SITES },
                        label = { Text(stringResource(R.string.visits_tab_sites, allSites.size)) },
                    )
                    FilterChip(
                        selected = view == VisitsView.CELLS,
                        onClick = { view = VisitsView.CELLS },
                        label = { Text(stringResource(R.string.visits_tab_cells, all.size)) },
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            mapFocusKey = null
                            showMap = true
                        },
                        enabled = estimatedSites.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.Map, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.visits_site_map))
                    }
                    OutlinedButton(
                        onClick = { showExport = true },
                        enabled = estimatedSites.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.FileDownload, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.visits_export_sites))
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.visits_search)) },
                )
                Text(
                    if (view == VisitsView.SITES) {
                        pluralStringResource(R.plurals.visits_sites_count, allSites.size, siteRows.size, allSites.size, estimatedSites.size)
                    } else {
                        pluralStringResource(R.plurals.cells_count, all.size, cellRows.size, all.size)
                    },
                    color = Palette.textDim,
                )
                if (failed) Text(stringResource(R.string.visits_failed), color = Palette.poor)
                if (structuredMigration.failedVisits.isNotEmpty()) {
                    StructuredMigrationWarningPanel(structuredMigration.failedVisits)
                }
            }
        }
        if (view == VisitsView.SITES) {
            if (siteRows.isEmpty()) {
                item(key = "sites-empty") {
                    Text(
                        stringResource(if (allSites.isEmpty()) R.string.visits_empty else R.string.visits_sites_empty),
                        color = Palette.textDim,
                    )
                }
            } else {
                items(siteRows, key = { "site:${it.key}" }) { summary ->
                    SiteCard(
                        s = summary,
                        date = date,
                        onShowMap = if (summary.estimate != null) {
                            {
                                mapFocusKey = summary.key
                                showMap = true
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        } else {
            if (cellRows.isEmpty()) {
                item(key = "cells-empty") {
                    Text(
                        stringResource(if (all.isEmpty()) R.string.visits_empty else R.string.cells_filter_empty),
                        color = Palette.textDim,
                    )
                }
            } else {
                items(cellRows, key = { it.key }) { entry ->
                    val est = entry.resolvedSiteId(gnbBits)?.let { estimateBySiteKey[VisitedSite.keyOf(entry.plmn, entry.rat, it)] }
                    VisitCard(entry, est, date, onEdit = {
                        editing = entry.key
                        note = entry.note
                    })
                }
            }
        }
    }

    if (editing != null) {
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.visits_note)) },
            text = {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    minLines = 3,
                    label = { Text(stringResource(R.string.visits_note)) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editing?.let { vm.setVisitNote(it, note) }
                    editing = null
                }) {
                    Text(stringResource(R.string.visits_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showExport) {
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text(stringResource(R.string.visits_export_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        pluralStringResource(R.plurals.visits_export_body, estimatedSites.size, estimatedSites.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.textDim,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { includeCircles = !includeCircles },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = includeCircles, onCheckedChange = { includeCircles = it })
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.visits_export_circles), style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        onClick = {
                            showExport = false
                            exportSites(ExportMode.KML)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.visits_export_kml)) }
                    OutlinedButton(
                        onClick = {
                            showExport = false
                            exportSites(ExportMode.GEOJSON)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.visits_export_geojson)) }
                    OutlinedButton(
                        onClick = {
                            showExport = false
                            exportSites(ExportMode.BOTH)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.visits_export_both)) }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showExport = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showMap && estimatedSites.isNotEmpty()) {
        SitesMapDialog(
            sites = estimatedSites,
            initialSiteKey = mapFocusKey,
            onDismiss = { showMap = false },
        )
    }
}

private enum class ExportMode { KML, GEOJSON, BOTH }

@Composable
private fun SiteCard(s: SiteSummary, date: SimpleDateFormat, onShowMap: (() -> Unit)?) {
    val mod = if (onShowMap != null) {
        Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.visits_site_show_on_map), onClick = onShowMap)
    } else {
        Modifier
    }
    Panel(mod) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                val bandsText = s.bands.ifEmpty { listOf("—") }.joinToString(" / ")
                Text("${s.label} · $bandsText", style = MaterialTheme.typography.titleMedium, color = Palette.text)
                val sub = listOfNotNull(
                    plmnWithCarrier(s.plmn),
                    s.rat,
                    s.simLabels.takeIf { it.isNotEmpty() }?.joinToString(),
                ).joinToString(" · ")
                Text(sub, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.visits_best_rsrp), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                Text(s.bestRsrp?.let { "$it dBm" } ?: "—", fontFamily = Numeric, color = Palette.rsrp(s.bestRsrp))
            }
        }
        Spacer(Modifier.height(8.dp))
        val est = s.estimate
        if (est != null) {
            KeyValueRow(
                stringResource(R.string.visits_site_coords),
                String.format(Locale.US, "%.5f, %.5f", est.lat, est.lon),
            )
            KeyValueRow(
                stringResource(R.string.visits_site_method),
                stringResource(
                    if (est.method == EstimationMethod.TA_MULTILATERATION) {
                        R.string.visits_method_ta
                    } else {
                        R.string.visits_method_centroid
                    },
                ),
            )
            KeyValueRow(
                stringResource(R.string.visits_site_confidence),
                "±${est.confidenceRadiusM.roundToInt()} m",
            )
            KeyValueRow(
                stringResource(R.string.visits_site_observations),
                if (est.taSampleCount > 0) "${est.observationCount} (TA: ${est.taSampleCount})" else "${est.observationCount}",
            )
        } else {
            val status = if (s.observationCount > 0) {
                stringResource(R.string.visits_site_obs_progress, s.observationCount, SiteLocationEstimator.MIN_OBSERVATIONS)
            } else {
                stringResource(R.string.visits_site_no_gps)
            }
            KeyValueRow(stringResource(R.string.visits_site_observations), status, vColor = Palette.textDim)
        }
        if (s.cellIds.isNotEmpty() || s.pcis.isNotEmpty()) {
            val pciText = s.pcis.ifEmpty { emptyList() }.joinToString(", ").ifEmpty { "—" }
            KeyValueRow(stringResource(R.string.visits_site_sectors), "${s.cellIds.size} · PCI $pciText")
        }
        if (s.firstSeen > 0L && s.lastSeen > 0L) {
            KeyValueRow(stringResource(R.string.visits_period), period(s.firstSeen, s.lastSeen, date))
        }
    }
}

@Composable
private fun VisitCard(
    e: VisitedCell,
    estimate: SiteLocationEstimate?,
    date: SimpleDateFormat,
    onEdit: () -> Unit,
) {
    Panel(Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.visits_note), onClick = onEdit)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("${e.rat} · ${e.band}", style = MaterialTheme.typography.titleMedium, color = Palette.text)
                Text("${plmnWithCarrier(e.plmn)} · ${e.simLabels.joinToString()}", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.visits_best_rsrp), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                Text(e.bestRsrp?.let { "$it dBm" } ?: "—", fontFamily = Numeric, color = Palette.rsrp(e.bestRsrp))
            }
        }
        Spacer(Modifier.height(8.dp))
        KeyValueRow(if (e.rat == "NR") "NCI" else "Cell ID", e.cellId.toString())
        KeyValueRow("PCI / ARFCN", "${e.pci ?: "—"} / ${e.arfcn ?: "—"}")
        KeyValueRow(stringResource(R.string.visits_count), e.visits.toString())
        KeyValueRow(stringResource(R.string.visits_period), period(e.firstSeen, e.lastSeen, date))
        if (estimate != null) {
            val methodShort = stringResource(
                if (estimate.method == EstimationMethod.TA_MULTILATERATION) {
                    R.string.visits_method_ta_short
                } else {
                    R.string.visits_method_centroid_short
                },
            )
            KeyValueRow(
                stringResource(R.string.visits_site_coords),
                String.format(
                    Locale.US,
                    "%.4f, %.4f · ±%d m (%s)",
                    estimate.lat,
                    estimate.lon,
                    estimate.confidenceRadiusM.roundToInt(),
                    methodShort,
                ),
            )
        }
        if (e.note.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(e.note, style = MaterialTheme.typography.bodyMedium, color = Palette.text)
        }
    }
}

private fun period(first: Long, last: Long, date: SimpleDateFormat): String {
    val a = date.format(Date(first))
    val b = date.format(Date(last))
    if (a == b) return a
    // Drop the parts the end shares with the start so the row stays on one line ("yyyy/MM/dd HH:mm").
    return when {
        a.take(10) == b.take(10) -> "$a – ${b.drop(11)}"
        a.take(4) == b.take(4) -> "$a – ${b.drop(5)}"
        else -> "$a – $b"
    }
}
