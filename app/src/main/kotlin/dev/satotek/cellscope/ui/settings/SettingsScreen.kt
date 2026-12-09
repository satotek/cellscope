package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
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

/**
 * One settings page as a flat list: an icon and a one-line summary per setting, headings where a
 * page holds more than one group, and longer explanations tucked behind ⓘ.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(vm: MainViewModel, s: Snapshot, section: String) {
    val host by vm.pingHost.collectAsStateWithLifecycle()
    val speedServer by vm.speedServer.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<String?>(null) } // "install" | "remove" | "reboot"
    var textDialog by remember { mutableStateOf<String?>(null) } // "ping" | "speed"

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        when (section) {
            // ---- measurement -------------------------------------------------------------------
            "measure" -> measureSection(vm, host, speedServer) { textDialog = it }

            // ---- display -----------------------------------------------------------------------
            "display" -> displaySection(vm)

            // ---- radio: RAT lock (priv-app) + connectivity toggles (root) ----------------------
            "radio" -> radioSection(vm, s)

            // ---- privilege ---------------------------------------------------------------------
            "privilege" -> privilegeSection(vm, s) { confirm = it }

            // ---- recording & storage -----------------------------------------------------------
            "record" -> recordSection(vm) { confirm = it }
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
