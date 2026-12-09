package dev.satotek.cellscope.ui.more

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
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
import dev.satotek.cellscope.data.snapshot.SnapshotWriter
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.migration.StructuredMigrationState
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.StructuredMigrationWarningPanel
import dev.satotek.cellscope.ui.components.shareFiles
import dev.satotek.cellscope.ui.snapshot.SnapshotPreview
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SnapshotsPane(vm: MainViewModel?) {
    val resources = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val noSnapshots = remember { MutableStateFlow<List<SnapshotRecord>>(emptyList()) }
    val allRecords by (vm?.snapshots ?: noSnapshots).collectAsStateWithLifecycle()
    val idleMigration = remember { MutableStateFlow(StructuredMigrationState()) }
    val structuredMigration by (vm?.structuredMigrationState ?: idleMigration).collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm?.refreshSnapshots() }

    val items = remember(allRecords) {
        allRecords.map { rec -> rec to SnapshotWriter.resolveFile(context, rec.filePath) }
    }
    val recordByAbsPath = remember(items) {
        items.associate { (rec, file) -> file.absolutePath to rec }
    }
    val deletes = rememberPendingDeletes(
        delete = { f ->
            val rec = recordByAbsPath[f.absolutePath]
            if (vm != null && rec != null) {
                vm.deleteSnapshots(listOf(rec.filePath))
            } else {
                SnapshotWriter.delete(f)
            }
        },
        deleteMany = { fs ->
            if (vm != null) {
                val paths = fs.mapNotNull { recordByAbsPath[it.absolutePath]?.filePath }
                if (paths.isNotEmpty()) vm.deleteSnapshots(paths)
            } else {
                fs.forEach(SnapshotWriter::delete)
            }
        },
        onDone = {},
    )
    val visibleItems = items.filter { (_, file) -> file.absolutePath !in deletes.hidden }
    val files = visibleItems.map { it.second }
    val fmtT = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }
    var previewAt by remember { mutableStateOf<Int?>(null) }
    val copy: (File) -> Unit = { f ->
        val message = runCatching { SnapshotWriter.copyImage(context, f) }.fold(
            { resources.getString(R.string.snapshot_copied) },
            { resources.getString(R.string.snapshot_copy_failed) },
        )
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }
    val shareJson: (File) -> Unit = { f ->
        val rec = recordByAbsPath[f.absolutePath]
        if (rec != null) {
            scope.launch(Dispatchers.IO) {
                val _ = runCatching { SnapshotWriter.shareJson(context, rec, resources.getString(R.string.share)) }
            }
        }
    }

    FileListScaffold(
        files = files,
        totalBytes = files.sumOf { if (it.isFile) it.length() else 0L },
        deletes = deletes,
        deleteAllTitle = stringResource(R.string.confirm_delete_snapshot_title),
        onOpen = { f -> previewAt = files.indexOf(f) },
        onShare = { selected -> shareFiles(context, selected.filter { it.isFile }, "image/png") },
        banner = {
            if (structuredMigration.failedSnapshots.isNotEmpty()) {
                StructuredMigrationWarningPanel(structuredMigration.failedSnapshots)
                Spacer(Modifier.height(12.dp))
            }
        },
    ) { f, selected, clickable ->
        val rec = recordByAbsPath[f.absolutePath]
        val timeText = remember(rec, f) { fmtT.format(Date(rec?.t ?: f.lastModified())) }
        val summaryText = rec?.servingSummary?.ifBlank { f.name } ?: f.name
        val thumb = remember(f) { if (f.isFile) decodeThumb(f) else null }
        ListItem(
            supportingContent = {
                Text(summaryText, fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            },
            leadingContent = {
                Box(contentAlignment = Alignment.Center) {
                    if (thumb != null) {
                        Image(
                            thumb.asImageBitmap(),
                            null,
                            Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    if (selected) SelectedMark()
                }
            },
            trailingContent = {
                Row {
                    IconButton(onClick = { copy(f) }) {
                        Icon(Icons.Outlined.ContentCopy, stringResource(R.string.snapshot_copy_image), tint = Palette.textDim)
                    }
                    IconButton(onClick = { shareJson(f) }) {
                        Icon(Icons.Outlined.DataObject, "JSON", tint = Palette.textDim)
                    }
                }
            },
            modifier = clickable,
            colors = ListItemDefaults.colors(containerColor = rowColor(selected)),
        ) {
            Text(timeText, fontFamily = Numeric, fontSize = 13.sp)
        }
    }
    previewAt?.let { start ->
        SnapshotPreview(
            files = files,
            startIndex = start,
            title = { f -> fmtT.format(Date(recordByAbsPath[f.absolutePath]?.t ?: f.lastModified())) },
            onDismiss = { previewAt = null },
            onShare = { SnapshotWriter.share(context, it, resources.getString(R.string.share)) },
            onCopy = copy,
            onJson = shareJson,
            onDelete = { deletes.stage(it) },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FileListScaffold(
    files: List<File>,
    totalBytes: Long,
    deletes: PendingDeletes,
    deleteAllTitle: String,
    onOpen: (File) -> Unit,
    onShare: (List<File>) -> Unit,
    headerAction: @Composable () -> Unit = {},
    banner: @Composable () -> Unit = {},
    row: @Composable (file: File, selected: Boolean, clickable: Modifier) -> Unit,
) {
    var confirmAll by remember { mutableStateOf(false) }
    // Long-press starts a selection, as in Photos or Files; a tap then adds or removes a row
    // instead of opening it, and Back leaves the selection rather than the page.
    val selection = remember { mutableStateListOf<String>() }
    LaunchedEffect(files) { selection.retainAll(files.map { it.absolutePath }.toSet()) }
    val selecting = selection.isNotEmpty()
    val haptic = LocalHapticFeedback.current
    fun toggle(f: File) {
        if (!selection.remove(f.absolutePath)) selection += f.absolutePath
    }
    BackHandler(enabled = selecting) { selection.clear() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item {
                if (selecting) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val chosen = files.filter { it.absolutePath in selection }
                        IconButton(onClick = { selection.clear() }) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
                        Text(
                            pluralStringResource(R.plurals.selected_count, chosen.size, chosen.size),
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.text,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            selection.clear()
                            selection += files.map { it.absolutePath }
                        }) {
                            Icon(Icons.Outlined.SelectAll, stringResource(R.string.select_all))
                        }
                        IconButton(onClick = { onShare(chosen) }) { Icon(Icons.Outlined.Share, stringResource(R.string.share)) }
                        IconButton(onClick = {
                            deletes.stageAll(chosen)
                            selection.clear()
                        }) {
                            Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = Palette.poor)
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${files.size} · ${fmtSize(totalBytes)}", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            headerAction()
                            if (files.isNotEmpty()) {
                                TextButton(onClick = { confirmAll = true }) {
                                    Text(stringResource(R.string.delete_all), color = Palette.poor)
                                }
                            }
                        }
                    }
                }
            }
            item { banner() }
            if (files.isEmpty()) {
                item { Text("—", fontFamily = Numeric, color = Palette.textDim) }
            } else {
                item {
                    Panel(padding = 0.dp) {
                        files.forEachIndexed { i, f ->
                            key(f.absolutePath) {
                                val selected = f.absolutePath in selection
                                val clickable = Modifier.combinedClickable(
                                    onClick = { if (selecting) toggle(f) else onOpen(f) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        toggle(f)
                                    },
                                )
                                SwipeToDelete(onDelete = { deletes.stage(f) }) { row(f, selected, clickable) }
                                if (i != files.lastIndex) HorizontalDivider(color = Palette.outline)
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(deletes.snackbar, Modifier.align(Alignment.BottomCenter))
    }
    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text(deleteAllTitle) },
            text = { Text("${files.size} · ${fmtSize(totalBytes)}", fontFamily = Numeric) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmAll = false
                        deletes.deleteAll(files)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.poor),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.delete_all)) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun decodeThumb(file: File, maxPx: Int = 128): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    val largest = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
    while (largest / sample > maxPx * 2) sample *= 2
    return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun fmtSize(n: Long): String = when {
    n < 1000 -> "$n B"
    n < 1_000_000 -> String.format(Locale.US, "%.1f KB", n / 1000.0)
    else -> String.format(Locale.US, "%.1f MB", n / 1_000_000.0)
}
