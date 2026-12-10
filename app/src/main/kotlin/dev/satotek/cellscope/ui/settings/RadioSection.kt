package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AirplanemodeActive
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.ui.components.ChoiceChips
import dev.satotek.cellscope.ui.components.GroupDivider
import dev.satotek.cellscope.ui.components.InfoButton
import dev.satotek.cellscope.ui.components.MultiChoiceChips
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingRow
import dev.satotek.cellscope.ui.components.SettingTextStart
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.theme.Palette

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RadioBlock(vm: MainViewModel, s: Snapshot) {
    run {
        val ratLock by vm.ratLock.collectAsStateWithLifecycle()
        val ratLockRaw by vm.ratLockRaw.collectAsStateWithLifecycle()
        val ratLockError by vm.ratLockError.collectAsStateWithLifecycle()
        val ratTileCycle by vm.ratTileCycle.collectAsStateWithLifecycle()
        val wifiOn by vm.wifiOn.collectAsStateWithLifecycle()
        val airplaneOn by vm.airplaneOn.collectAsStateWithLifecycle()
        val reconnecting by vm.reconnecting.collectAsStateWithLifecycle()
        val ratModes = listOf(
            RatLock.Mode.AUTO to R.string.rat_auto,
            RatLock.Mode.NR_LTE to R.string.rat_nr_lte,
            RatLock.Mode.NR_ONLY to R.string.rat_nr,
            RatLock.Mode.LTE_ONLY to R.string.rat_lte,
            RatLock.Mode.LTE_WCDMA to R.string.rat_lte_wcdma,
            RatLock.Mode.WCDMA_ONLY to R.string.rat_wcdma,
        )
        LaunchedEffect(s.privilege, s.root.available) {
            vm.refreshRatLock()
            vm.refreshConnectivity()
        }
        val isPriv = s.privilege == PrivilegeLevel.PRIV_APP
        val hasRoot = s.root.available == true
        Column {
            val sub = when {
                !isPriv -> stringResource(R.string.rat_lock_needs_privapp)
                ratLockError != null -> ratLockError!!
                ratLock == null && ratLockRaw != null -> stringResource(R.string.rat_custom) + " · 0x" + java.lang.Long.toHexString(ratLockRaw!!)
                else -> null
            }
            // The row's line says why the chips are off or what odd value is set, else what it does.
            SettingRow(
                stringResource(R.string.rat_lock),
                Icons.Outlined.CellTower,
                subtitle = { Text(sub ?: stringResource(R.string.rat_lock_summary), color = if (ratLockError != null) Palette.poor else Color.Unspecified) },
                trailing = { InfoButton(stringResource(R.string.rat_lock), stringResource(R.string.rat_lock_p1), stringResource(R.string.rat_lock_p2)) },
            )
            ChoiceChips(ratModes.map { (mode, label) -> mode to stringResource(label) }, ratLock, { vm.setRatLock(it) }, enabled = isPriv)
            SettingRow(
                stringResource(R.string.rat_tile_cycle),
                Icons.Outlined.Repeat,
                subtitle = { Text(stringResource(R.string.rat_tile_cycle_summary)) },
            )
            MultiChoiceChips(
                ratModes.map { (mode, label) -> mode to stringResource(label) },
                ratTileCycle.toSet(),
                { vm.toggleRatTileMode(it) },
                enabled = isPriv,
                minSelected = 2,
            )
            GroupDivider()
            SettingHeading(stringResource(R.string.connectivity), Icons.Outlined.SettingsEthernet)
            val rootNote = if (!hasRoot) stringResource(R.string.needs_root) else null
            SwitchRow(stringResource(R.string.wifi), Icons.Outlined.Wifi, wifiOn, { vm.setWifi(it) }, subtitle = rootNote, enabled = hasRoot)
            SwitchRow(stringResource(R.string.airplane), Icons.Outlined.AirplanemodeActive, airplaneOn, { vm.setAirplane(it) }, subtitle = stringResource(R.string.airplane_summary), enabled = hasRoot)
            SettingRow(
                stringResource(R.string.reconnect),
                Icons.Outlined.Sync,
                subtitle = { Text(stringResource(R.string.reconnect_summary)) },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        InfoButton(stringResource(R.string.reconnect), stringResource(R.string.reconnect_p1))
                        if (reconnecting) {
                            LoadingIndicator(Modifier.height(32.dp))
                        } else {
                            FilledTonalButton(onClick = { vm.reconnect() }, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ExtraSmallContentPadding, enabled = hasRoot) { Text(stringResource(R.string.reconnect)) }
                        }
                    }
                },
            )
        }
    }
}
