package dev.satotek.cellscope.ui.cells

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.telephony.Carriers
import dev.satotek.cellscope.data.visits.CellCsv
import dev.satotek.cellscope.data.visits.SiteExporter
import dev.satotek.cellscope.ui.components.shareFiles
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Shares what the list shows, filter and all: located sites for a map, or cells as a table. */
@Composable
internal fun ExportDialog(rows: List<LedgerRow>, isSites: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.visits_export_failed)
    var circles by rememberSaveable { mutableStateOf(true) }
    var busy by rememberSaveable { mutableStateOf(false) }
    val sites = rows.mapNotNull { r -> r.site?.takeIf { isSites && it.estimate != null } }

    fun export(mime: String, write: (File, String) -> List<File>) {
        busy = true
        // The dialog stays until the files are out, since closing it would cancel this scope.
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { write(File(context.cacheDir, "exports"), SiteExporter.timestamp()) } }
            result.fold(
                onSuccess = { shareFiles(context, it, mime) },
                onFailure = { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() },
            )
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isSites) R.string.visits_export_title else R.string.cells_export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (isSites) {
                        pluralStringResource(R.plurals.visits_export_body, sites.size, sites.size)
                    } else {
                        pluralStringResource(R.plurals.cells_export_body, rows.size, rows.size)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.textDim,
                )
                if (isSites) {
                    val ready = sites.isNotEmpty() && !busy
                    Row(Modifier.fillMaxWidth().clickable { circles = !circles }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = circles, onCheckedChange = { circles = it })
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.visits_export_circles), style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        onClick = { export(SiteExporter.MIME_KML) { dir, stamp -> listOf(SiteExporter.writeKml(dir, sites, circles, stamp)) } },
                        enabled = ready,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.visits_export_kml)) }
                    OutlinedButton(
                        onClick = { export(SiteExporter.MIME_GEOJSON) { dir, stamp -> listOf(SiteExporter.writeGeoJson(dir, sites, stamp)) } },
                        enabled = ready,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.visits_export_geojson)) }
                    OutlinedButton(
                        onClick = {
                            export("*/*") { dir, stamp ->
                                listOf(SiteExporter.writeKml(dir, sites, circles, stamp), SiteExporter.writeGeoJson(dir, sites, stamp))
                            }
                        },
                        enabled = ready,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.visits_export_both)) }
                } else {
                    Button(
                        onClick = {
                            export(CellCsv.MIME) { dir, stamp ->
                                val cells = rows.mapNotNull { r -> r.cell?.let { it to r.site } }
                                listOf(SiteExporter.writeCells(dir, CellCsv.build(cells) { Carriers.peek(it)?.name }, stamp))
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.cells_export_csv)) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
