package dev.satotek.cellscope.ui.more

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.backup.AutoBackup
import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Export / restore of everything the app owns, through SAF so the archive lands outside the
 * app sandbox — the one place uninstalling does not reach.
 */
@Composable
internal fun BackupPane(vm: MainViewModel?) {
    val resources = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var measurementMode by rememberSaveable { mutableStateOf(MeasurementBackupMode.SESSIONS_ONLY) }
    var restoreSettings by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun fail(t: Throwable) = resources.getString(R.string.backup_failed, t.message ?: t.javaClass.simpleName)

    fun formatCounts(baseRes: Int, c: BackupArchive.Counts, includeSkipped: Boolean): String = buildString {
        append(
            resources.getString(
                baseRes,
                resources.getQuantityString(R.plurals.backup_sessions, c.sessions, c.sessions),
                resources.getQuantityString(R.plurals.backup_snapshots, c.snapshots, c.snapshots),
            ),
        )
        if (c.samples > 0) append(resources.getQuantityString(R.plurals.backup_non_session_samples, c.samples, c.samples))
        append(resources.getQuantityString(R.plurals.backup_visits, c.visits, c.visits))
        if (c.speedTests > 0) append(resources.getQuantityString(R.plurals.backup_speed_tests, c.speedTests, c.speedTests))
        if (includeSkipped && c.skipped > 0) {
            append(" · ")
            append(resources.getQuantityString(R.plurals.backup_skipped, c.skipped, c.skipped))
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupArchive.MIME)) { uri ->
        if (uri == null || vm == null) return@rememberLauncherForActivityResult
        busy = true
        message = null
        val mode = measurementMode
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = context.contentResolver.openOutputStream(uri) ?: error("openOutputStream")
                    out.use { vm.exportBackup(it, mode) }
                }
            }
            busy = false
            message = r.fold({ formatCounts(R.string.backup_exported, it, includeSkipped = false) }, ::fail)
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || vm == null) return@rememberLauncherForActivityResult
        busy = true
        message = null
        val withSettings = restoreSettings
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val inp = context.contentResolver.openInputStream(uri) ?: error("openInputStream")
                    inp.use { vm.importBackup(it, withSettings) }
                }
            }
            busy = false
            r.onSuccess { vm.onBackupRestored(it) }
            message = r.fold({ formatCounts(R.string.backup_imported, it, includeSkipped = true) }, ::fail)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Panel {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.backup_desc), fontSize = 13.sp, color = Palette.textDim)
            }
        }
        Panel {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.backup_measurements_title), style = MaterialTheme.typography.titleSmall, color = Palette.text)
                Text(stringResource(R.string.backup_measurements_summary), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                ModeChips(measurementMode, enabled = !busy) { measurementMode = it }
            }
        }
        Button(
            onClick = { exportLauncher.launch(BackupArchive.suggestedName()) },
            enabled = !busy && vm != null,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Outlined.Backup, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.backup_export))
        }
        Panel(padding = 0.dp) {
            ListItem(
                trailingContent = { Checkbox(checked = restoreSettings, onCheckedChange = { restoreSettings = it }) },
                modifier = Modifier.clickable { restoreSettings = !restoreSettings },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) {
                Text(stringResource(R.string.backup_restore_settings))
            }
        }
        OutlinedButton(
            onClick = { importLauncher.launch(arrayOf(BackupArchive.MIME, "application/octet-stream")) },
            enabled = !busy && vm != null,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Outlined.FileOpen, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.backup_import))
        }
        val note = if (busy) stringResource(R.string.backup_working) else message
        if (note != null) Text(note, fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        if (vm != null) AutoBackupPanel(vm)
    }
}

@Composable
private fun ModeChips(selected: MeasurementBackupMode, enabled: Boolean, onSelect: (MeasurementBackupMode) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            MeasurementBackupMode.NONE to R.string.backup_measurements_none,
            MeasurementBackupMode.SESSIONS_ONLY to R.string.backup_measurements_sessions,
            MeasurementBackupMode.ALL to R.string.backup_measurements_all,
        ).forEach { (mode, labelRes) ->
            FilterChip(
                selected = selected == mode,
                onClick = { onSelect(mode) },
                label = { Text(stringResource(labelRes)) },
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun AutoBackupPanel(vm: MainViewModel) {
    val state by vm.autoBackup.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver
    val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    fun setFolder(uri: Uri?) {
        val old = state.folder?.let(Uri::parse)
        if (uri != null) resolver.takePersistableUriPermission(uri, access)
        vm.setAutoBackupFolder(uri?.toString())
        // Android keeps a limited number of these; it may also have been revoked already.
        if (old != null && old != uri) {
            val _ = runCatching { resolver.releasePersistableUriPermission(old, access) }
        }
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) setFolder(uri) }
    val folder = state.folder
    Panel(padding = 0.dp) {
        ListItem(
            supportingContent = { Text(stringResource(R.string.auto_backup_summary, AutoBackup.KEEP)) },
            trailingContent = { Switch(checked = folder != null, onCheckedChange = null) },
            modifier = Modifier.toggleable(folder != null, role = Role.Switch) { on -> if (on) folderLauncher.launch(null) else setFolder(null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        ) {
            Text(stringResource(R.string.auto_backup_title))
        }
        if (folder != null) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.auto_backup_folder, folderName(folder)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.text,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { folderLauncher.launch(Uri.parse(folder)) }, enabled = !state.running) {
                        Text(stringResource(R.string.auto_backup_change))
                    }
                }
                ModeChips(state.mode, enabled = !state.running, onSelect = vm::setAutoBackupMode)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val last = state.lastSuccessAt
                        Text(
                            when {
                                state.running -> stringResource(R.string.backup_working)
                                last == null -> stringResource(R.string.auto_backup_none_yet)
                                else -> stringResource(R.string.auto_backup_last, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(last)))
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                        )
                        state.error?.takeIf { !state.running }?.let {
                            Text(stringResource(R.string.backup_failed, it), style = MaterialTheme.typography.bodySmall, color = Palette.poor)
                        }
                    }
                    TextButton(onClick = vm::runAutoBackup, enabled = !state.running) { Text(stringResource(R.string.auto_backup_now)) }
                }
            }
        }
    }
}

/** "primary:Backup/CellScope" reads as "Backup/CellScope"; a provider with opaque ids shows its id. */
private fun folderName(tree: String): String {
    val id = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(tree)) }.getOrNull() ?: return tree
    return id.substringAfter(':').ifEmpty { "/" }
}
