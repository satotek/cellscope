package dev.satotek.cellscope.ui.more

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val fmtT = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val visible = remember(results) { results }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (structuredMigration.failedSpeed.isNotEmpty()) {
            item(key = "speed-migration-failed") {
                StructuredMigrationWarningPanel(structuredMigration.failedSpeed)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${visible.size}", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                if (visible.isNotEmpty()) {
                    TextButton(onClick = {
                        scope.launch {
                            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                            shareCsv(context, vm.writeSpeedCsv(dir))
                        }
                    }) { Text(stringResource(R.string.speed_share_csv)) }
                }
            }
        }
        if (visible.isEmpty()) {
            item { Text("—", fontFamily = Numeric, color = Palette.textDim) }
        } else {
            item {
                Panel(padding = 0.dp) {
                    visible.forEachIndexed { i, r ->
                        key(r.t) {
                            SwipeToDelete(onDelete = { vm.deleteSpeedResult(r) }) {
                                ListItem(
                                    supportingContent = {
                                        Text(
                                            "RTT ${r.minRttMs?.let { String.format(Locale.US, "%.0f", it) } ?: "—"} ms · ${r.rat} ${r.band} PCI ${r.pci ?: "—"} · ${r.rsrp ?: "—"} dBm",
                                            fontFamily = Numeric,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Palette.textDim,
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Palette.surface),
                                ) {
                                    Text(
                                        "${fmtT.format(Date(r.t))}  ▼ ${String.format(Locale.US, "%.1f", r.dlMbps)}  ▲ ${String.format(Locale.US, "%.1f", r.ulMbps)}",
                                        fontFamily = Numeric,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                            if (i != visible.lastIndex) HorizontalDivider(color = Palette.outline)
                        }
                    }
                }
            }
        }
    }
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
