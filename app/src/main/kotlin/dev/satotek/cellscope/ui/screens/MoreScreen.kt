package dev.satotek.cellscope.ui.screens

import androidx.compose.animation.EnterTransition
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.scaleOut
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import dev.satotek.cellscope.BuildConfig
import dev.satotek.cellscope.data.update.UpdateState
import dev.satotek.cellscope.data.update.InstallState
import dev.satotek.cellscope.data.update.NoteLine
import dev.satotek.cellscope.data.update.Releases
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Update
import android.content.Intent
import android.net.Uri
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import android.content.pm.ApplicationInfo
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.filled.CheckCircle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.snapshot.SnapshotWriter
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.data.replay.LogReader
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.data.storage.MigrationState
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StructuredMigrationState
import kotlinx.coroutines.flow.MutableStateFlow
import dev.satotek.cellscope.ui.components.ExportSessionDialog
import dev.satotek.cellscope.ui.components.KeyValueRow
import dev.satotek.cellscope.ui.components.labelRes
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.SaveRecentDialog
import dev.satotek.cellscope.ui.components.savedRangeMessage
import dev.satotek.cellscope.ui.screens.settings.SettingsScreen
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val FILE_AUTHORITY = "${BuildConfig.APPLICATION_ID}.files"

@Composable
fun MoreScreen(vm: MainViewModel, state: Snapshot, onExit: () -> Unit = {}) {
    val privApp by vm.privApp.collectAsStateWithLifecycle()
    MoreScreen(state, privApp, setup = { sec -> SettingsScreen(vm, state, sec) }, onExit = onExit, vm = vm)
}

@Composable
fun MoreScreen(state: Snapshot, privApp: PrivAppInstaller.State?, setup: @Composable (String) -> Unit = {}, onExit: () -> Unit = {}, vm: MainViewModel? = null) {
    var sub by rememberSaveable { mutableStateOf<String?>(null) }
    var replaySessionId by rememberSaveable { mutableStateOf<Long?>(null) }
    val noUpdate = remember { MutableStateFlow<UpdateState>(UpdateState.Unknown) }
    val update by (vm?.update ?: noUpdate).collectAsStateWithLifecycle()
    val autoOn = remember { MutableStateFlow(true) }
    val updateAuto by (vm?.updateAuto ?: autoOn).collectAsStateWithLifecycle()
    val idleInstall = remember { MutableStateFlow<InstallState>(InstallState.Idle) }
    val install by (vm?.install ?: idleInstall).collectAsStateWithLifecycle()
    val noSessions = remember { MutableStateFlow<List<SessionRecord>>(emptyList()) }
    val sessions by (vm?.sessions ?: noSessions).collectAsStateWithLifecycle()
    // Replay is a level below its log list, so it takes part in the direction like any other page.
    val page = MorePage(sub, if (sub == "logs") replaySessionId else null)
    val goBack: () -> Unit = { page.parent?.let { sub = it.sub; replaySessionId = it.replaySessionId } }

    // Seekable so the back gesture can drive the transition to the parent page by hand: the page
    // shrinks under the finger with the real parent behind it, and letting go finishes the same
    // transition rather than starting a new one.
    val pages = remember { SeekableTransitionState(page) }
    var backGesture by remember { mutableStateOf(false) }
    LaunchedEffect(page) {
        pages.animateTo(page)
        backGesture = false
    }
    PredictiveBackHandler(enabled = page.parent != null) { events ->
        val parent = page.parent ?: return@PredictiveBackHandler
        backGesture = true
        try {
            events.collect { pages.seekTo(it.progress, targetState = parent) }
            goBack()
        } catch (e: CancellationException) {
            pages.animateTo(page)
            backGesture = false
            throw e
        }
    }
    rememberTransition(pages, label = "more").AnimatedContent(
        transitionSpec = {
            if (backGesture) predictiveBack() else sharedAxisX(forward = targetState.depth > initialState.depth)
        },
    ) { shown ->
    Box(Modifier.fillMaxSize().background(Palette.bg)) {
    val s = shown.sub
    when {
        s == null -> MoreHome(update, onOpen = { sub = it }, onExit = onExit)
        s.startsWith("set:") -> {
            val sec = s.removePrefix("set:")
            val row = (settingsRows + toolsRows).firstOrNull { it.id == s }
            if (row != null) SubScreen(stringResource(row.title), onBack = goBack) { setup(sec) }
            else MoreHome(update, onOpen = { sub = it }, onExit = onExit)
        }
        else -> when (s) {
        "visits" -> SubScreen(stringResource(R.string.more_visits), onBack = goBack) { if (vm != null) VisitedCellsScreen(vm) }
        "stats" -> SubScreen(stringResource(R.string.tab_stats), onBack = goBack) { StatsScreen(state) }
        "speed" -> SubScreen(stringResource(R.string.speed_test), onBack = goBack) { if (vm != null) SpeedTestPane(vm, state) }
        "raw" -> SubScreen(stringResource(R.string.more_raw), onBack = goBack) { RawScreen(state, showTitle = false) }
        "logs" -> {
            val sessionId = shown.replaySessionId
            if (sessionId == null) {
                SubScreen(stringResource(R.string.more_logs), onBack = goBack) {
                    LogsPane(
                        vm = vm,
                        onOpenSession = { replaySessionId = it.id },
                    )
                }
            } else {
                val title = sessions.firstOrNull { it.id == sessionId }?.name ?: "#$sessionId"
                SubScreen(title, onBack = goBack) {
                    if (vm != null) {
                        ReplayScreen(sessionId, title) { id ->
                            LogReader.fromRecords(vm.loadSessionSamples(id).second)
                        }
                    }
                }
            }
        }
        "backup" -> SubScreen(stringResource(R.string.more_backup), onBack = goBack) { BackupPane(vm) }
        "snapshots" -> SubScreen(stringResource(R.string.more_snapshots), onBack = goBack) { SnapshotsPane(vm) }
        "about" -> SubScreen(stringResource(R.string.more_about), onBack = goBack) {
            AboutPane(state, privApp, onOpen = { sub = it }, update = update, updateAuto = updateAuto,
                onCheckUpdate = { vm?.checkForUpdates() }, onUpdateAuto = { vm?.setUpdateAuto(it) },
                install = install, canInstall = vm?.canInstallUpdates == true,
                onInstall = { vm?.installUpdate() }, onDismissInstall = { vm?.dismissInstall() })
        }
        "license" -> SubScreen(stringResource(R.string.about_license), onBack = goBack) { AssetTextPane("LICENSE") }
        "oss" -> SubScreen(stringResource(R.string.about_oss), onBack = goBack) { OssPane() }
        else -> MoreHome(update, onOpen = { sub = it }, onExit = onExit)
        }
    }
    }
    }
}

private data class MorePage(val sub: String?, val replaySessionId: Long?) {
    /** Where back goes from here; null on the More list itself. */
    val parent: MorePage? get() = when {
        sub == null -> null
        replaySessionId != null -> MorePage("logs", null)
        sub == "license" || sub == "oss" -> MorePage("about", null)
        else -> MorePage(null, null)
    }

    /** How far below the More list this page sits; deeper means a forward move. */
    val depth: Int get() = when {
        sub == null -> 0
        sub == "license" || sub == "oss" || replaySessionId != null -> 2
        else -> 1
    }
}

/**
 * Material's shared axis on X for a parent/child step: the child comes in from the side it will be
 * dismissed to, so opening and going back read as one axis rather than two unrelated cuts.
 */
/**
 * The system's predictive back look: the page shrinks under the finger with the parent already in
 * place behind it. The parent is drawn underneath (AnimatedContent puts the incoming page on top by
 * default) and each page has an opaque ground, so the two never show through each other. Linear,
 * because the gesture's progress is the clock here and easing would make the page lag the finger.
 */
private fun <S> AnimatedContentTransitionScope<S>.predictiveBack(): ContentTransform {
    val follow = tween<Float>(300, easing = LinearEasing)
    // The page stays opaque while the finger is down and only fades in the last stretch, after the
    // gesture has been committed, so the parent is seen around it rather than through it.
    val vanish = tween<Float>(90, delayMillis = 210, easing = LinearEasing)
    return ContentTransform(
        targetContentEnter = EnterTransition.None,
        initialContentExit = scaleOut(follow, targetScale = 0.85f) + fadeOut(vanish),
        targetContentZIndex = -1f,
    )
}

private fun <S> AnimatedContentTransitionScope<S>.sharedAxisX(forward: Boolean): ContentTransform {
    val sign = if (forward) 1 else -1
    val move = tween<IntOffset>(300, easing = FastOutSlowInEasing)
    return (slideInHorizontally(move) { sign * it / 10 } + fadeIn(tween(210, delayMillis = 90, easing = LinearOutSlowInEasing))) togetherWith
        (slideOutHorizontally(move) { -sign * it / 10 } + fadeOut(tween(90, easing = FastOutLinearInEasing)))
}

private data class MoreRow(val id: String, @param:StringRes val title: Int, val icon: ImageVector)

private val dataRows = listOf(
    MoreRow("visits", R.string.more_visits, Icons.Outlined.History),
    MoreRow("stats", R.string.tab_stats, Icons.Outlined.ShowChart),
    MoreRow("logs", R.string.more_logs, Icons.Outlined.Description),
    MoreRow("snapshots", R.string.more_snapshots, Icons.Outlined.PhotoLibrary),
)
/** Entries prefixed with "set:" route to SettingsScreen with the suffix as its section. */
private val settingsRows = listOf(
    MoreRow("set:measure", R.string.group_measure, Icons.Outlined.Tune),
    MoreRow("set:display", R.string.group_display, Icons.Outlined.Palette),
    MoreRow("set:privilege", R.string.group_privilege, Icons.Outlined.AdminPanelSettings),
    MoreRow("set:record", R.string.group_record, Icons.Outlined.Storage),
)
private val toolsRows = listOf(
    MoreRow("speed", R.string.speed_test, Icons.Outlined.Speed),
    MoreRow("set:radio", R.string.group_radio, Icons.Outlined.CellTower),
    MoreRow("raw", R.string.more_raw, Icons.Outlined.Terminal),
    MoreRow("backup", R.string.more_backup, Icons.Outlined.Backup),
)
private val aboutRows = listOf(
    MoreRow("about", R.string.more_about, Icons.Outlined.Info),
)

@Composable
private fun MoreHome(update: UpdateState, onOpen: (String) -> Unit, onExit: () -> Unit) {
    var confirmExit by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.tab_more), style = MaterialTheme.typography.headlineMedium, color = Palette.text) }
        if (update is UpdateState.Available) item {
            Panel(padding = 0.dp) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.update_available, update.latest.version), color = Palette.accent) },
                    supportingContent = { Text(stringResource(R.string.update_details)) },
                    leadingContent = { Icon(Icons.Outlined.SystemUpdate, null, tint = Palette.accent) },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim) },
                    modifier = Modifier.clickable { onOpen("about") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
        item { RowGroup(stringResource(R.string.more_data), dataRows, onOpen) }
        item { RowGroup(stringResource(R.string.more_setup), settingsRows, onOpen) }
        item { RowGroup(stringResource(R.string.more_tools), toolsRows, onOpen) }
        item { RowGroup(null, aboutRows, onOpen) }
        item {
            // Exit: the ViewModel is process-wide, so leaving via Home keeps polling; this actually stops it.
            Panel(padding = 0.dp) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.exit_app), color = Palette.poor) },
                    leadingContent = { Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = Palette.poor) },
                    modifier = Modifier.clickable { confirmExit = true },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text(stringResource(R.string.exit_app)) },
            text = { Text(stringResource(R.string.exit_body)) },
            confirmButton = { Button(onClick = { confirmExit = false; onExit() }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.exit_app)) } },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun RowGroup(title: String?, rows: List<MoreRow>, onOpen: (String) -> Unit) {
    Column {
        if (title != null) Text(title, style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
        Panel(padding = 0.dp) {
            rows.forEachIndexed { i, r ->
                ListItem(
                    headlineContent = { Text(stringResource(r.title)) },
                    leadingContent = { Icon(r.icon, null, tint = Palette.textDim) },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim) },
                    modifier = Modifier.clickable { onOpen(r.id) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                if (i != rows.lastIndex) HorizontalDivider(color = Palette.outline)
            }
        }
    }
}

@Composable
private fun SubScreen(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    // The system back gesture is handled once, predictively, by MoreScreen; this only draws the arrow.
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), tint = Palette.text) }
            Text(title, style = MaterialTheme.typography.titleLarge, color = Palette.text)
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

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
private fun LogsPane(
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
    fun toggle(session: SessionRecord) { if (!selection.remove(session.id)) selection += session.id }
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
                if (selecting) Row(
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
                    IconButton(onClick = { selection.clear(); selection += visibleSessions.map { it.id } }) {
                        Icon(Icons.Outlined.SelectAll, stringResource(R.string.select_all))
                    }
                    IconButton(onClick = { pendingExportIds = chosen.map { it.id } }) {
                        Icon(Icons.Outlined.Share, stringResource(R.string.share))
                    }
                    IconButton(onClick = { deletes.stageAll(chosen.map { it.id }); selection.clear() }) {
                        Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = Palette.poor)
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            pluralStringResource(R.plurals.session_count, visibleSessions.size, visibleSessions.size),
                            fontFamily = Mono,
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
                                fontFamily = Mono,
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
                                    onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); toggle(s) },
                                )
                                SwipeToDelete(onDelete = { deletes.stage(s.id) }) {
                                    val range = formatSessionRange(s, fmtDay, fmtHms, fmtMdHm)
                                    val duration = fmtDuration(s.durationMs())
                                    val countText = pluralStringResource(R.plurals.session_samples_count, s.sampleCount, s.sampleCount)
                                    ListItem(
                                        headlineContent = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(s.name, fontFamily = Mono, fontSize = 13.sp)
                                                when {
                                                    s.active -> Tag(stringResource(R.string.csv_recording), Palette.poor)
                                                    s.kind == SessionKind.SAVED -> Tag(stringResource(R.string.session_kind_saved), Palette.accent)
                                                    s.kind == SessionKind.AUTO -> Tag(stringResource(R.string.session_kind_auto), Palette.fair)
                                                    else -> {}
                                                }
                                            }
                                        },
                                        supportingContent = {
                                            Text(
                                                "$range · $duration · $countText",
                                                fontFamily = Mono,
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
                                    )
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
            text = { Text(pluralStringResource(R.plurals.confirm_delete_all_logs_body, visibleSessions.size, visibleSessions.size), fontFamily = Mono) },
            confirmButton = {
                Button(
                    onClick = { confirmAll = false; deletes.deleteAll(visibleSessions.map { it.id }) },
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
            onSave = { startAt ->
                showSaveRecent = false
                scope.launch {
                    val saved = vm.saveFrom(startAt)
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

private fun fmtDuration(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L)
    return when {
        sec >= 3600 -> String.format(Locale.US, "%dh %02dm", sec / 3600, (sec % 3600) / 60)
        sec >= 60 -> String.format(Locale.US, "%dm %02ds", sec / 60, sec % 60)
        else -> "${sec}s"
    }
}

private fun displayNameForUri(context: android.content.Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: uri.lastPathSegment?.substringAfterLast('/')

/**
 * Export / restore of everything the app owns, through SAF so the archive lands outside the
 * app sandbox — the one place uninstalling does not reach.
 */
@Composable
private fun BackupPane(vm: MainViewModel?) {
    val resources = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var measurementMode by rememberSaveable { mutableStateOf(MeasurementBackupMode.SESSIONS_ONLY) }
    var restoreSettings by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun fail(t: Throwable) = resources.getString(R.string.backup_failed, t.message ?: t.javaClass.simpleName)

    fun formatCounts(baseRes: Int, c: BackupArchive.Counts, includeSkipped: Boolean): String = buildString {
        append(resources.getString(baseRes, c.sessions, c.snapshots))
        if (c.samples > 0) append(resources.getString(R.string.backup_non_session_samples, c.samples))
        append(resources.getString(R.string.backup_visits, c.visits))
        if (c.speedTests > 0) append(resources.getString(R.string.backup_speed_tests, c.speedTests))
        if (includeSkipped && c.skipped > 0) {
            append(" · ")
            append(resources.getString(R.string.backup_skipped, c.skipped))
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupArchive.MIME)) { uri ->
        if (uri == null || vm == null) return@rememberLauncherForActivityResult
        busy = true; message = null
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
        busy = true; message = null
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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        MeasurementBackupMode.NONE to R.string.backup_measurements_none,
                        MeasurementBackupMode.SESSIONS_ONLY to R.string.backup_measurements_sessions,
                        MeasurementBackupMode.ALL to R.string.backup_measurements_all,
                    ).forEach { (mode, labelRes) ->
                        FilterChip(
                            selected = measurementMode == mode,
                            onClick = { measurementMode = mode },
                            label = { Text(stringResource(labelRes)) },
                            enabled = !busy,
                        )
                    }
                }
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
                headlineContent = { Text(stringResource(R.string.backup_restore_settings)) },
                trailingContent = { Checkbox(checked = restoreSettings, onCheckedChange = { restoreSettings = it }) },
                modifier = Modifier.clickable { restoreSettings = !restoreSettings },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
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
        if (note != null) Text(note, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}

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
                Text("${visible.size}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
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
            item { Text("—", fontFamily = Mono, color = Palette.textDim) }
        } else {
            item {
                Panel(padding = 0.dp) {
                    visible.forEachIndexed { i, r ->
                        key(r.t) {
                            SwipeToDelete(onDelete = { vm.deleteSpeedResult(r) }) {
                                ListItem(
                                    headlineContent = {
                                        Text(
                                            "${fmtT.format(Date(r.t))}  ▼ ${String.format(Locale.US, "%.1f", r.dlMbps)}  ▲ ${String.format(Locale.US, "%.1f", r.ulMbps)}",
                                            fontFamily = Mono, fontSize = 13.sp,
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            "RTT ${r.minRttMs?.let { String.format(Locale.US, "%.0f", it) } ?: "—"} ms · ${r.rat} ${r.band} PCI ${r.pci ?: "—"} · ${r.rsrp ?: "—"} dBm",
                                            fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim,
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Palette.surface),
                                )
                            }
                            if (i != visible.lastIndex) HorizontalDivider(color = Palette.outline)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SnapshotsPane(vm: MainViewModel?) {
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
                runCatching { SnapshotWriter.shareJson(context, rec, resources.getString(R.string.share)) }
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
            headlineContent = { Text(timeText, fontFamily = Mono, fontSize = 13.sp) },
            supportingContent = {
                Text(summaryText, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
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
        )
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

/**
 * Gmail-style deletion: a swiped row leaves the list immediately, a snackbar offers undo, and the
 * entry is only unlinked once the snackbar is gone (or the pane is left with deletes still staged).
 */
private class PendingDeletes(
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
private fun rememberPendingDeletes(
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
    fun toggle(f: File) { if (!selection.remove(f.absolutePath)) selection += f.absolutePath }
    BackHandler(enabled = selecting) { selection.clear() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item {
                if (selecting) Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val chosen = files.filter { it.absolutePath in selection }
                    IconButton(onClick = { selection.clear() }) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
                    Text(pluralStringResource(R.plurals.selected_count, chosen.size, chosen.size), style = MaterialTheme.typography.titleSmall,
                        color = Palette.text, modifier = Modifier.weight(1f))
                    IconButton(onClick = { selection.clear(); selection += files.map { it.absolutePath } }) {
                        Icon(Icons.Outlined.SelectAll, stringResource(R.string.select_all))
                    }
                    IconButton(onClick = { onShare(chosen) }) { Icon(Icons.Outlined.Share, stringResource(R.string.share)) }
                    IconButton(onClick = { deletes.stageAll(chosen); selection.clear() }) {
                        Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = Palette.poor)
                    }
                } else Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("${files.size} · ${fmtSize(totalBytes)}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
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
            item { banner() }
            if (files.isEmpty()) {
                item { Text("—", fontFamily = Mono, color = Palette.textDim) }
            } else {
                item {
                    Panel(padding = 0.dp) {
                        files.forEachIndexed { i, f ->
                            key(f.absolutePath) {
                                val selected = f.absolutePath in selection
                                val clickable = Modifier.combinedClickable(
                                    onClick = { if (selecting) toggle(f) else onOpen(f) },
                                    onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); toggle(f) },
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
            text = { Text("${files.size} · ${fmtSize(totalBytes)}", fontFamily = Mono) },
            confirmButton = {
                Button(
                    onClick = { confirmAll = false; deletes.deleteAll(files) },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.poor),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.delete_all)) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun rowColor(selected: Boolean) = if (selected) MaterialTheme.colorScheme.secondaryContainer else Palette.surface

@Composable
private fun SelectedMark() =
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

/** End-to-start swipe reveals a red bin; the row itself is opaque so it covers the background while at rest. */
@Composable
private fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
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

private fun decodeThumb(file: File, maxPx: Int = 128): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    val largest = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
    while (largest / sample > maxPx * 2) sample *= 2
    return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** Publication facts in one place; strings.xml stays for translatable labels only. */
object AppInfo {
    const val AUTHOR = "satotek"
    const val AUTHOR_URL = "https://satotek.dev"
    const val SOURCE_URL = "https://github.com/satotek/cellscope"
    const val LICENSE = "MIT"
    const val COPYRIGHT = "© 2026 satotek"
}

@Composable
private fun AboutPane(
    state: Snapshot, privApp: PrivAppInstaller.State?, onOpen: (String) -> Unit,
    update: UpdateState = UpdateState.Unknown, updateAuto: Boolean = true,
    onCheckUpdate: () -> Unit = {}, onUpdateAuto: (Boolean) -> Unit = {},
    install: InstallState = InstallState.Idle, canInstall: Boolean = false,
    onInstall: () -> Unit = {}, onDismissInstall: () -> Unit = {},
) {
    val context = LocalContext.current
    val pkgInfo = remember {
        runCatching {
            val pm = context.packageManager
            pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        }.getOrNull()
    }
    val version = pkgInfo?.versionName ?: "—"
    val code = pkgInfo?.longVersionCode ?: 0L
    val icon = remember { runCatching { context.packageManager.getApplicationIcon(context.packageName).toBitmap(192, 192).asImageBitmap() }.getOrNull() }
    val debug = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val ksu = when (privApp) {
        PrivAppInstaller.State.ACTIVE -> stringResource(R.string.privapp_active)
        PrivAppInstaller.State.PENDING_REBOOT -> stringResource(R.string.privapp_pending_reboot)
        PrivAppInstaller.State.PENDING_REMOVAL -> stringResource(R.string.privapp_pending_removal)
        PrivAppInstaller.State.NOT_INSTALLED -> stringResource(R.string.privapp_inactive)
        null -> if (state.privilege == PrivilegeLevel.PRIV_APP) stringResource(R.string.privapp_active) else stringResource(R.string.privapp_inactive)
    }
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Image(icon, null, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)))
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("CellScope", style = MaterialTheme.typography.headlineSmall, color = Palette.text)
                    Text(
                        "$version ($code) · ${stringResource(if (debug) R.string.build_debug else R.string.build_release)}",
                        fontFamily = Mono, fontSize = 13.sp, color = Palette.textDim,
                    )
                    Text(AppInfo.COPYRIGHT, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                }
            }
        }
        item {
            Panel {
                KeyValueRow(stringResource(R.string.about_privilege), stringResource(state.privilege.labelRes()))
                KeyValueRow(
                    stringResource(R.string.about_permissions),
                    stringResource(if (state.permissionsGranted) R.string.status_perm_ok else R.string.status_perm_missing),
                )
                KeyValueRow(stringResource(R.string.about_ksu), ksu)
                KeyValueRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                KeyValueRow(stringResource(R.string.about_device), "${Build.MANUFACTURER} ${Build.MODEL}")
            }
        }
        item {
            UpdatePanel(update, updateAuto, privApp == PrivAppInstaller.State.ACTIVE, onCheckUpdate, onUpdateAuto, ::open,
                install, canInstall, silent = state.root.available == true, onInstall, onDismissInstall)
        }
        item {
            Panel(padding = 0.dp) {
                LinkRow(stringResource(R.string.about_author), AppInfo.AUTHOR, external = true) { open(AppInfo.AUTHOR_URL) }
                HorizontalDivider(color = Palette.outline)
                LinkRow(stringResource(R.string.about_source), AppInfo.SOURCE_URL.removePrefix("https://"), external = true) { open(AppInfo.SOURCE_URL) }
                HorizontalDivider(color = Palette.outline)
                LinkRow(stringResource(R.string.about_license), AppInfo.LICENSE) { onOpen("license") }
                HorizontalDivider(color = Palette.outline)
                LinkRow(stringResource(R.string.about_oss), null) { onOpen("oss") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdatePanel(
    update: UpdateState, auto: Boolean, privApp: Boolean,
    onCheck: () -> Unit, onAuto: (Boolean) -> Unit, open: (String) -> Unit,
    install: InstallState, canInstall: Boolean, silent: Boolean,
    onInstall: () -> Unit, onDismissInstall: () -> Unit,
) {
    val time = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }
    var confirm by remember { mutableStateOf(false) }
    val installing = install is InstallState.Downloading || install == InstallState.Verifying ||
        install == InstallState.Installing || install is InstallState.NeedsConfirmation
    val checkedAt = when (update) {
        is UpdateState.UpToDate -> update.checkedAt
        is UpdateState.Available -> update.checkedAt
        is UpdateState.Failed -> update.checkedAt
        else -> null
    }
    Panel(padding = 0.dp) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 12.dp)) {
            Text(stringResource(R.string.update_title).uppercase(), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            Spacer(Modifier.height(10.dp))
            Text(
                when (update) {
                    UpdateState.Unknown -> stringResource(R.string.update_unknown)
                    UpdateState.Checking -> stringResource(R.string.update_checking)
                    is UpdateState.UpToDate -> stringResource(R.string.update_up_to_date, update.latest.version)
                    is UpdateState.Available -> stringResource(R.string.update_available, update.latest.version)
                    is UpdateState.Failed -> stringResource(R.string.update_failed, update.message)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = when (update) {
                    is UpdateState.Available -> Palette.accent
                    is UpdateState.Failed -> Palette.poor
                    else -> Palette.text
                },
            )
            checkedAt?.takeIf { it > 0 }?.let {
                Text(stringResource(R.string.update_checked_at, time.format(Date(it))), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            val notes = (update as? UpdateState.Available)?.latest?.notes?.let { Releases.noteLines(it) }.orEmpty()
            if (notes.isNotEmpty()) {
                var expanded by remember { mutableStateOf(false) }
                Column(Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
                    ReleaseNotes(if (expanded) notes else notes.take(NOTES_PREVIEW))
                    if (notes.size > NOTES_PREVIEW) {
                        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                            Text(stringResource(if (expanded) R.string.update_notes_less else R.string.update_notes_more))
                        }
                    }
                }
            }
            if (update is UpdateState.Available && !canInstall) {
                Text(stringResource(R.string.update_debug_hint), style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(top = 4.dp))
            }
            when (install) {
                is InstallState.Downloading -> {
                    Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))
                    val f = install.fraction
                    if (f == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                    else LinearWavyProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                // Verifying and a root install take seconds with nothing else moving; a bare line of
                // text there looks like the download hung.
                InstallState.Verifying -> {
                    Text(stringResource(R.string.update_verifying), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                InstallState.Installing -> {
                    Text(stringResource(if (silent) R.string.update_installing_root else R.string.update_installing), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                // Waiting on the system prompt, so nothing is in progress on our side.
                is InstallState.NeedsConfirmation ->
                    Text(stringResource(if (silent) R.string.update_installing_root else R.string.update_installing), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))
                is InstallState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.update_install_failed, install.message), style = MaterialTheme.typography.bodySmall, color = Palette.poor, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismissInstall) { Text(stringResource(R.string.close)) }
                }
                InstallState.Idle -> {}
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (update is UpdateState.Available && canInstall && update.latest.apkUrl != null) {
                    Button(onClick = { confirm = true }, enabled = !installing) { Text(stringResource(R.string.update_install)) }
                }
                OutlinedButton(onClick = onCheck, enabled = update != UpdateState.Checking && !installing) { Text(stringResource(R.string.update_check)) }
            }
            if (update is UpdateState.Available) {
                TextButton(onClick = { open(update.latest.url) }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.update_open)) }
            }
            if (confirm && update is UpdateState.Available) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text(stringResource(R.string.update_install_title, update.latest.version)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(stringResource(when {
                            silent && privApp -> R.string.update_install_body_privapp
                            silent -> R.string.update_install_body_root
                            else -> R.string.update_install_body
                        }))
                        if (notes.isNotEmpty()) {
                            Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.labelMedium,
                                color = Palette.textDim, modifier = Modifier.padding(top = 12.dp))
                            ReleaseNotes(notes)
                        }
                    }
                },
                confirmButton = { Button(onClick = { confirm = false; onInstall() }) { Text(stringResource(R.string.update_install)) } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        HorizontalDivider(color = Palette.outline)
        SwitchRow(
            title = stringResource(R.string.update_auto),
            icon = Icons.Outlined.Update,
            checked = auto,
            onCheckedChange = onAuto,
            subtitle = stringResource(R.string.update_auto_desc),
        )
    }
}

private const val NOTES_PREVIEW = 6

@Composable
private fun ReleaseNotes(lines: List<NoteLine>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { line ->
            if (line.heading) Text(line.text, style = MaterialTheme.typography.titleSmall, color = Palette.text, modifier = Modifier.padding(top = 4.dp))
            else Text("• ${line.text}", fontSize = 13.sp, color = Palette.text)
        }
    }
}

@Composable
private fun LinkRow(title: String, value: String?, external: Boolean = false, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = value?.let { { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) } },
        trailingContent = {
            Icon(if (external) Icons.AutoMirrored.Outlined.OpenInNew else Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim)
        },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** Plain-text asset rendered as-is inside a card; the file is the legal record, so no markdown styling. */
@Composable
private fun AssetTextPane(name: String) {
    val context = LocalContext.current
    val text = remember(name) { runCatching { context.assets.open(name).bufferedReader().readText() }.getOrElse { "—" } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Panel { Text(text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.text) }
    }
}

private data class Notice(val name: String, val author: String, val license: String, val url: String)

/** Keep in sync with THIRD_PARTY.md at the repo root — that file is the record, this list is the UI. */
private val ossNotices = listOf(
    Notice("Kotlin", "JetBrains s.r.o.", "Apache-2.0", "https://github.com/JetBrains/kotlin"),
    Notice("AndroidX core · activity · lifecycle", "The Android Open Source Project", "Apache-2.0", "https://android.googlesource.com/platform/frameworks/support"),
    Notice("Jetpack Compose · Material 3", "The Android Open Source Project", "Apache-2.0", "https://developer.android.com/jetpack/compose"),
    Notice("Material Symbols", "Google LLC", "Apache-2.0", "https://github.com/google/material-design-icons"),
    Notice("OkHttp / Okio", "Square, Inc.", "Apache-2.0", "https://github.com/square/okhttp"),
    Notice("MapLibre Native", "MapLibre contributors", "BSD-2-Clause", "https://github.com/maplibre/maplibre-native"),
)

@Composable
private fun OssPane() {
    val context = LocalContext.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column {
                Text(stringResource(R.string.oss_map), style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                Panel(padding = 0.dp) {
                    ListItem(
                        headlineContent = { Text("OpenFreeMap") },
                        supportingContent = { Text("openfreemap.org · MIT", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://openfreemap.org") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                    HorizontalDivider(color = Palette.outline)
                    ListItem(
                        headlineContent = { Text("OpenMapTiles") },
                        supportingContent = { Text("© OpenMapTiles · openmaptiles.org", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://www.openmaptiles.org/") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                    HorizontalDivider(color = Palette.outline)
                    ListItem(
                        headlineContent = { Text("OpenStreetMap") },
                        supportingContent = { Text("© OpenStreetMap contributors · ODbL 1.0", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://www.openstreetmap.org/copyright") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                    HorizontalDivider(color = Palette.outline)
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.oss_tile_policy)) },
                        supportingContent = { Text("openfreemap.org/tos", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://openfreemap.org/tos/") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        }
        item {
            Column {
                Text(stringResource(R.string.speed_test), style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                Panel(padding = 0.dp) {
                    ListItem(
                        headlineContent = { Text("Measurement Lab (NDT7)") },
                        supportingContent = { Text("measurementlab.net", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://www.measurementlab.net/") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        }
        item {
            Column {
                Text(stringResource(R.string.oss_libraries), style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                Panel(padding = 0.dp) {
                    ossNotices.forEachIndexed { i, n ->
                        ListItem(
                            headlineContent = { Text(n.name) },
                            supportingContent = { Text(n.author, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Tag(n.license)
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim)
                                }
                            },
                            modifier = Modifier.clickable { open(n.url) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                        if (i != ossNotices.lastIndex) HorizontalDivider(color = Palette.outline)
                    }
                }
            }
        }
        item {
            Panel(padding = 0.dp) {
                ListItem(
                    headlineContent = { Text("Apache License 2.0") },
                    supportingContent = { Text("apache.org/licenses/LICENSE-2.0", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                    modifier = Modifier.clickable { open("https://www.apache.org/licenses/LICENSE-2.0") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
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

private fun fmtSize(n: Long): String = when {
    n < 1000 -> "$n B"
    n < 1_000_000 -> String.format(Locale.US, "%.1f KB", n / 1000.0)
    else -> String.format(Locale.US, "%.1f MB", n / 1_000_000.0)
}
