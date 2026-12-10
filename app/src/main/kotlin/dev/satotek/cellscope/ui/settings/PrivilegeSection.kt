package dev.satotek.cellscope.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.ui.components.InfoButton
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingRow
import dev.satotek.cellscope.ui.components.SettingTextStart
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.UnderRow
import dev.satotek.cellscope.ui.components.labelRes
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PrivilegeBlock(vm: MainViewModel, s: Snapshot, onConfirm: (String) -> Unit) {
    Column {
        SettingHeading(stringResource(R.string.group_privilege), Icons.Outlined.AdminPanelSettings)
        PrivilegeStatus(s)
        PrivilegeModes(vm, s, onConfirm)
    }
}

@Composable
private fun PrivilegeStatus(s: Snapshot) {
    run {
        val context = LocalContext.current
        Row(Modifier.padding(start = SettingTextStart, end = 16.dp, top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Tag(
                stringResource(s.privilege.labelRes()),
                when (s.privilege) {
                    PrivilegeLevel.PRIV_APP -> Palette.nr
                    PrivilegeLevel.ROOT -> Palette.lte
                    else -> Palette.textDim
                },
            )
            Tag(
                if (s.permissionsGranted) stringResource(R.string.status_perm_ok) else stringResource(R.string.status_perm_missing),
                if (s.permissionsGranted) Palette.nr else Palette.poor,
                onClick = if (s.permissionsGranted) {
                    null
                } else {
                    (
                        {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                        }
                        )
                },
            )
            Tag(
                when (s.root.available) {
                    true -> "su"
                    false -> "su ✗"
                    null -> "su ?"
                },
                if (s.root.available == true) Palette.nr else Palette.textDim,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PrivilegeModes(vm: MainViewModel, s: Snapshot, onConfirm: (String) -> Unit) {
    run {
        val privApp by vm.privApp.collectAsStateWithLifecycle()
        val privAppError by vm.privAppError.collectAsStateWithLifecycle()
        Column {
            SwitchRow(
                stringResource(R.string.root_mode),
                Icons.Outlined.Terminal,
                s.root.enabled,
                { vm.setRootEnabled(it) },
                subtitle = stringResource(R.string.root_mode_summary),
                enabled = s.root.available == true,
                info = { InfoButton(stringResource(R.string.root_mode), stringResource(R.string.root_mode_p1), stringResource(R.string.root_mode_p2), stringResource(R.string.root_mode_p3)) },
            )
            SettingRow(
                stringResource(R.string.privapp_mode),
                Icons.Outlined.AdminPanelSettings,
                subtitle = {
                    Column {
                        Text(
                            when (privApp) {
                                PrivAppInstaller.State.ACTIVE -> stringResource(R.string.privapp_active)
                                PrivAppInstaller.State.PENDING_REBOOT -> stringResource(R.string.privapp_pending_reboot)
                                PrivAppInstaller.State.PENDING_REMOVAL -> stringResource(R.string.privapp_pending_removal)
                                PrivAppInstaller.State.NOT_INSTALLED -> stringResource(R.string.privapp_inactive)
                                null -> if (s.privilege == PrivilegeLevel.PRIV_APP) stringResource(R.string.privapp_active) else stringResource(R.string.privapp_inactive)
                            },
                            color = if (privApp == PrivAppInstaller.State.ACTIVE) Palette.nr else Palette.textDim,
                        )
                        privAppError?.let { Text(it, color = Palette.poor, fontFamily = Numeric, fontSize = 11.sp) }
                    }
                },
                trailing = { InfoButton(stringResource(R.string.privapp_mode), stringResource(R.string.privapp_mode_p1), stringResource(R.string.privapp_mode_p2), stringResource(R.string.privapp_mode_p3)) },
            )
            // Actions sit under the row rather than beside it: two buttons squeeze the status text
            // into a column a few words wide.
            if (privApp != null) {
                UnderRow {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (privApp) {
                            PrivAppInstaller.State.NOT_INSTALLED ->
                                FilledTonalButton(onClick = { onConfirm("install") }, shapes = ButtonDefaults.shapes(), enabled = s.root.available == true) { Text(stringResource(R.string.privapp_enable)) }

                            PrivAppInstaller.State.PENDING_REBOOT -> {
                                FilledTonalButton(onClick = { onConfirm("install") }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_regenerate)) }
                                Button(onClick = { onConfirm("reboot") }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_reboot)) }
                            }

                            PrivAppInstaller.State.PENDING_REMOVAL ->
                                Button(onClick = { onConfirm("reboot") }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_reboot)) }

                            PrivAppInstaller.State.ACTIVE -> {
                                FilledTonalButton(onClick = { onConfirm("install") }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_regenerate)) }
                                FilledTonalButton(onClick = { onConfirm("remove") }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_remove)) }
                            }

                            null -> {}
                        }
                    }
                }
            }
            CheckSuRow(vm, s.root.available)
        }
    }
}

/**
 * Asking for su can take seconds (the root manager may show its own prompt) and usually changes
 * nothing visible, so the row says that it is checking and then what it found and when.
 */
@Composable
private fun CheckSuRow(vm: MainViewModel, available: Boolean?) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var checking by remember { mutableStateOf(false) }
    var checkedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    val time = checkedAt?.let { DateFormat.getTimeFormat(LocalContext.current).format(Date(it)) }
    SettingRow(
        stringResource(R.string.check_su),
        Icons.Outlined.Refresh,
        subtitle = {
            when {
                checking -> Text(stringResource(R.string.check_su_running), color = Palette.textDim)
                time == null -> Text(stringResource(R.string.check_su_summary), color = Palette.textDim)
                available == true -> Text(stringResource(R.string.check_su_ok, time), color = Palette.nr)
                else -> Text(stringResource(R.string.check_su_missing, time), color = Palette.poor)
            }
        },
        onClick = {
            if (checking) return@SettingRow
            scope.launch {
                checking = true
                // A floor on the spinner: a quick "no" would otherwise flash past unseen.
                val shown = launch { delay(600) }
                vm.probeRoot().join()
                shown.join()
                checking = false
                checkedAt = System.currentTimeMillis()
                haptics.performHapticFeedback(if (vm.state.value.root.available == true) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
            }
        },
        trailing = if (checking) {
            { CircularProgressIndicator(Modifier.padding(end = 16.dp).size(20.dp), strokeWidth = 2.dp) }
        } else {
            null
        },
    )
}
