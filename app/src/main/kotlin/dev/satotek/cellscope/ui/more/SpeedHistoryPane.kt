package dev.satotek.cellscope.ui.more

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import android.text.format.DateFormat
import java.util.Calendar
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.ui.components.FILE_AUTHORITY
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.StructuredMigrationWarningPanel
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SpeedHistoryPane(vm: MainViewModel, results: List<SpeedResult>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val structuredMigration by vm.structuredMigrationState.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val fmtT = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val fmtDay = remember(locale) { SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "yMMMdEEE"), locale) }
    // Times alone read as out of order once the list crosses midnight, so each day gets its own panel.
    val days = remember(results) { results.groupBy { startOfDay(it.t) }.toList() }
    var detail by remember { mutableStateOf<SpeedResult?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (structuredMigration.failedSpeed.isNotEmpty()) {
            item(key = "speed-migration-failed") {
                StructuredMigrationWarningPanel(structuredMigration.failedSpeed)
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    pluralStringResource(R.plurals.speed_count, results.size, results.size),
                    fontFamily = Numeric,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                )
                if (results.isNotEmpty()) {
                    TextButton(onClick = {
                        scope.launch {
                            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                            shareCsv(context, vm.writeSpeedCsv(dir))
                        }
                    }) { Text(stringResource(R.string.speed_share_csv)) }
                }
            }
        }
        if (results.isEmpty()) {
            item { Text("—", fontFamily = Numeric, color = Palette.textDim) }
        }
        days.forEach { (day, rows) ->
            item(key = "day-$day") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        fmtDay.format(Date(day)),
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.textDim,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    Panel(padding = 0.dp) {
                        rows.forEachIndexed { i, r ->
                            key(r.t) {
                                SwipeToDelete(onDelete = { vm.deleteSpeedResult(r) }) {
                                    SpeedRow(r, fmtT, onClick = { detail = r })
                                }
                                if (i != rows.lastIndex) HorizontalDivider(color = Palette.outline)
                            }
                        }
                    }
                }
            }
        }
    }
    detail?.let { r -> SpeedDetailDialog(r, locale, onDismiss = { detail = null }) }
}

@Composable
private fun SpeedRow(r: SpeedResult, fmtT: SimpleDateFormat, onClick: () -> Unit) {
    val route = if (r.viaCellular) "" else " · " + stringResource(R.string.speed_route_default_short)
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Text(fmtT.format(Date(r.t)), fontFamily = Numeric, style = MaterialTheme.typography.bodyMedium, color = Palette.textDim) },
        supportingContent = {
            Text(
                "${r.rat} ${r.band} · RSRP ${r.rsrp ?: "—"} dBm · RTT ${r.minRttMs?.let { fmt0(it) } ?: "—"} ms$route",
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Palette.surface),
    ) {
        Text(stringResource(R.string.speed_row_rates, fmt1(r.dlMbps), fmt1(r.ulMbps)), fontFamily = Numeric)
    }
}

@Composable
private fun SpeedDetailDialog(r: SpeedResult, locale: Locale, onDismiss: () -> Unit) {
    val stamp = remember(r.t, locale) {
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "yMMMdEEEHHmmss"), locale).format(Date(r.t))
    }
    val rows = buildList {
        add(stringResource(R.string.speed_download) to "${fmt1(r.dlMbps)} Mbps")
        add(stringResource(R.string.speed_upload) to "${fmt1(r.ulMbps)} Mbps")
        add(stringResource(R.string.speed_detail_rtt) to (r.minRttMs?.let { "${fmt0(it)} ms" } ?: "—"))
        add(stringResource(R.string.speed_detail_route) to stringResource(if (r.viaCellular) R.string.speed_route_cellular else R.string.speed_route_default))
        add("SIM" to (r.simLabel ?: r.subId?.let { "sub $it" } ?: "—"))
        add(stringResource(R.string.speed_detail_cell) to listOfNotNull(r.rat, r.band.takeIf { it.isNotBlank() }, r.pci?.let { "PCI $it" }).joinToString(" "))
        add("Cell ID" to (r.cellId?.toString() ?: "—"))
        add("RSRP" to (r.rsrp?.let { "$it dBm" } ?: "—"))
        add("SINR" to (r.sinr?.let { "$it dB" } ?: "—"))
        add(stringResource(R.string.speed_detail_location) to if (r.lat != null && r.lon != null) String.format(Locale.US, "%.5f, %.5f", r.lat, r.lon) else "—")
        add(stringResource(R.string.speed_server) to r.server.ifBlank { "—" })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stamp, style = MaterialTheme.typography.titleMedium, fontFamily = Numeric) },
        text = {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    rows.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.width(88.dp))
                            Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = Numeric, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

private fun fmt0(v: Double) = String.format(Locale.US, "%.0f", v)
private fun fmt1(v: Double) = String.format(Locale.US, "%.1f", v)

private fun startOfDay(t: Long): Long = Calendar.getInstance().run {
    timeInMillis = t
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
    timeInMillis
}

private fun shareCsv(context: android.content.Context, file: File) {
    val uri = FileProvider.getUriForFile(context, FILE_AUTHORITY, file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share)))
}
