package dev.satotek.cellscope.ui.more

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.backup.AutoBackup
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.update.InstallState
import dev.satotek.cellscope.data.update.UpdateState
import dev.satotek.cellscope.ui.comm.SpeedTestPane
import dev.satotek.cellscope.ui.components.PagedContent
import dev.satotek.cellscope.ui.components.groupItemShape
import dev.satotek.cellscope.ui.raw.RawScreen
import dev.satotek.cellscope.ui.replay.ReplayScreen
import dev.satotek.cellscope.ui.settings.SETTINGS_INDEX
import dev.satotek.cellscope.ui.settings.SettingsEntry
import dev.satotek.cellscope.ui.settings.SettingsGroup
import dev.satotek.cellscope.ui.settings.SettingsHub
import dev.satotek.cellscope.ui.settings.SettingsScreen
import dev.satotek.cellscope.ui.stats.StatsScreen
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun MoreScreen(vm: MainViewModel, state: Snapshot, onExit: () -> Unit = {}) {
    val privApp by vm.privApp.collectAsStateWithLifecycle()
    MoreScreen(state, privApp, setup = { sec, target -> SettingsScreen(vm, state, sec, target) }, onExit = onExit, vm = vm)
}

@Composable
fun MoreScreen(
    state: Snapshot,
    privApp: PrivAppInstaller.State?,
    setup: @Composable (String, SettingsEntry?) -> Unit = { _, _ -> },
    onExit: () -> Unit = {},
    vm: MainViewModel? = null,
    previewHistory: HistoryWindow = HistoryWindow.EMPTY,
) {
    var sub by rememberSaveable { mutableStateOf<String?>(null) }
    var replaySessionId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The setting a search hit opened, by its title's resource id so it survives recreation.
    var settingsTarget by rememberSaveable { mutableStateOf<Int?>(null) }
    val noUpdate = remember { MutableStateFlow<UpdateState>(UpdateState.Unknown) }
    val update by (vm?.update ?: noUpdate).collectAsStateWithLifecycle()
    val autoOn = remember { MutableStateFlow(true) }
    val updateAuto by (vm?.updateAuto ?: autoOn).collectAsStateWithLifecycle()
    val idleInstall = remember { MutableStateFlow<InstallState>(InstallState.Idle) }
    val install by (vm?.install ?: idleInstall).collectAsStateWithLifecycle()
    val noSessions = remember { MutableStateFlow<List<SessionRecord>>(emptyList()) }
    val sessions by (vm?.sessions ?: noSessions).collectAsStateWithLifecycle()
    val noAutoBackup = remember { MutableStateFlow(AutoBackup.State()) }
    val autoBackup by (vm?.autoBackup ?: noAutoBackup).collectAsStateWithLifecycle()
    val backupFailing = autoBackup.error != null
    // Replay is a level below its log list, so it takes part in the direction like any other page.
    val page = MorePage(sub, if (sub == "logs") replaySessionId else null)
    val goBack: () -> Unit = {
        page.parent?.let {
            sub = it.sub
            replaySessionId = it.replaySessionId
        }
    }

    PagedContent(page, page.parent, MorePage::depth, goBack, label = "more") { shown ->
        val s = shown.sub
        when {
            s == null -> MoreHome(update, backupFailing, onOpen = { sub = it }, onExit = onExit)

            s == "settings" -> SubScreen(stringResource(R.string.more_setup), onBack = goBack) {
                SettingsHub { group, entry ->
                    settingsTarget = entry?.title
                    sub = "set:${group.id}"
                }
            }

            s.startsWith("set:") -> {
                val group = SettingsGroup.fromId(s.removePrefix("set:"))
                if (group != null) {
                    val target = SETTINGS_INDEX.firstOrNull { it.title == settingsTarget && it.block in group.blocks }
                    SubScreen(stringResource(group.title), onBack = goBack) { setup(group.id, target) }
                } else {
                    MoreHome(update, backupFailing, onOpen = { sub = it }, onExit = onExit)
                }
            }

            else -> when (s) {
                "stats" -> SubScreen(stringResource(R.string.tab_stats), onBack = goBack) {
                    if (vm != null) {
                        val history by vm.history.collectAsStateWithLifecycle()
                        StatsScreen(history)
                    } else {
                        StatsScreen(previewHistory)
                    }
                }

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
                                val panels by vm.stackedPanels.collectAsStateWithLifecycle()
                                ReplayScreen(sessionId, panels, vm::setStackedPanels, vm::loadReplay)
                            }
                        }
                    }
                }

                "backup" -> SubScreen(stringResource(R.string.more_backup), onBack = goBack) { BackupPane(vm) }

                "snapshots" -> SubScreen(stringResource(R.string.more_snapshots), onBack = goBack) { SnapshotsPane(vm) }

                "about" -> SubScreen(stringResource(R.string.more_about), onBack = goBack) {
                    AboutPane(
                        state, privApp, onOpen = { sub = it }, update = update, updateAuto = updateAuto,
                        onCheckUpdate = { vm?.checkForUpdates() }, onUpdateAuto = { vm?.setUpdateAuto(it) },
                        install = install, canInstall = vm?.canInstallUpdates == true,
                        onInstall = { vm?.installUpdate() }, onDismissInstall = { vm?.dismissInstall() },
                    )
                }

                "license" -> SubScreen(stringResource(R.string.about_license), onBack = goBack) { AssetTextPane("LICENSE") }

                "oss" -> SubScreen(stringResource(R.string.about_oss), onBack = goBack) { OssPane() }

                else -> MoreHome(update, backupFailing, onOpen = { sub = it }, onExit = onExit)
            }
        }
    }
}

private data class MorePage(val sub: String?, val replaySessionId: Long?) {
    /** Where back goes from here; null on the More list itself. */
    val parent: MorePage? get() = when {
        sub == null -> null
        replaySessionId != null -> MorePage("logs", null)
        sub.startsWith("set:") -> MorePage("settings", null)
        sub == "license" || sub == "oss" -> MorePage("about", null)
        else -> MorePage(null, null)
    }

    /** How far below the More list this page sits; deeper means a forward move. */
    val depth: Int get() = when {
        sub == null -> 0
        sub == "license" || sub == "oss" || replaySessionId != null || sub.startsWith("set:") -> 2
        else -> 1
    }
}

private data class MoreRow(val id: String, @param:StringRes val title: Int, val icon: ImageVector)

private val dataRows = listOf(
    MoreRow("stats", R.string.tab_stats, Icons.AutoMirrored.Outlined.ShowChart),
    MoreRow("logs", R.string.more_logs, Icons.Outlined.Description),
    MoreRow("snapshots", R.string.more_snapshots, Icons.Outlined.PhotoLibrary),
)

/** One way into settings: its hub searches every setting and lists the groups ("set:<group>"). */
private val settingsRows = listOf(
    MoreRow("settings", R.string.more_setup, Icons.Outlined.Settings),
)
private val toolsRows = listOf(
    MoreRow("speed", R.string.speed_test, Icons.Outlined.Speed),
    MoreRow("raw", R.string.more_raw, Icons.Outlined.Terminal),
    MoreRow("backup", R.string.more_backup, Icons.Outlined.Backup),
)
private val aboutRows = listOf(
    MoreRow("about", R.string.more_about, Icons.Outlined.Info),
)

@Composable
private fun MoreHome(update: UpdateState, backupFailing: Boolean, onOpen: (String) -> Unit, onExit: () -> Unit) {
    var confirmExit by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.tab_more), style = MaterialTheme.typography.headlineMedium, color = Palette.text) }
        if (update is UpdateState.Available) {
            item {
                Box(Modifier.clip(groupItemShape(0, 1)).background(Palette.surface)) {
                    ListItem(
                        supportingContent = { Text(stringResource(R.string.update_details)) },
                        leadingContent = { Icon(Icons.Outlined.SystemUpdate, null, tint = Palette.accent) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { onOpen("about") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) {
                        Text(stringResource(R.string.update_available, update.latest.version), color = Palette.accent)
                    }
                }
            }
        }
        item { RowGroup(stringResource(R.string.more_data), dataRows, onOpen) }
        // Records and tools first: they are what this tab is opened for; settings change rarely.
        item {
            // Nobody opens the backup page to see whether it still works, so a failure is told here.
            RowGroup(stringResource(R.string.more_tools), toolsRows, onOpen, warnings = if (backupFailing) mapOf("backup" to R.string.auto_backup_failing) else emptyMap())
        }
        item { RowGroup(null, settingsRows + aboutRows, onOpen) }
        item {
            // Exit: the ViewModel is process-wide, so leaving via Home keeps polling; this actually stops it.
            Box(Modifier.clip(groupItemShape(0, 1)).background(Palette.surface)) {
                ListItem(
                    leadingContent = { Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = Palette.poor) },
                    modifier = Modifier.clickable { confirmExit = true },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) {
                    Text(stringResource(R.string.exit_app), color = Palette.poor)
                }
            }
        }
    }
    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text(stringResource(R.string.exit_app)) },
            text = { Text(stringResource(R.string.exit_body)) },
            confirmButton = {
                Button(onClick = {
                    confirmExit = false
                    onExit()
                }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.exit_app)) }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun RowGroup(title: String?, rows: List<MoreRow>, onOpen: (String) -> Unit, warnings: Map<String, Int> = emptyMap()) {
    Column {
        if (title != null) Text(title, style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            rows.forEachIndexed { i, r ->
                ListItem(
                    supportingContent = warnings[r.id]?.let { { Text(stringResource(it), color = Palette.poor) } },
                    leadingContent = { Icon(r.icon, null, tint = Palette.textDim) },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim) },
                    modifier = Modifier.clip(groupItemShape(i, rows.size)).clickable { onOpen(r.id) },
                    colors = ListItemDefaults.colors(containerColor = Palette.surface),
                ) {
                    Text(stringResource(r.title))
                }
            }
        }
    }
}

@Composable
private fun SubScreen(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    // The system back gesture is handled once, predictively, by PagedContent; this only draws the arrow.
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), tint = Palette.text) }
            Text(title, style = MaterialTheme.typography.titleLarge, color = Palette.text)
        }
        Box(Modifier.weight(1f)) { content() }
    }
}
