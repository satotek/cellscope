package dev.satotek.cellscope.ui.screens

import dev.satotek.cellscope.ui.components.withSegmentHaptic
import androidx.compose.foundation.layout.Arrangement
import dev.satotek.cellscope.R
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.LoadingIndicator
import dev.satotek.cellscope.data.telephony.RatLock
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.AirplanemodeActive
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.DataUsage
import dev.satotek.cellscope.ui.components.ChoiceChips
import dev.satotek.cellscope.ui.components.GroupDivider
import dev.satotek.cellscope.ui.components.MultiChoiceChips
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingRow
import dev.satotek.cellscope.ui.components.SettingTextStart
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.components.UnderRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import dev.satotek.cellscope.data.root.PrivAppInstaller
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import kotlin.math.roundToLong
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.Manifest
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Sensors
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.overlay.HudSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import dev.satotek.cellscope.ui.components.InfoButton
import dev.satotek.cellscope.ui.components.labelRes
import dev.satotek.cellscope.ui.components.SaveRecentDialog
import dev.satotek.cellscope.ui.components.savedRangeMessage
import dev.satotek.cellscope.ui.components.StartRecordingDialog
import dev.satotek.cellscope.ui.components.Tag
import kotlinx.coroutines.launch
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.satotek.cellscope.ui.theme.AccentPresets
import dev.satotek.cellscope.ui.theme.isDarkFor
import dev.satotek.cellscope.ui.theme.seedColorScheme

/**
 * One settings page as a flat list: an icon and a one-line summary per setting, headings where a
 * page holds more than one group, and longer explanations tucked behind ⓘ.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(vm: MainViewModel, s: Snapshot, section: String) {
    val interval by vm.pollIntervalMs.collectAsStateWithLifecycle()
    val host by vm.pingHost.collectAsStateWithLifecycle()
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()
    val ratLock by vm.ratLock.collectAsStateWithLifecycle()
    val ratLockRaw by vm.ratLockRaw.collectAsStateWithLifecycle()
    val ratLockError by vm.ratLockError.collectAsStateWithLifecycle()
    val ratTileCycle by vm.ratTileCycle.collectAsStateWithLifecycle()
    val wifiOn by vm.wifiOn.collectAsStateWithLifecycle()
    val airplaneOn by vm.airplaneOn.collectAsStateWithLifecycle()
    val reconnecting by vm.reconnecting.collectAsStateWithLifecycle()
    val ratModes = listOf(
        RatLock.Mode.AUTO to R.string.rat_auto, RatLock.Mode.NR_LTE to R.string.rat_nr_lte, RatLock.Mode.NR_ONLY to R.string.rat_nr,
        RatLock.Mode.LTE_ONLY to R.string.rat_lte, RatLock.Mode.LTE_WCDMA to R.string.rat_lte_wcdma, RatLock.Mode.WCDMA_ONLY to R.string.rat_wcdma,
    )
    if (section == "radio") LaunchedEffect(s.privilege, s.root.available) { vm.refreshRatLock(); vm.refreshConnectivity() }
    val gnbChoices = listOf(22, 24, 26, 28, 32)
    val pingOn by vm.pingEnabled.collectAsStateWithLifecycle()
    val speedServer by vm.speedServer.collectAsStateWithLifecycle()
    val pipAuto by vm.pipAuto.collectAsStateWithLifecycle()
    val overlayOn by vm.overlayEnabled.collectAsStateWithLifecycle()
    val keepScreenOn by vm.keepScreenOn.collectAsStateWithLifecycle()
    val gpsEnabled by vm.gpsEnabled.collectAsStateWithLifecycle()
    val snapshotIncludeLocation by vm.snapshotIncludeLocation.collectAsStateWithLifecycle()
    val snapshotSaveGallery by vm.snapshotSaveGallery.collectAsStateWithLifecycle()
    val snapshotIncludeDetails by vm.snapshotIncludeDetails.collectAsStateWithLifecycle()
    val snapshotIncludeDevice by vm.snapshotIncludeDevice.collectAsStateWithLifecycle()
    val hudSize by vm.hudSize.collectAsStateWithLifecycle()
    val hudOpacity by vm.hudOpacity.collectAsStateWithLifecycle()
    val recording by vm.recordingFlow.collectAsStateWithLifecycle()
    val activeSession by vm.activeSession.collectAsStateWithLifecycle()
    val backgroundMonitoring by vm.backgroundMonitoring.collectAsStateWithLifecycle()
    val statusBarMetric by vm.statusBarMetric.collectAsStateWithLifecycle()
    val statusBarStyle by vm.statusBarStyle.collectAsStateWithLifecycle()
    val retentionDays by vm.retentionDays.collectAsStateWithLifecycle()
    val sizeCapMb by vm.sizeCapMb.collectAsStateWithLifecycle()
    val alwaysRecord by vm.alwaysRecord.collectAsStateWithLifecycle()
    val recordingFrame by vm.recordingFrame.collectAsStateWithLifecycle()
    val storageUsage by vm.storageUsage.collectAsStateWithLifecycle()
    val structuredMigration by vm.structuredMigrationState.collectAsStateWithLifecycle()
    val privApp by vm.privApp.collectAsStateWithLifecycle()
    val privAppError by vm.privAppError.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<String?>(null) }   // "install" | "remove" | "reboot"
    var textDialog by remember { mutableStateOf<String?>(null) } // "ping" | "speed"

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        when (section) {
            // ---- measurement -------------------------------------------------------------------
            "measure" -> item {
                var draftInterval by remember(interval) { mutableFloatStateOf(interval.toFloat()) }
                Column {
                    SettingRow(
                        stringResource(R.string.poll_interval), Icons.Outlined.Timer,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${draftInterval.roundToLong()} ms", fontFamily = Mono, style = MaterialTheme.typography.bodyLarge, color = Palette.text)
                                InfoButton(stringResource(R.string.poll_interval), stringResource(R.string.poll_interval_p1), stringResource(R.string.poll_interval_p2))
                            }
                        },
                    )
                    UnderRow {
                        Slider(
                            value = draftInterval,
                            onValueChange = { draftInterval = it },
                            onValueChangeFinished = {
                                val next = draftInterval.roundToLong()
                                if (next != interval) vm.setPollInterval(next)
                            },
                            valueRange = 500f..5000f,
                            steps = 8,
                        )
                    }
                    SwitchRow(
                        stringResource(R.string.ping), Icons.Outlined.NetworkPing, pingOn, { vm.setPingEnabled(it) },
                        subtitle = stringResource(R.string.ping_summary),
                        info = { InfoButton(stringResource(R.string.ping), stringResource(R.string.ping_p1), stringResource(R.string.ping_p2)) },
                    )
                    SettingRow(
                        stringResource(R.string.ping_host), Icons.Outlined.Dns,
                        subtitle = { Text(host, fontFamily = Mono) },
                        onClick = { textDialog = "ping" },
                        enabled = pingOn,
                    )
                    SettingRow(
                        stringResource(R.string.speed_server), Icons.Outlined.Speed,
                        subtitle = {
                            Text(
                                speedServer.ifEmpty { stringResource(R.string.speed_server_auto) },
                                fontFamily = if (speedServer.isEmpty()) null else Mono,
                            )
                        },
                        onClick = { textDialog = "speed" },
                        trailing = { InfoButton(stringResource(R.string.speed_server), stringResource(R.string.speed_server_p1), stringResource(R.string.speed_server_p2)) },
                    )
                    SettingRow(
                        stringResource(R.string.gnb_bits), Icons.Outlined.Numbers,
                        trailing = { InfoButton(stringResource(R.string.gnb_bits), stringResource(R.string.gnb_bits_p1), stringResource(R.string.gnb_bits_p2)) },
                    )
                    ChoiceChips(gnbChoices.map { it to "$it" }, gnbBits, { vm.setGnbBits(it) })
                }
            }

            // ---- display -----------------------------------------------------------------------
            "display" -> item {
                val context = LocalContext.current
                Column {
                    val appearance by vm.appearance.collectAsStateWithLifecycle()
                    SettingHeading(stringResource(R.string.theme), Icons.Outlined.Palette)
                    BrightnessRow(appearance.mode) { vm.setThemeMode(it) }
                    AccentRow(appearance.seed, dark = isDarkFor(appearance.mode), onSelect = withSegmentHaptic { vm.setAccentSeed(it) })
                    TonalPreview()
                    SwitchRow(
                        stringResource(R.string.pure_black), Icons.Outlined.DarkMode, appearance.pureBlack, { vm.setPureBlack(it) },
                        subtitle = stringResource(R.string.pure_black_summary),
                        enabled = appearance.mode != "light",
                    )
                    GroupDivider()
                    // Per-app locale (API 33+): setting it recreates the activity, so no state of our own.
                    val localeManager = context.getSystemService(LocaleManager::class.java)
                    val currentLang = localeManager.applicationLocales.let { if (it.isEmpty) "" else it[0].language }
                    SettingHeading(stringResource(R.string.language), Icons.Outlined.Translate)
                    ChoiceChips(
                        listOf("" to stringResource(R.string.lang_system), "ja" to "日本語", "en" to "English"), currentLang,
                        { localeManager.applicationLocales = if (it.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(it) },
                    )
                    GroupDivider()
                    SettingHeading(stringResource(R.string.hud), Icons.Outlined.PictureInPictureAlt)
                    SwitchRow(
                        stringResource(R.string.pip_auto), Icons.Outlined.Home, pipAuto && !overlayOn, { vm.setPipAuto(it) },
                        subtitle = stringResource(R.string.pip_auto_summary), enabled = !overlayOn,
                        info = { InfoButton(stringResource(R.string.pip_auto), stringResource(R.string.pip_auto_p1), stringResource(R.string.pip_auto_p2)) },
                    )
                    SwitchRow(
                        stringResource(R.string.overlay), Icons.Outlined.Layers, overlayOn,
                        { on ->
                            if (on && !Settings.canDrawOverlays(context)) {
                                vm.setOverlayEnabled(true)
                                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                            } else vm.setOverlayEnabled(on)
                        },
                        subtitle = stringResource(R.string.overlay_summary),
                        info = { InfoButton(stringResource(R.string.overlay), stringResource(R.string.overlay_p1), stringResource(R.string.overlay_p2)) },
                    )
                    SettingRow(stringResource(R.string.hud_size), Icons.Outlined.AspectRatio)
                    ChoiceChips(
                        listOf(
                            HudSize.COMPACT to stringResource(R.string.hud_size_compact),
                            HudSize.STANDARD to stringResource(R.string.hud_size_standard),
                            HudSize.DETAILED to stringResource(R.string.hud_size_detailed),
                        ),
                        hudSize,
                        { vm.setHudSize(it) },
                        enabled = overlayOn,
                    )
                    SettingRow(stringResource(R.string.hud_opacity), Icons.Outlined.Opacity)
                    ChoiceChips(
                        listOf(60 to "60%", 80 to "80%", 100 to "100%"),
                        hudOpacity,
                        { vm.setHudOpacity(it) },
                        enabled = overlayOn,
                    )
                    GroupDivider()
                    SettingHeading(stringResource(R.string.signal_colours), Icons.Outlined.SignalCellularAlt) {
                        InfoButton(stringResource(R.string.signal_colours), stringResource(R.string.signal_colours_p1), stringResource(R.string.signal_colours_p2))
                    }
                    ChoiceChips(
                        listOf(
                            SignalThresholds.STANDARD to stringResource(R.string.signal_preset_standard),
                            SignalThresholds.STRICT to stringResource(R.string.signal_preset_strict),
                            SignalThresholds.LENIENT to stringResource(R.string.signal_preset_lenient),
                        ),
                        appearance.thresholds,
                        { vm.setSignalThresholds(it) },
                    )
                    UnderRow {
                        val t = appearance.thresholds
                        fun fmtDb(v: Int) = if (v < 0) "−${-v}" else "$v"
                        Text(
                            "RSRP ${fmtDb(t.rsrpGood)} / ${fmtDb(t.rsrpFair)} dBm · RSRQ ${fmtDb(t.rsrqGood)} / ${fmtDb(t.rsrqFair)} dB · SINR ${fmtDb(t.sinrGood)} / ${fmtDb(t.sinrFair)} dB",
                            fontFamily = Mono,
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                        )
                    }
                    GroupDivider()
                    SettingHeading(stringResource(R.string.group_screen), Icons.Outlined.Smartphone)
                    SwitchRow(
                        stringResource(R.string.keep_screen_on), Icons.Outlined.BrightnessHigh, keepScreenOn, { vm.setKeepScreenOn(it) },
                        subtitle = stringResource(R.string.keep_screen_on_summary),
                    )
                }
            }

            // ---- radio: RAT lock (priv-app) + connectivity toggles (root) ----------------------
            "radio" -> item {
                val isPriv = s.privilege == PrivilegeLevel.PRIV_APP
                val hasRoot = s.root.available == true
                Column {
                    SettingHeading(stringResource(R.string.rat_lock), Icons.Outlined.CellTower) {
                        InfoButton(stringResource(R.string.rat_lock), stringResource(R.string.rat_lock_p1), stringResource(R.string.rat_lock_p2))
                    }
                    val sub = when {
                        !isPriv -> stringResource(R.string.rat_lock_needs_privapp)
                        ratLockError != null -> ratLockError!!
                        ratLock == null && ratLockRaw != null -> stringResource(R.string.rat_custom) + " · 0x" + java.lang.Long.toHexString(ratLockRaw!!)
                        else -> null
                    }
                    sub?.let {
                        Text(it, color = if (ratLockError != null) Palette.poor else Palette.textDim, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = SettingTextStart, end = 16.dp, bottom = 6.dp))
                    }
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
                    SwitchRow(stringResource(R.string.airplane), Icons.Outlined.AirplanemodeActive, airplaneOn, { vm.setAirplane(it) }, enabled = hasRoot)
                    SettingRow(
                        stringResource(R.string.reconnect), Icons.Outlined.Sync,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                InfoButton(stringResource(R.string.reconnect), stringResource(R.string.reconnect_p1))
                                if (reconnecting) LoadingIndicator(Modifier.height(32.dp))
                                else FilledTonalButton(onClick = { vm.reconnect() }, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ExtraSmallContentPadding, enabled = hasRoot) { Text(stringResource(R.string.reconnect)) }
                            }
                        },
                    )
                }
            }

            // ---- privilege ---------------------------------------------------------------------
            "privilege" -> {
                item {
                    val context = LocalContext.current
                    Row(Modifier.padding(start = SettingTextStart, end = 16.dp, top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Tag(stringResource(s.privilege.labelRes()), when (s.privilege) { PrivilegeLevel.PRIV_APP -> Palette.nr; PrivilegeLevel.ROOT -> Palette.lte; else -> Palette.textDim })
                        Tag(
                            if (s.permissionsGranted) stringResource(R.string.status_perm_ok) else stringResource(R.string.status_perm_missing),
                            if (s.permissionsGranted) Palette.nr else Palette.poor,
                            onClick = if (s.permissionsGranted) null else ({
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                            }),
                        )
                        Tag(when (s.root.available) { true -> "su"; false -> "su ✗"; null -> "su ?" }, if (s.root.available == true) Palette.nr else Palette.textDim)
                    }
                }
                item {
                    Column {
                        SwitchRow(
                            stringResource(R.string.root_mode), Icons.Outlined.Terminal, s.root.enabled, { vm.setRootEnabled(it) },
                            subtitle = stringResource(R.string.root_mode_summary), enabled = s.root.available == true,
                            info = { InfoButton(stringResource(R.string.root_mode), stringResource(R.string.root_mode_p1), stringResource(R.string.root_mode_p2), stringResource(R.string.root_mode_p3)) },
                        )
                        SettingRow(
                            stringResource(R.string.privapp_mode), Icons.Outlined.AdminPanelSettings,
                            subtitle = {
                                Column {
                                    Text(when (privApp) {
                                        PrivAppInstaller.State.ACTIVE -> stringResource(R.string.privapp_active)
                                        PrivAppInstaller.State.PENDING_REBOOT -> stringResource(R.string.privapp_pending_reboot)
                                        PrivAppInstaller.State.PENDING_REMOVAL -> stringResource(R.string.privapp_pending_removal)
                                        PrivAppInstaller.State.NOT_INSTALLED -> stringResource(R.string.privapp_inactive)
                                        null -> if (s.privilege == PrivilegeLevel.PRIV_APP) stringResource(R.string.privapp_active) else stringResource(R.string.privapp_inactive)
                                    }, color = if (privApp == PrivAppInstaller.State.ACTIVE) Palette.nr else Palette.textDim)
                                    privAppError?.let { Text(it, color = Palette.poor, fontFamily = Mono, fontSize = 11.sp) }
                                }
                            },
                            trailing = { InfoButton(stringResource(R.string.privapp_mode), stringResource(R.string.privapp_mode_p1), stringResource(R.string.privapp_mode_p2), stringResource(R.string.privapp_mode_p3)) },
                        )
                        // Actions sit under the row rather than beside it: two buttons squeeze the status text
                        // into a column a few words wide.
                        if (privApp != null) UnderRow {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                when (privApp) {
                                    PrivAppInstaller.State.NOT_INSTALLED ->
                                        FilledTonalButton(onClick = { confirm = "install" }, shapes = ButtonDefaults.shapes(), enabled = s.root.available == true) { Text(stringResource(R.string.privapp_enable)) }
                                    PrivAppInstaller.State.PENDING_REBOOT -> {
                                        FilledTonalButton(onClick = { confirm = "install" }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_regenerate)) }
                                        Button(onClick = { confirm = "reboot" }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_reboot)) }
                                    }
                                    PrivAppInstaller.State.PENDING_REMOVAL ->
                                        Button(onClick = { confirm = "reboot" }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_reboot)) }
                                    PrivAppInstaller.State.ACTIVE -> {
                                        FilledTonalButton(onClick = { confirm = "install" }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_regenerate)) }
                                        FilledTonalButton(onClick = { confirm = "remove" }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.privapp_remove)) }
                                    }
                                    null -> {}
                                }
                            }
                        }
                        SettingRow(stringResource(R.string.check_su), Icons.Outlined.Refresh, onClick = { vm.probeRoot() })
                    }
                }
            }

            // ---- recording & storage -----------------------------------------------------------
            "record" -> item {
                val context = LocalContext.current
                val resources = androidx.compose.ui.platform.LocalResources.current
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                val oldestFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
                LaunchedEffect(Unit) { vm.refreshStorageUsage() }
                var showStartDialog by remember { mutableStateOf(false) }
                var showSaveRecentDialog by remember { mutableStateOf(false) }
                var notifGranted by remember {
                    mutableStateOf(context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
                }
                var canPostPromoted by remember {
                    mutableStateOf(NotificationManagerCompat.from(context).canPostPromotedNotifications())
                }
                var pendingNotifAction by remember { mutableStateOf<(() -> Unit)?>(null) }
                val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    notifGranted = granted || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    canPostPromoted = NotificationManagerCompat.from(context).canPostPromotedNotifications()
                    pendingNotifAction?.invoke()
                    pendingNotifAction = null
                    vm.onNotificationPermissionChanged()
                }
                LifecycleResumeEffect(Unit) {
                    notifGranted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    canPostPromoted = NotificationManagerCompat.from(context).canPostPromotedNotifications()
                    onPauseOrDispose {}
                }
                fun runWithNotifPrompt(action: () -> Unit) {
                    if (notifGranted) {
                        action()
                    } else {
                        // Run the action even if denied so monitoring/recording degrades gracefully.
                        pendingNotifAction = action
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                Column {
                    SettingHeading(stringResource(R.string.group_recording), Icons.Outlined.FiberManualRecord)
                    SwitchRow(
                        stringResource(R.string.always_record), Icons.Outlined.Storage, alwaysRecord,
                        { vm.setAlwaysRecord(it) },
                        subtitle = stringResource(R.string.always_record_summary),
                        info = { InfoButton(stringResource(R.string.always_record), stringResource(R.string.always_record_p1), stringResource(R.string.always_record_p2)) },
                    )
                    SwitchRow(
                        stringResource(R.string.session_recording), Icons.Outlined.FiberManualRecord, recording,
                        { on -> if (on) showStartDialog = true else vm.stopRecording() },
                        subtitle = if (recording) activeSession?.name ?: stringResource(R.string.csv_recording) else stringResource(R.string.csv_stopped),
                        info = { InfoButton(stringResource(R.string.session_recording), stringResource(R.string.session_recording_p1), stringResource(R.string.session_recording_p2)) },
                    )
                    SwitchRow(
                        stringResource(R.string.recording_frame), Icons.Outlined.CropFree, recordingFrame,
                        { vm.setRecordingFrame(it) },
                        subtitle = stringResource(R.string.recording_frame_summary),
                    )
                    SettingRow(
                        stringResource(R.string.session_save_recent), Icons.Outlined.Save,
                        subtitle = { Text(stringResource(R.string.session_save_recent_summary)) },
                        onClick = { showSaveRecentDialog = true },
                    )
                    if (showStartDialog) {
                        StartRecordingDialog(
                            alwaysRecord = alwaysRecord,
                            loadPreview = vm::previewFrom,
                            onDismiss = { showStartDialog = false },
                            onStart = { startAt ->
                                showStartDialog = false
                                runWithNotifPrompt { vm.startRecordingFrom(startAt) }
                            },
                        )
                    }
                    if (showSaveRecentDialog) {
                        SaveRecentDialog(
                            alwaysRecord = alwaysRecord,
                            loadPreview = vm::previewFrom,
                            onDismiss = { showSaveRecentDialog = false },
                            onSave = { startAt ->
                                showSaveRecentDialog = false
                                scope.launch {
                                    val saved = vm.saveFrom(startAt)
                                    android.widget.Toast.makeText(
                                        context,
                                        savedRangeMessage(resources, saved),
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )
                    }
                    SettingRow(
                        stringResource(R.string.gps), Icons.Outlined.MyLocation,
                        subtitle = { Text(stringResource(R.string.gps_summary)) },
                        trailing = { InfoButton(stringResource(R.string.gps), stringResource(R.string.gps_p1), stringResource(R.string.gps_p2)) },
                    )
                    ChoiceChips(
                        listOf(true to stringResource(R.string.gps_always), false to stringResource(R.string.gps_off)),
                        gpsEnabled,
                        { vm.setGpsEnabled(it) },
                    )
                    GroupDivider()
                    SettingHeading(stringResource(R.string.group_monitoring), Icons.Outlined.NotificationsActive)
                    SwitchRow(
                        stringResource(R.string.bg_monitoring), Icons.Outlined.Sensors, backgroundMonitoring,
                        { on -> if (on) runWithNotifPrompt { vm.setBackgroundMonitoring(true) } else vm.setBackgroundMonitoring(false) },
                        subtitle = stringResource(R.string.bg_monitoring_summary),
                        info = { InfoButton(stringResource(R.string.bg_monitoring), stringResource(R.string.bg_monitoring_p1), stringResource(R.string.bg_monitoring_p2)) },
                    )
                    SettingRow(
                        stringResource(R.string.status_bar_metric), Icons.Outlined.SignalCellularAlt,
                        subtitle = { Text(stringResource(R.string.status_bar_metric_summary)) },
                        trailing = { InfoButton(stringResource(R.string.status_bar_metric), stringResource(R.string.status_bar_metric_p1), stringResource(R.string.status_bar_metric_p2)) },
                    )
                    ChoiceChips(
                        listOf(
                            StatusBarStyle.CHIP to stringResource(R.string.status_bar_style_chip),
                            StatusBarStyle.ICON to stringResource(R.string.status_bar_style_icon),
                        ),
                        statusBarStyle,
                        { vm.setStatusBarStyle(it) },
                    )
                    ChoiceChips(
                        listOf(
                            StatusBarMetric.RAT_RSRP to stringResource(R.string.status_bar_rat_rsrp),
                            StatusBarMetric.RSRP to stringResource(R.string.status_bar_rsrp),
                            StatusBarMetric.BAND to stringResource(R.string.status_bar_band),
                            StatusBarMetric.BAND_RSRP to stringResource(R.string.status_bar_band_rsrp),
                            StatusBarMetric.SINR to stringResource(R.string.status_bar_sinr),
                            StatusBarMetric.DOWNLINK to stringResource(R.string.status_bar_downlink),
                            StatusBarMetric.PCI to stringResource(R.string.status_bar_pci),
                        ),
                        statusBarMetric,
                        { vm.setStatusBarMetric(it) },
                    )
                    if (!notifGranted && (backgroundMonitoring || recording)) {
                        SettingRow(
                            stringResource(R.string.notif_disabled_title),
                            Icons.Outlined.NotificationsOff,
                            subtitle = { Text(stringResource(R.string.notif_disabled_summary), color = Palette.poor) },
                            onClick = { openNotificationSettings(context) },
                        )
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && !canPostPromoted && (backgroundMonitoring || recording)) {
                        SettingRow(
                            stringResource(R.string.live_updates_disabled_title),
                            Icons.Outlined.NotificationsNone,
                            subtitle = { Text(stringResource(R.string.live_updates_disabled_summary)) },
                            onClick = { openPromotionSettings(context) },
                        )
                    }
                    GroupDivider()
                    SettingHeading(stringResource(R.string.more_snapshots), Icons.Outlined.PhotoLibrary)
                    SwitchRow(
                        stringResource(R.string.snapshot_include_location), Icons.Outlined.Map, snapshotIncludeLocation, { vm.setSnapshotIncludeLocation(it) },
                        subtitle = stringResource(R.string.snapshot_include_location_summary),
                    )
                    SwitchRow(
                        stringResource(R.string.snapshot_include_details), Icons.Outlined.Tune, snapshotIncludeDetails, { vm.setSnapshotIncludeDetails(it) },
                        subtitle = stringResource(R.string.snapshot_include_details_summary),
                    )
                    SwitchRow(
                        stringResource(R.string.snapshot_include_device), Icons.Outlined.Smartphone, snapshotIncludeDevice, { vm.setSnapshotIncludeDevice(it) },
                        subtitle = stringResource(R.string.snapshot_include_device_summary),
                    )
                    SwitchRow(
                        stringResource(R.string.snapshot_save_gallery), Icons.Outlined.PhotoLibrary, snapshotSaveGallery, { vm.setSnapshotSaveGallery(it) },
                        subtitle = stringResource(R.string.snapshot_save_gallery_summary),
                    )
                    GroupDivider()
                    SettingHeading(stringResource(R.string.group_storage), Icons.Outlined.Storage)
                    val usageText = if (storageUsage.snapshotImagesBytes > 0L) {
                        stringResource(
                            R.string.storage_usage_with_snapshots,
                            formatStorageSize(storageUsage.totalBytes),
                            formatStorageSize(storageUsage.dbBytes),
                            formatSizeCap(storageUsage.sizeCapBytes),
                            formatStorageSize(storageUsage.snapshotImagesBytes),
                        )
                    } else {
                        "${formatStorageSize(storageUsage.dbBytes)} / ${formatSizeCap(storageUsage.sizeCapBytes)}"
                    }
                    val oldestText = storageUsage.oldestSampleT?.let {
                        stringResource(R.string.storage_oldest_sample, oldestFmt.format(Date(it)))
                    } ?: stringResource(R.string.storage_no_samples)
                    SettingRow(
                        stringResource(R.string.storage_usage), Icons.Outlined.Storage,
                        subtitle = {
                            Column {
                                Text(usageText, fontFamily = Mono)
                                Text(oldestText, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                            }
                        },
                    )
                    if (storageUsage.sessionsExceedCap) {
                        SettingRow(
                            stringResource(R.string.storage_sessions_exceed_cap_title),
                            Icons.Outlined.WarningAmber,
                            subtitle = {
                                Text(
                                    stringResource(R.string.storage_sessions_exceed_cap_summary),
                                    color = Palette.poor,
                                )
                            },
                        )
                    }
                    if (structuredMigration.failedFiles.isNotEmpty()) {
                        SettingRow(
                            stringResource(R.string.structured_migration_failed_title),
                            Icons.Outlined.WarningAmber,
                            subtitle = {
                                Column {
                                    Text(
                                        stringResource(R.string.structured_migration_failed_body),
                                        color = Palette.poor,
                                    )
                                    Text(
                                        structuredMigration.failedFiles.joinToString("\n"),
                                        fontFamily = Mono,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Palette.text,
                                    )
                                }
                            },
                        )
                    }
                    SettingRow(
                        stringResource(R.string.storage_retention_days), Icons.Outlined.CalendarToday,
                        subtitle = { Text(stringResource(R.string.storage_retention_days_summary)) },
                    )
                    ChoiceChips(
                        RetentionPolicy.RETENTION_DAY_OPTIONS.map { d ->
                            d to stringResource(R.string.storage_days_option, d)
                        },
                        retentionDays,
                        { vm.setRetentionDays(it) },
                    )
                    SettingRow(
                        stringResource(R.string.storage_size_cap), Icons.Outlined.DataUsage,
                        subtitle = { Text(stringResource(R.string.storage_size_cap_summary)) },
                    )
                    ChoiceChips(
                        RetentionPolicy.SIZE_CAP_MB_OPTIONS.map { mb ->
                            mb to if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"
                        },
                        sizeCapMb,
                        { vm.setSizeCapMb(it) },
                    )
                    SettingRow(
                        stringResource(R.string.clear_history), Icons.Outlined.DeleteSweep,
                        subtitle = { Text("${s.history.size} samples · ${s.events.size} events", fontFamily = Mono) },
                        trailing = { FilledTonalButton(onClick = { confirm = "clear" }, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ExtraSmallContentPadding) { Text(stringResource(R.string.clear)) } },
                    )
                }
            }
        }
    }
    confirm?.let { k ->
        ConfirmDialog(k, onDismiss = { confirm = null }) {
            when (k) { "install" -> vm.installPrivApp(); "remove" -> vm.uninstallPrivApp(); "clear" -> vm.clearHistory(); else -> vm.rebootDevice() }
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TextSettingDialog(
    title: String,
    initial: String,
    placeholder: String,
    allowEmpty: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val trimmed = draft.trim()
    val valid = allowEmpty || trimmed.isNotEmpty()
    val submit = { if (valid) { onConfirm(trimmed); onDismiss() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                placeholder = { Text(placeholder, fontFamily = Mono, fontSize = 13.sp, color = Palette.textDim) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = submit, enabled = valid, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConfirmDialog(kind: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val (title, body, action) = when (kind) {
        "install" -> Triple(stringResource(R.string.confirm_install_title), stringResource(R.string.confirm_install_body), stringResource(R.string.privapp_enable))
        "remove" -> Triple(stringResource(R.string.confirm_remove_title), stringResource(R.string.confirm_remove_body), stringResource(R.string.privapp_remove))
        "clear" -> Triple(stringResource(R.string.clear_history), stringResource(R.string.confirm_clear_body), stringResource(R.string.clear))
        else -> Triple(stringResource(R.string.privapp_reboot), stringResource(R.string.confirm_reboot_body), stringResource(R.string.privapp_reboot))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) }, text = { Text(body) },
        confirmButton = { Button(onClick = { onConfirm(); onDismiss() }, shapes = ButtonDefaults.shapes()) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Light, dark or the system's: a connected group because the three together cover the choice. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BrightnessRow(selected: String, onSelect: (String) -> Unit) {
    val select = withSegmentHaptic(onSelect)
    val choices = listOf(
        Triple("system", R.string.theme_system, Icons.Outlined.BrightnessAuto),
        Triple("light", R.string.theme_light, Icons.Outlined.LightMode),
        Triple("dark", R.string.theme_dark, Icons.Outlined.DarkMode),
    )
    Row(
        Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        choices.forEachIndexed { i, (id, label, icon) ->
            ToggleButton(
                checked = selected == id, onCheckedChange = { if (selected != id) select(id) }, modifier = Modifier.weight(1f),
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
            ) {
                Icon(icon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

/**
 * Where the colour comes from: the wallpaper, or one of the presets. Each swatch is filled with
 * the primary its seed actually yields in the current brightness, not the raw seed, so what is
 * picked is what the tabs and switches will show.
 */
@Composable
private fun AccentRow(seed: Int, dark: Boolean, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.accent_color), style = MaterialTheme.typography.bodyMedium, color = Palette.textDim)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Swatch(selected = seed == 0, fill = null, label = stringResource(R.string.accent_wallpaper)) { onSelect(0) }
            AccentPresets.forEach { accent ->
                val fill = remember(accent.seed, dark) { seedColorScheme(accent.seed, dark).primary }
                Swatch(selected = seed == accent.seed, fill = fill, label = stringResource(accent.name)) { onSelect(accent.seed) }
            }
        }
    }
}

/**
 * The roles the live scheme hands out, accent to ground, as one strip. Read from the theme rather
 * than recomputed, so it shows exactly what wallpaper or preset produced, pure black included, and
 * each band eases into its new colour so a change of source reads as the palette shifting.
 */
@Composable
private fun TonalPreview() {
    val c = MaterialTheme.colorScheme
    val roles = listOf(
        c.primary, c.onPrimaryContainer, c.primaryContainer, c.secondary, c.secondaryContainer,
        c.tertiary, c.tertiaryContainer, c.surfaceContainerHighest, c.surfaceContainer, c.surface,
    )
    Row(
        Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, top = 12.dp, bottom = 4.dp).height(28.dp)
            .clip(RoundedCornerShape(14.dp)).border(1.dp, Palette.outline, RoundedCornerShape(14.dp)),
    ) {
        roles.forEachIndexed { i, role ->
            val shown by animateColorAsState(role, label = "tone $i")
            Box(Modifier.weight(1f).fillMaxHeight().background(shown))
        }
    }
}

/** One colour source: a filled circle that gains a ring and a check when it is the live one. */
@Composable
private fun Swatch(selected: Boolean, fill: Color?, label: String, onClick: () -> Unit) {
    val ring by animateColorAsState(if (selected) Palette.accent else Color.Transparent, label = "swatch ring")
    Box(
        Modifier.size(44.dp)
            .border(2.dp, ring, CircleShape)
            .padding(4.dp)
            .clip(CircleShape)
            .background(fill ?: MaterialTheme.colorScheme.surfaceContainerHighest)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        when {
            selected -> Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = if (fill != null) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer)
            fill == null -> Icon(Icons.Rounded.Wallpaper, null, Modifier.size(20.dp), tint = Palette.textDim)
        }
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(intent) }.onFailure {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
}

private fun openPromotionSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    openNotificationSettings(context)
}

private fun formatStorageSize(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / mb)
        else -> String.format(Locale.US, "%.2f GB", bytes / gb)
    }
}

private fun formatSizeCap(bytes: Long): String {
    val mb = bytes / RetentionPolicy.BYTES_PER_MB
    return if (mb >= 1024L && mb % 1024L == 0L) "${mb / 1024L} GB" else "$mb MB"
}
