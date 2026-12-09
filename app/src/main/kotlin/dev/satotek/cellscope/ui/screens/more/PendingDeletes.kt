package dev.satotek.cellscope.ui.screens.more

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.satotek.cellscope.BuildConfig
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal const val FILE_AUTHORITY = "${BuildConfig.APPLICATION_ID}.files"

/**
 * Gmail-style deletion: a swiped row leaves the list immediately, a snackbar offers undo, and the
 * entry is only unlinked once the snackbar is gone (or the pane is left with deletes still staged).
 */
internal class PendingDeletes(
    private val scope: CoroutineScope,
    val snackbar: SnackbarHostState,
    private val delete: (File) -> Unit,
    private val deleteMany: (List<File>) -> Unit,
    private val onDone: () -> Unit,
    private val deletedMsg: String,
    private val undoLabel: String,
) {
    val hidden = mutableStateListOf<String>()

    fun stage(f: File) {
        if (f.absolutePath in hidden) return
        hidden += f.absolutePath
        scope.launch {
            val r = snackbar.showSnackbar(deletedMsg, undoLabel, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) {
                hidden -= f.absolutePath
            } else if (f.absolutePath in hidden) {
                commit(f)
            }
        }
    }

    /** Several files behind one snackbar, so undo brings the whole selection back at once. */
    fun stageAll(fs: List<File>) {
        val paths = fs.map { it.absolutePath }.filter { it !in hidden }
        if (paths.isEmpty()) return
        hidden += paths
        scope.launch {
            val r = snackbar.showSnackbar(deletedMsg, undoLabel, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) hidden -= paths.toSet()
            else {
                val pending = paths.filter { it in hidden }.map(::File)
                hidden -= paths.toSet()
                if (pending.isNotEmpty()) {
                    deleteMany(pending)
                    onDone()
                }
            }
        }
    }

    fun commit(f: File) { delete(f); hidden -= f.absolutePath; onDone() }

    fun deleteAll(files: List<File>) {
        snackbar.currentSnackbarData?.dismiss()
        hidden.clear()
        if (files.isNotEmpty()) deleteMany(files)
        onDone()
    }

    fun flush() {
        val pending = hidden.map(::File)
        hidden.clear()
        if (pending.isNotEmpty()) deleteMany(pending)
    }
}

@Composable
internal fun rememberPendingDeletes(
    delete: (File) -> Unit,
    deleteMany: (List<File>) -> Unit = { fs -> fs.forEach(delete) },
    onDone: () -> Unit,
): PendingDeletes {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val deletedMsg = stringResource(R.string.deleted)
    val undoLabel = stringResource(R.string.undo)
    val pd = remember(delete, deleteMany) { PendingDeletes(scope, snackbar, delete, deleteMany, onDone, deletedMsg, undoLabel) }
    // Leaving the pane cancels the snackbar coroutine, so staged deletes must be carried out here.
    DisposableEffect(pd) { onDispose { pd.flush() } }
    return pd
}

/** End-to-start swipe reveals a red bin; the row itself is opaque so it covers the background while at rest. */
@Composable
internal fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.45f })
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onDelete() },
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(Palette.poor).padding(end = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = Color.White) }
        },
    ) { content() }
}

@Composable
internal fun rowColor(selected: Boolean) = if (selected) MaterialTheme.colorScheme.secondaryContainer else Palette.surface

@Composable
internal fun SelectedMark() =
    Icon(Icons.Filled.CheckCircle, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)

/** Sends several files in one share sheet; one file still goes out as a plain single send. */
internal fun shareFiles(context: android.content.Context, files: List<File>, mime: String) {
    if (files.isEmpty()) return
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, FILE_AUTHORITY, it) })
    val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    send.type = mime
    send.clipData = android.content.ClipData.newUri(context.contentResolver, files[0].name, uris[0]).apply {
        uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) }
    }
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share)))
}

@Composable
internal fun StructuredMigrationWarningPanel(failedFiles: List<String>) {
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.WarningAmber, null, tint = Palette.poor, modifier = Modifier.size(20.dp))
                Text(
                    stringResource(R.string.structured_migration_failed_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.poor,
                )
            }
            Text(
                stringResource(R.string.structured_migration_failed_body),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
            Text(
                failedFiles.joinToString("\n"),
                fontFamily = Mono,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.text,
            )
        }
    }
}
