package dev.satotek.cellscope.ui.more

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.storage.migration.MigrationState
import dev.satotek.cellscope.ui.components.ExportSessionDialog
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.SaveRecentDialog
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.durationText
import dev.satotek.cellscope.ui.components.savedRangeMessage
import dev.satotek.cellscope.ui.components.shareFiles
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Gmail-style undoable delete for DB sessions. */
private class PendingSessionDeletes(
    private val scope: CoroutineScope,
    val snackbar: SnackbarHostState,
    private val onCommit: (List<Long>) -> Unit,
    private val deletedMsg: String,
    private val undoLabel: String,
) {
    private val staged = LinkedHashSet<Long>()
    val hidden = mutableStateListOf<Long>()

    fun stage(id: Long) = stageAll(listOf(id))

    fun stageAll(ids: List<Long>) {
        val added = ids.filter { it !in hidden }
        if (added.isEmpty()) return
        added.forEach {
            staged.add(it)
            hidden += it
        }
        val batch = added.toSet()
        scope.launch {
            val r = snackbar.showSnackbar(deletedMsg, undoLabel, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) {
                staged -= batch
                hidden -= batch
            } else {
                val toDelete = batch.filter { staged.remove(it) }
                hidden -= batch
                if (toDelete.isNotEmpty()) onCommit(toDelete)
            }
        }
    }

    fun deleteAll(ids: List<Long>) {
        snackbar.currentSnackbarData?.dismiss()
        val combined = LinkedHashSet<Long>().apply {
            addAll(staged)
            addAll(ids)
        }
        staged.clear()
        hidden.clear()
        if (combined.isNotEmpty()) onCommit(combined.toList())
    }

    fun flush() {
        val pending = staged.toList()
        staged.clear()
        hidden.clear()
        if (pending.isNotEmpty()) onCommit(pending)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LogsPane(
    vm: MainViewModel?,
    onOpenSession: (SessionRecord) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val noSessions = remember { MutableStateFlow<List<SessionRecord>>(emptyList()) }
    val allSessions by (vm?.sessions ?: noSessions).collectAsStateWithLifecycle()
    val noWrites = remember { MutableStateFlow(0L) }
    val lastWriteMs by (vm?.storageLastWriteMs ?: noWrites).collectAsStateWithLifecycle()
    val idleMigration = remember { MutableStateFlow(MigrationState()) }
    val migration by (vm?.migrationState ?: idleMigration).collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm?.refreshSessions() }
    LaunchedEffect(lastWriteMs) { if (lastWriteMs > 0L) vm?.refreshSessions() }

    val snackbar = remember { SnackbarHostState() }
    val deletedMsg = stringResource(R.string.deleted)
    val undoLabel = stringResource(R.string.undo)
    val deletes = remember(vm) {
        PendingSessionDeletes(
            scope = scope,
            snackbar = snackbar,
            onCommit = { ids -> if (ids.isNotEmpty()) vm?.deleteSessions(ids) },
            deletedMsg = deletedMsg,
            undoLabel = undoLabel,
        )
    }
    DisposableEffect(deletes) { onDispose { deletes.flush() } }

    val visibleSessions = allSessions.filter { it.id !in deletes.hidden }

    val selection = remember { mutableStateListOf<Long>() }
    LaunchedEffect(visibleSessions) { selection.retainAll(visibleSessions.map { it.id }.toSet()) }
    val selecting = selection.isNotEmpty()
    fun toggle(session: SessionRecord) {
        if (!selection.remove(session.id)) selection += session.id
    }
    BackHandler(enabled = selecting) { selection.clear() }

    var confirmAll by remember { mutableStateOf(false) }
    var showSaveRecent by remember { mutableStateOf(false) }
    var pendingExportIds by remember { mutableStateOf<List<Long>?>(null) }

    val fmtDay = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val fmtHms = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val fmtMdHm = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }

    // SAF picker: parses picked .csv / .jsonl directly into DB sessions on Dispatchers.IO.
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() || vm == null) return@rememberLauncherForActivityResult
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    val name = displayNameForUri(context, uri) ?: return@mapNotNull null
                    name to { context.contentResolver.openInputStream(uri) }
                }
            }
            val summary = vm.importLogStreams(items)
            val msg = when {
                summary.imported > 0 && summary.failed == 0 ->
                    resources.getQuantityString(R.plurals.log_import_done, summary.imported, summary.imported)

                summary.imported > 0 ->
                    resources.getString(R.string.log_import_partial, summary.imported, summary.failed)

                summary.skipped > 0 && summary.failed == 0 ->
                    resources.getString(R.string.log_import_already_present)

                else ->
                    resources.getString(R.string.log_import_failed)
            }
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(msg)
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                if (selecting) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val chosen = visibleSessions.filter { it.id in selection }
                        IconButton(onClick = { selection.clear() }) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
                        Text(
                            pluralStringResource(R.plurals.selected_count, chosen.size, chosen.size),
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.text,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            selection.clear()
                            selection += visibleSessions.map { it.id }
                        }) {
                            Icon(Icons.Outlined.SelectAll, stringResource(R.string.select_all))
                        }
                        IconButton(onClick = { pendingExportIds = chosen.map { it.id } }) {
                            Icon(Icons.Outlined.Share, stringResource(R.string.share))
                        }
                        IconButton(onClick = {
                            deletes.stageAll(chosen.map { it.id })
                            selection.clear()
                        }) {
                            Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = Palette.poor)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                pluralStringResource(R.plurals.session_count, visibleSessions.size, visibleSessions.size),
                                fontFamily = Numeric,
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.textDim,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (vm != null) {
                                    TextButton(onClick = { showSaveRecent = true }) {
                                        Icon(Icons.Outlined.Save, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.session_save_recent))
                                    }
                                    TextButton(onClick = { importLauncher.launch(arrayOf("text/*", "application/json", "application/octet-stream")) }) {
                                        Icon(Icons.Outlined.FileOpen, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.import_log))
                                    }
                                }
                                if (visibleSessions.isNotEmpty()) {
                                    TextButton(onClick = { confirmAll = true }) {
                                        Text(stringResource(R.string.delete_all), color = Palette.poor)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (migration.running) {
                item(key = "migrating") {
                    Panel {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val label = if (migration.total > 0) {
                                stringResource(R.string.log_migrating_progress, migration.completed, migration.total)
                            } else {
                                stringResource(R.string.log_migrating)
                            }
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = Palette.text)
                            if (migration.total > 0) {
                                LinearWavyProgressIndicator(
                                    progress = { migration.completed.toFloat() / migration.total.toFloat() },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }

            if (migration.failedFiles.isNotEmpty()) {
                item(key = "migration-failed") {
                    Panel {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Outlined.WarningAmber, null, tint = Palette.poor, modifier = Modifier.size(20.dp))
                                Text(
                                    stringResource(R.string.log_migration_failed_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Palette.poor,
                                )
                            }
                            Text(
                                stringResource(R.string.log_migration_failed_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.textDim,
                            )
                            Text(
                                migration.failedFiles.joinToString("\n"),
                                fontFamily = Numeric,
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.text,
                            )
                        }
                    }
                }
            }

            if (visibleSessions.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.logs_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.textDim,
                    )
                }
            } else {
                item(key = "sessions") {
                    Panel(padding = 0.dp) {
                        visibleSessions.forEachIndexed { i, s ->
                            key(s.id) {
                                val selected = s.id in selection
                                val clickable = Modifier.combinedClickable(
                                    onClick = { if (selecting) toggle(s) else onOpenSession(s) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        toggle(s)
                                    },
                                )
                                SwipeToDelete(onDelete = { deletes.stage(s.id) }) {
                                    val range = formatSessionRange(s, fmtDay, fmtHms, fmtMdHm)
                                    val duration = durationText(s.durationMs())
                                    val countText = pluralStringResource(R.plurals.session_samples_count, s.sampleCount, s.sampleCount)
                                    ListItem(
                                        supportingContent = {
                                            Text(
                                                "$range · $duration · $countText",
                                                fontFamily = Numeric,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Palette.textDim,
                                            )
                                        },
                                        leadingContent = if (selected) ({ SelectedMark() }) else null,
                                        trailingContent = {
                                            IconButton(onClick = { pendingExportIds = listOf(s.id) }) {
                                                Icon(Icons.Outlined.Share, stringResource(R.string.share), tint = Palette.textDim)
                                            }
                                        },
                                        modifier = clickable,
                                        colors = ListItemDefaults.colors(containerColor = rowColor(selected)),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(s.name, fontFamily = Numeric, fontSize = 13.sp)
                                            when {
                                                s.active -> Tag(stringResource(R.string.csv_recording), Palette.poor)
                                                s.kind == SessionKind.SAVED -> Tag(stringResource(R.string.session_kind_saved), Palette.accent)
                                                s.kind == SessionKind.AUTO -> Tag(stringResource(R.string.session_kind_auto), Palette.fair)
                                                else -> {}
                                            }
                                        }
                                    }
                                }
                                if (i != visibleSessions.lastIndex) HorizontalDivider(color = Palette.outline)
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text(stringResource(R.string.confirm_delete_log_title)) },
            text = { Text(pluralStringResource(R.plurals.confirm_delete_all_logs_body, visibleSessions.size, visibleSessions.size), fontFamily = Numeric) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmAll = false
                        deletes.deleteAll(visibleSessions.map { it.id })
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.poor),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.delete_all)) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (showSaveRecent && vm != null) {
        val alwaysRecord by vm.alwaysRecord.collectAsStateWithLifecycle()
        SaveRecentDialog(
            alwaysRecord = alwaysRecord,
            loadPreview = vm::previewFrom,
            onDismiss = { showSaveRecent = false },
            onSave = { startAt, endAt ->
                showSaveRecent = false
                scope.launch {
                    val saved = vm.saveFrom(startAt, endAt)
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(savedRangeMessage(resources, saved))
                }
            },
        )
    }

    pendingExportIds?.let { ids ->
        ExportSessionDialog(
            title = stringResource(R.string.session_export_title),
            body = pluralStringResource(R.plurals.session_export_body, ids.size, ids.size),
            onDismiss = { pendingExportIds = null },
            onExport = { format ->
                pendingExportIds = null
                if (vm == null) return@ExportSessionDialog
                scope.launch {
                    val dir = File(context.cacheDir, "exports")
                    val result = runCatching { vm.exportSessions(dir, ids, format) }
                    result.onSuccess { exported ->
                        if (format == ExportFormat.GPX && exported.gpsPoints == 0) {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(R.string.session_export_no_gps))
                            return@onSuccess
                        }
                        shareFiles(context, exported.files, format.mime)
                    }.onFailure {
                        snackbar.currentSnackbarData?.dismiss()
                        snackbar.showSnackbar(resources.getString(R.string.session_export_failed))
                    }
                }
            },
        )
    }
}

private fun formatSessionRange(
    s: SessionRecord,
    fmtDay: SimpleDateFormat,
    fmtHms: SimpleDateFormat,
    fmtMdHm: SimpleDateFormat,
): String {
    val startDate = Date(s.startT)
    val endT = s.endT ?: return "${fmtHms.format(startDate)} – …"
    val endDate = Date(endT)
    return if (fmtDay.format(startDate) == fmtDay.format(endDate)) {
        "${fmtHms.format(startDate)} – ${fmtHms.format(endDate)}"
    } else {
        "${fmtMdHm.format(startDate)} – ${fmtMdHm.format(endDate)}"
    }
}

private fun displayNameForUri(context: android.content.Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: uri.lastPathSegment?.substringAfterLast('/')
