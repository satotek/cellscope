package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.ui.components.GroupDivider
import dev.satotek.cellscope.ui.components.LocalSettingsTarget
import dev.satotek.cellscope.ui.components.SettingsTarget

/**
 * One settings group as a flat list: an icon and a one-line summary per setting, a heading per
 * part, and longer explanations tucked behind ⓘ. Opened from a search hit, it scrolls to the part
 * that holds [target] and leaves the exact row to find itself by title (see LocalSettingsTarget).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(vm: MainViewModel, s: Snapshot, section: String, target: SettingsEntry? = null) {
    val host by vm.pingHost.collectAsStateWithLifecycle()
    val speedServer by vm.speedServer.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<String?>(null) } // "install" | "remove" | "reboot" | "clear"
    var textDialog by remember { mutableStateOf<String?>(null) } // "ping" | "speed"
    val group = SettingsGroup.fromId(section) ?: SettingsGroup.LOOK
    val list = rememberLazyListState(initialFirstVisibleItemIndex = target?.let { group.blocks.indexOf(it.block).coerceAtLeast(0) } ?: 0)
    val targetTitle = target?.let { stringResource(it.title) }
    val anchor = remember(targetTitle) { targetTitle?.let { SettingsTarget(it) } }

    CompositionLocalProvider(LocalSettingsTarget provides anchor) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = 8.dp)) {
            itemsIndexed(group.blocks, key = { _, b -> b.name }) { i, block ->
                Column {
                    if (i > 0) GroupDivider()
                    when (block) {
                        SettingsBlock.APPEARANCE -> AppearanceBlock(vm)
                        SettingsBlock.HOME_CARDS -> HomeCardsEditor(vm)
                        SettingsBlock.HUD -> HudBlock(vm)
                        SettingsBlock.MONITORING -> MonitoringBlock(vm)
                        SettingsBlock.MEASURE -> MeasureBlock(vm, host, speedServer) { textDialog = it }
                        SettingsBlock.RECORDING -> RecordingBlock(vm)
                        SettingsBlock.SNAPSHOTS_STORAGE -> SnapshotsStorageBlock(vm) { confirm = it }
                        SettingsBlock.PRIVILEGE -> PrivilegeBlock(vm, s) { confirm = it }
                        SettingsBlock.RADIO -> RadioBlock(vm, s)
                        SettingsBlock.CELL_ID -> GnbBlock(vm)
                    }
                }
            }
        }
    }
    confirm?.let { k ->
        ConfirmDialog(k, onDismiss = { confirm = null }) {
            when (k) {
                "install" -> vm.installPrivApp()
                "remove" -> vm.uninstallPrivApp()
                "clear" -> vm.clearHistory()
                else -> vm.rebootDevice()
            }
        }
    }
    when (textDialog) {
        "ping" -> TextSettingDialog(
            title = stringResource(R.string.ping_host),
            initial = host,
            placeholder = "1.1.1.1",
            allowEmpty = false,
            onDismiss = { textDialog = null },
            onConfirm = { vm.setPingHost(it) },
        )

        "speed" -> TextSettingDialog(
            title = stringResource(R.string.speed_server),
            initial = speedServer,
            placeholder = stringResource(R.string.speed_server_hint),
            allowEmpty = true,
            onDismiss = { textDialog = null },
            onConfirm = { vm.setSpeedServer(it) },
        )
    }
}
