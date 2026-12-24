package dev.satotek.cellscope.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.GpsMode
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.monitor.IdleMode
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.monitor.hasBackgroundLocationPermission
import dev.satotek.cellscope.ui.components.ChoiceChips
import dev.satotek.cellscope.ui.components.GroupDivider
import dev.satotek.cellscope.ui.components.InfoButton
import dev.satotek.cellscope.ui.components.SaveRecentDialog
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingRow
import dev.satotek.cellscope.ui.components.StartRecordingDialog
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.components.UnderRow
import dev.satotek.cellscope.ui.components.savedRangeMessage
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The notification permission as the recording and monitoring switches need it: actions run after
 * the request whatever the answer, so recording and monitoring degrade to no notification rather
 * than refusing to start.
 */
private class NotifPrompt(val granted: Boolean, val canPostPromoted: Boolean, val run: (() -> Unit) -> Unit)

@Composable
private fun rememberNotifPrompt(vm: MainViewModel): NotifPrompt {
    val context = LocalContext.current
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
    return NotifPrompt(notifGranted, canPostPromoted) { action ->
        if (notifGranted) {
            action()
        } else {
            pendingNotifAction = action
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/** Sessions, location and what recording does while the phone dozes. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RecordingBlock(vm: MainViewModel) {
    val gpsMode by vm.gpsMode.collectAsStateWithLifecycle()
    val idleMode by vm.idleMode.collectAsStateWithLifecycle()
    val recording by vm.recordingFlow.collectAsStateWithLifecycle()
    val activeSession by vm.activeSession.collectAsStateWithLifecycle()
    val alwaysRecord by vm.alwaysRecord.collectAsStateWithLifecycle()
    val recordingFrame by vm.recordingFrame.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var showStartDialog by remember { mutableStateOf(false) }
    var showSaveRecentDialog by remember { mutableStateOf(false) }
    val prompt = rememberNotifPrompt(vm)
    Column {
        SettingHeading(stringResource(R.string.group_recording), Icons.Outlined.FiberManualRecord)
        SwitchRow(
            stringResource(R.string.always_record),
            Icons.Outlined.Storage,
            alwaysRecord,
            { vm.setAlwaysRecord(it) },
            subtitle = stringResource(R.string.always_record_summary),
            info = { InfoButton(stringResource(R.string.always_record), stringResource(R.string.always_record_p1), stringResource(R.string.always_record_p2)) },
        )
        SwitchRow(
            stringResource(R.string.session_recording),
            Icons.Outlined.FiberManualRecord,
            recording,
            { on -> if (on) showStartDialog = true else vm.stopRecording() },
            subtitle = if (recording) activeSession?.name ?: stringResource(R.string.csv_recording) else stringResource(R.string.csv_stopped),
            info = { InfoButton(stringResource(R.string.session_recording), stringResource(R.string.session_recording_p1), stringResource(R.string.session_recording_p2)) },
        )
        SwitchRow(
            stringResource(R.string.recording_frame),
            Icons.Outlined.CropFree,
            recordingFrame,
            { vm.setRecordingFrame(it) },
            subtitle = stringResource(R.string.recording_frame_summary),
        )
        SettingRow(
            stringResource(R.string.session_save_recent),
            Icons.Outlined.Save,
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
                    prompt.run { vm.startRecordingFrom(startAt) }
                },
            )
        }
        if (showSaveRecentDialog) {
            SaveRecentDialog(
                alwaysRecord = alwaysRecord,
                loadPreview = vm::previewFrom,
                onDismiss = { showSaveRecentDialog = false },
                onSave = { startAt, endAt ->
                    showSaveRecentDialog = false
                    scope.launch {
                        val saved = vm.saveFrom(startAt, endAt)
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
            stringResource(R.string.gps),
            Icons.Outlined.MyLocation,
            subtitle = { Text(stringResource(R.string.gps_summary)) },
            trailing = { InfoButton(stringResource(R.string.gps), stringResource(R.string.gps_p1), stringResource(R.string.gps_p2)) },
        )
        ChoiceChips(
            listOf(
                GpsMode.MOVING to stringResource(R.string.gps_moving),
                GpsMode.ALWAYS to stringResource(R.string.gps_always),
                GpsMode.OFF to stringResource(R.string.gps_off),
            ),
            gpsMode,
            { vm.setGpsMode(it) },
        )
        IdleModeSetting(idleMode) { vm.setIdleMode(it) }
    }
}

/** The ongoing notification and the status-bar reading it carries. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MonitoringBlock(vm: MainViewModel) {
    val recording by vm.recordingFlow.collectAsStateWithLifecycle()
    val backgroundMonitoring by vm.backgroundMonitoring.collectAsStateWithLifecycle()
    val statusBarMetric by vm.statusBarMetric.collectAsStateWithLifecycle()
    val statusBarStyle by vm.statusBarStyle.collectAsStateWithLifecycle()
    val notificationFields by vm.notificationFields.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val prompt = rememberNotifPrompt(vm)
    Column {
        SettingHeading(stringResource(R.string.group_monitoring), Icons.Outlined.NotificationsActive)
        SwitchRow(
            stringResource(R.string.bg_monitoring),
            Icons.Outlined.Sensors,
            backgroundMonitoring,
            { on -> if (on) prompt.run { vm.setBackgroundMonitoring(true) } else vm.setBackgroundMonitoring(false) },
            subtitle = stringResource(R.string.bg_monitoring_summary),
            info = { InfoButton(stringResource(R.string.bg_monitoring), stringResource(R.string.bg_monitoring_p1), stringResource(R.string.bg_monitoring_p2)) },
        )
        if (backgroundMonitoring) BackgroundLocationNotice(context)
        SettingRow(
            stringResource(R.string.status_bar_metric),
            Icons.Outlined.SignalCellularAlt,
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
        // Between the two sets of choices, so both show their effect without scrolling far.
        NotificationPreview(vm)
        SettingRow(
            stringResource(R.string.notif_fields),
            Icons.AutoMirrored.Outlined.Notes,
            subtitle = { Text(stringResource(R.string.notif_fields_summary)) },
        )
        NotificationFieldsEditor(notificationFields) { vm.setNotificationFields(it) }
        if (!prompt.granted && (backgroundMonitoring || recording)) {
            SettingRow(
                stringResource(R.string.notif_disabled_title),
                Icons.Outlined.NotificationsOff,
                subtitle = { Text(stringResource(R.string.notif_disabled_summary), color = Palette.poor) },
                onClick = { openNotificationSettings(context) },
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && !prompt.canPostPromoted && (backgroundMonitoring || recording)) {
            SettingRow(
                stringResource(R.string.live_updates_disabled_title),
                Icons.Outlined.NotificationsNone,
                subtitle = { Text(stringResource(R.string.live_updates_disabled_summary)) },
                onClick = { openPromotionSettings(context) },
            )
        }
    }
}

/** What a snapshot includes, and how much history the phone keeps. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SnapshotsStorageBlock(vm: MainViewModel, onConfirm: (String) -> Unit) {
    val snapshotIncludeLocation by vm.snapshotIncludeLocation.collectAsStateWithLifecycle()
    val snapshotSaveGallery by vm.snapshotSaveGallery.collectAsStateWithLifecycle()
    val snapshotIncludeDetails by vm.snapshotIncludeDetails.collectAsStateWithLifecycle()
    val snapshotIncludeDevice by vm.snapshotIncludeDevice.collectAsStateWithLifecycle()
    val retentionDays by vm.retentionDays.collectAsStateWithLifecycle()
    val sizeCapMb by vm.sizeCapMb.collectAsStateWithLifecycle()
    val storageUsage by vm.storageUsage.collectAsStateWithLifecycle()
    val structuredMigration by vm.structuredMigrationState.collectAsStateWithLifecycle()
    val oldestFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
    LaunchedEffect(Unit) { vm.refreshStorageUsage() }
    Column {
        SettingHeading(stringResource(R.string.more_snapshots), Icons.Outlined.PhotoLibrary)
        SwitchRow(
            stringResource(R.string.snapshot_include_location),
            Icons.Outlined.Map,
            snapshotIncludeLocation,
            { vm.setSnapshotIncludeLocation(it) },
            subtitle = stringResource(R.string.snapshot_include_location_summary),
        )
        SwitchRow(
            stringResource(R.string.snapshot_include_details),
            Icons.Outlined.Tune,
            snapshotIncludeDetails,
            { vm.setSnapshotIncludeDetails(it) },
            subtitle = stringResource(R.string.snapshot_include_details_summary),
        )
        SwitchRow(
            stringResource(R.string.snapshot_include_device),
            Icons.Outlined.Smartphone,
            snapshotIncludeDevice,
            { vm.setSnapshotIncludeDevice(it) },
            subtitle = stringResource(R.string.snapshot_include_device_summary),
        )
        SwitchRow(
            stringResource(R.string.snapshot_save_gallery),
            Icons.Outlined.PhotoLibrary,
            snapshotSaveGallery,
            { vm.setSnapshotSaveGallery(it) },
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
            stringResource(R.string.storage_usage),
            Icons.Outlined.Storage,
            subtitle = {
                Column {
                    Text(usageText, fontFamily = Numeric)
                    Text(oldestText, fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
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
                            fontFamily = Numeric,
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.text,
                        )
                    }
                },
            )
        }
        SettingRow(
            stringResource(R.string.storage_retention_days),
            Icons.Outlined.CalendarToday,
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
            stringResource(R.string.storage_size_cap),
            Icons.Outlined.DataUsage,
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
            stringResource(R.string.clear_history),
            Icons.Outlined.DeleteSweep,
            subtitle = {
                val h by vm.history.collectAsStateWithLifecycle()
                Text("${h.samples.size} samples · ${h.events.size} events", fontFamily = Numeric)
            },
            trailing = { FilledTonalButton(onClick = { onConfirm("clear") }, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ExtraSmallContentPadding) { Text(stringResource(R.string.clear)) } },
        )
    }
}

@Composable
private fun BackgroundLocationNotice(context: Context) {
    var allowed by remember { mutableStateOf(context.hasBackgroundLocationPermission()) }
    LifecycleResumeEffect(Unit) {
        allowed = context.hasBackgroundLocationPermission()
        onPauseOrDispose { }
    }
    if (allowed) return
    UnderRow {
        Text(stringResource(R.string.bg_resume_needs_background_location), style = MaterialTheme.typography.bodySmall, color = Palette.fair)
        FilledTonalButton(
            onClick = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                val _ = runCatching { context.startActivity(intent) }
            },
        ) { Text(stringResource(R.string.bg_resume_background_location_button)) }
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

/**
 * What recording does while the phone lies still with the screen off. Keeping on needs the app out
 * of battery optimisation, so that choice also offers the system's exemption request and re-checks it
 * on return, since the user may decline there.
 */
// CellScope ships outside Play (root and priv-app builds); recording through Doze is the setting's
// whole point, and the user picks it knowing the battery cost.
@android.annotation.SuppressLint("BatteryLife")
@Composable
private fun IdleModeSetting(mode: String, onMode: (String) -> Unit) {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(android.os.PowerManager::class.java) }
    var exempt by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    LifecycleResumeEffect(Unit) {
        exempt = power.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    SettingRow(
        stringResource(R.string.idle_mode),
        Icons.Outlined.Bedtime,
        subtitle = { Text(stringResource(R.string.idle_mode_summary)) },
        trailing = { InfoButton(stringResource(R.string.idle_mode), stringResource(R.string.idle_mode_p1), stringResource(R.string.idle_mode_p2)) },
    )
    ChoiceChips(
        listOf(
            IdleMode.PAUSE to stringResource(R.string.idle_mode_pause),
            IdleMode.SPARSE to stringResource(R.string.idle_mode_sparse),
            IdleMode.KEEP to stringResource(R.string.idle_mode_keep),
        ),
        mode,
        onMode,
    )
    if (mode == IdleMode.KEEP && !exempt) {
        UnderRow {
            Text(stringResource(R.string.idle_mode_keep_needs_exemption), style = MaterialTheme.typography.bodySmall, color = Palette.fair)
            FilledTonalButton(
                onClick = {
                    // The direct request is allowed for this app's own package; fall back to the list if a ROM blocks it.
                    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
                    runCatching { context.startActivity(direct) }
                        .onFailure { val _ = runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
                },
            ) { Text(stringResource(R.string.idle_mode_exempt_button)) }
        }
    }
}
