package dev.satotek.cellscope.monitor

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.satotek.cellscope.CellScopeApp
import dev.satotek.cellscope.MainActivity
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.overlay.HudOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Unified foreground service for background cell/GPS monitoring, CSV drive-test recording, and the
 * draggable HUD overlay. Hosting all three in one service avoids competing notifications and lets
 * the user close the HUD without interrupting an active recording (or vice versa).
 *
 * Foreground service types:
 * - `location`: Android 14+ classifies TelephonyManager cell info (PCI, cell ID, bands) as well as
 *   LocationManager GPS fixes as location data; without this type, cell callbacks go empty and GPS
 *   halts as soon as the app leaves the foreground. Starting a `location` FGS requires while-in-use
 *   eligibility (foreground activity or user action in the app), so callers only start monitoring /
 *   recording from the foreground.
 * - `specialUse`: used only while the HUD overlay is attached, and as a fallback when a Quick
 *   Settings tile starts the HUD from the background where Android denies while-in-use `location`.
 */
class MonitorService : Service() {

    private val vm: MainViewModel get() = (application as CellScopeApp).vm
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var nm: NotificationManager
    private lateinit var nmCompat: NotificationManagerCompat
    private lateinit var iconRenderer: StatusBarIconRenderer
    private lateinit var labels: MonitorLabels
    private lateinit var power: PowerManager

    private var hudOverlay: HudOverlay? = null
    private var idleKeeper: IdleKeeper? = null
    private var currentFgsTypes = 0
    private var locationTypeRejected = false
    private var activeSessionTag: String? = null
    private var wasPromotedInSession = false
    private var demotedInSession = false
    private var missedPromotions = 0
    private var lastDemotionCheckAt = 0L
    private var dismissedInSession = false
    private var lastPostedKey: PostedKey? = null
    private var lastPostAt = 0L

    // Posts held back while the screen was off go out as soon as it is on again, and the engine
    // batches GPS fixes only while it is off.
    private val screenState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val on = intent.action == Intent.ACTION_SCREEN_ON
            vm.setScreenOn(on)
            if (on) applyInputs(currentInputs(), forceStartForeground = false)
        }
    }

    private data class ServiceInputs(
        val snapshot: Snapshot,
        val recording: Boolean,
        val recordingStartedAtMs: Long?,
        val monitoring: Boolean,
        val overlayEnabled: Boolean,
        val metric: StatusBarMetric,
        val thresholds: SignalThresholds,
        val style: StatusBarStyle,
        val rxBps: Long?,
        val fields: NotificationFields,
    )

    private data class PostedKey(
        val content: MonitorNotificationContent,
        val requestPromoted: Boolean,
        val useDynamicIcon: Boolean,
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        nmCompat = NotificationManagerCompat.from(this)
        iconRenderer = StatusBarIconRenderer(this)
        labels = monitorLabels(resources)
        power = getSystemService(PowerManager::class.java)
        ensureChannel()
        running = true

        // Promote immediately so startForegroundService() always satisfies Android's 5s deadline,
        // even if state flipped off before onCreate() ran.
        if (!applyInputs(currentInputs(), forceStartForeground = true)) {
            promoteMinimalAndStop()
            return
        }
        vm.ensureSampling()
        val screenFilter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        registerReceiver(screenState, screenFilter, RECEIVER_NOT_EXPORTED)
        vm.setScreenOn(power.isInteractive)

        val keeper = IdleKeeper(this) { vm.refreshTelephony() }
        idleKeeper = keeper
        serviceScope.launch { vm.idleMode.collect { keeper.apply(it) } }

        serviceScope.launch {
            combine(
                vm.state,
                vm.recordingFlow,
                vm.recordingStartedAtMs,
                vm.backgroundMonitoring,
                vm.overlayEnabled,
                vm.statusBarMetric,
                vm.appearance,
                vm.statusBarStyle,
                vm.history.map { it.lastSample?.rxBps }.distinctUntilChanged(),
                vm.notificationFields,
            ) { values ->
                ServiceInputs(
                    snapshot = values[0] as Snapshot,
                    recording = values[1] as Boolean,
                    recordingStartedAtMs = values[2] as Long?,
                    monitoring = values[3] as Boolean,
                    overlayEnabled = values[4] as Boolean,
                    metric = values[5] as StatusBarMetric,
                    thresholds = (values[6] as dev.satotek.cellscope.ui.theme.Appearance).thresholds,
                    style = values[7] as StatusBarStyle,
                    rxBps = values[8] as Long?,
                    fields = values[9] as NotificationFields,
                )
            }.collect { inputs ->
                applyInputs(inputs, forceStartForeground = false)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_RECORDING -> vm.stopRecording()

            ACTION_STOP_MONITORING -> vm.setBackgroundMonitoring(false)

            ACTION_CLOSE_HUD -> vm.setOverlayEnabled(false)

            ACTION_NOTIFICATION_DISMISSED -> {
                // Respect user dismissal for the rest of this session so polling does not repost it.
                dismissedInSession = true
            }

            ACTION_REFRESH_NOTIFICATION -> {
                locationTypeRejected = false
                lastPostedKey = null
                dismissedInSession = false
                applyInputs(currentInputs(), forceStartForeground = currentFgsTypes == 0)
            }

            else -> {
                // Returning to the foreground resets a prior background location-FGS rejection so
                // an overlay started from a Quick Settings tile can upgrade to location+specialUse.
                locationTypeRejected = false
                applyInputs(currentInputs(), forceStartForeground = currentFgsTypes == 0)
            }
        }
        // Never use START_STICKY: restarting a location FGS from the background after process death
        // throws ForegroundServiceStartNotAllowedException on Android 14+.
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hudOverlay?.onConfigurationChanged()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenState) }
        // Without the service nothing reports the screen, so fixes must not stay batched.
        vm.setScreenOn(true)
        idleKeeper?.stop()
        idleKeeper = null
        vm.flushStorage()
        running = false
        overlayRunning = false
        hudOverlay?.detach()
        hudOverlay = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        // Live Updates on Android 16+ reject IMPORTANCE_MIN, and Android 14–15 hides the status-bar
        // icon on IMPORTANCE_MIN. IMPORTANCE_LOW stays silent while keeping status-bar visibility.
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_monitor),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_monitor_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
        // Pixel hides silent (IMPORTANCE_LOW) icons from the status bar, which left the drawn-value
        // icon invisible. A default-importance channel with no sound or vibration shows the icon
        // without alerting; importance cannot be raised on an existing channel, hence a second one.
        nm.createNotificationChannel(
            NotificationChannel(
                ICON_CHANNEL_ID,
                getString(R.string.notif_channel_monitor_icon),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = getString(R.string.notif_channel_monitor_icon_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        // Clean up the legacy OverlayService channel so App Notification Settings has only one entry.
        val _ = runCatching { nm.deleteNotificationChannel(LEGACY_HUD_CHANNEL_ID) }
    }

    private fun currentInputs() = ServiceInputs(
        snapshot = vm.state.value,
        recording = vm.recordingFlow.value,
        recordingStartedAtMs = vm.recordingStartedAtMs.value,
        monitoring = vm.backgroundMonitoring.value,
        overlayEnabled = vm.overlayEnabled.value,
        metric = vm.statusBarMetric.value,
        thresholds = vm.appearance.value.thresholds,
        style = vm.statusBarStyle.value,
        rxBps = vm.history.value.lastSample?.rxBps,
        fields = vm.notificationFields.value,
    )

    /** Returns true while the service remains active; false when it has stopped itself. */
    private fun applyInputs(inputs: ServiceInputs, forceStartForeground: Boolean): Boolean {
        val overlayActive = inputs.overlayEnabled && Settings.canDrawOverlays(this)
        val monitoringActive = inputs.recording || inputs.monitoring
        if (!overlayActive && !monitoringActive) {
            detachOverlay()
            stopSelf()
            return false
        }

        val sessionTag = when {
            inputs.recording -> "rec:${inputs.recordingStartedAtMs}"
            inputs.monitoring -> "mon"
            else -> "hud"
        }
        if (sessionTag != activeSessionTag) {
            activeSessionTag = sessionTag
            wasPromotedInSession = false
            demotedInSession = false
            missedPromotions = 0
            dismissedInSession = false
            lastPostedKey = null
        }

        detectSystemOrUserDemotion()

        val content = MonitorFormatter.format(
            snapshot = inputs.snapshot,
            recording = inputs.recording,
            recordingStartedAtMs = inputs.recordingStartedAtMs,
            monitoring = inputs.monitoring,
            metric = inputs.metric,
            labels = labels,
            thresholds = inputs.thresholds,
            rxBps = inputs.rxBps,
            fields = inputs.fields,
        )

        val canPromote = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            nmCompat.canPostPromotedNotifications()
        val requestPromoted = content.requestLiveUpdate && inputs.style == StatusBarStyle.CHIP &&
            canPromote && !demotedInSession && !dismissedInSession
        val useDynamicIcon = !requestPromoted && content.iconSpec != null && !demotedInSession
        val key = PostedKey(content, requestPromoted, useDynamicIcon)

        val desiredTypes = desiredForegroundTypes(overlayActive, monitoringActive)
        if (desiredTypes == 0) {
            detachOverlay()
            stopSelf()
            return false
        }

        val needStartForeground = forceStartForeground || currentFgsTypes == 0 || desiredTypes != currentFgsTypes
        if (needStartForeground) {
            val notif = buildNotification(content, requestPromoted, useDynamicIcon)
            if (!startForegroundWithFallback(notif, desiredTypes, overlayActive)) {
                detachOverlay()
                stopSelf()
                return false
            }
            nm.cancel(RESUME_NOTIF_ID)
            lastPostedKey = key
            lastPostAt = SystemClock.elapsedRealtime()
        } else if (!dismissedInSession && key != lastPostedKey && !heldWhileScreenOff()) {
            if (hasNotificationPermission()) {
                val notif = buildNotification(content, requestPromoted, useDynamicIcon)
                nm.notify(NOTIF_ID, notif)
                lastPostedKey = key
                lastPostAt = SystemClock.elapsedRealtime()
            } else {
                // Keep null so granting POST_NOTIFICATIONS later posts immediately.
                lastPostedKey = null
            }
        }

        syncOverlay(overlayActive)
        return true
    }

    /**
     * The figures change every sample, and each post wakes system UI and redraws the status-bar
     * icon for a screen nobody is looking at. The always-on display still shows the notification,
     * so it is refreshed now and then rather than left frozen until the screen comes on.
     */
    private fun heldWhileScreenOff(): Boolean =
        !power.isInteractive && SystemClock.elapsedRealtime() - lastPostAt < SCREEN_OFF_POST_MS

    private fun detectSystemOrUserDemotion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || demotedInSession || dismissedInSession) return
        // Only a post that asked for promotion can tell us anything; an icon-style post is unpromoted by design.
        if (lastPostedKey?.requestPromoted != true) return
        // Inputs change every sample, and each check copies the whole notification (icon bitmap
        // included) back over binder; a demotion that takes a few seconds longer to notice is fine.
        val now = SystemClock.elapsedRealtime()
        if (now - lastDemotionCheckAt < DEMOTION_CHECK_MS) return
        lastDemotionCheckAt = now
        val active = runCatching { nm.activeNotifications.firstOrNull { it.id == NOTIF_ID } }.getOrNull() ?: return
        val isPromoted = (active.notification.flags and Notification.FLAG_PROMOTED_ONGOING) != 0
        if (isPromoted) {
            wasPromotedInSession = true
            missedPromotions = 0
        } else if (wasPromotedInSession && ++missedPromotions >= DEMOTION_STRIKES) {
            // The flag can drop for a moment around screen-off and lock-screen changes; giving up
            // on the first miss left the chip gone for the rest of a recording. A user turning Live
            // Updates off is caught by canPostPromotedNotifications(), so this only needs to stop
            // fighting a system that keeps refusing.
            demotedInSession = true
        }
    }

    private fun desiredForegroundTypes(overlayActive: Boolean, monitoringActive: Boolean): Int {
        val hasLocation = hasLocationPermission() && !locationTypeRejected
        return when {
            overlayActive && hasLocation ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

            overlayActive -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

            monitoringActive && hasLocation -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION

            else -> 0
        }
    }

    private fun startForegroundWithFallback(
        notification: Notification,
        desiredTypes: Int,
        overlayActive: Boolean,
    ): Boolean {
        val primary = runCatching {
            startForeground(NOTIF_ID, notification, desiredTypes)
        }
        if (primary.isSuccess) {
            currentFgsTypes = desiredTypes
            return true
        }
        Log.w(TAG, "startForeground(types=$desiredTypes) rejected", primary.exceptionOrNull())
        if (overlayActive && (desiredTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) != 0) {
            locationTypeRejected = true
            val fallback = runCatching {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
            if (fallback.isSuccess) {
                currentFgsTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                return true
            }
            Log.w(TAG, "startForeground(SPECIAL_USE) fallback failed", fallback.exceptionOrNull())
        }
        return false
    }

    private fun promoteMinimalAndStop() {
        val fallbackNotif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hud)
            .setContentTitle(getString(R.string.app_name))
            .setOngoing(true)
            .setSilent(true)
            .build()
        val type = if (hasLocationPermission()) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        val _ = runCatching { startForeground(NOTIF_ID, fallbackNotif, type) }
        stopSelf()
    }

    private fun syncOverlay(overlayActive: Boolean) {
        if (overlayActive && hudOverlay == null) {
            val created = HudOverlay(this, vm)
            if (created.attach()) {
                hudOverlay = created
                overlayRunning = true
            } else {
                overlayRunning = false
                vm.setOverlayEnabled(false)
            }
        } else if (!overlayActive && hudOverlay != null) {
            detachOverlay()
        }
    }

    private fun detachOverlay() {
        hudOverlay?.detach()
        hudOverlay = null
        overlayRunning = false
    }

    private fun buildNotification(
        content: MonitorNotificationContent,
        requestPromoted: Boolean,
        useDynamicIcon: Boolean,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val dismissedIntent = PendingIntent.getService(
            this,
            REQ_DISMISSED,
            Intent(this, MonitorService::class.java).setAction(ACTION_NOTIFICATION_DISMISSED),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (stopLabelRes, stopAction, stopReqCode) = when (content.stopAction) {
            StopAction.STOP_RECORDING -> Triple(R.string.notif_action_stop_recording, ACTION_STOP_RECORDING, REQ_STOP_RECORDING)
            StopAction.STOP_MONITORING -> Triple(R.string.notif_action_stop_monitoring, ACTION_STOP_MONITORING, REQ_STOP_MONITORING)
            StopAction.CLOSE_HUD -> Triple(R.string.notif_action_close_hud, ACTION_CLOSE_HUD, REQ_CLOSE_HUD)
        }
        val stopIntent = PendingIntent.getService(
            this,
            stopReqCode,
            Intent(this, MonitorService::class.java).setAction(stopAction),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val channelId = if (useDynamicIcon && content.iconSpec != null) ICON_CHANNEL_ID else CHANNEL_ID
        val builder = NotificationCompat.Builder(this, channelId)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setSubText(content.subText)
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissedIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setRequestPromotedOngoing(requestPromoted)
            .addAction(0, getString(stopLabelRes), stopIntent)
            .addAction(0, getString(R.string.notif_action_open), openIntent)

        content.badge?.let { builder.setLargeIcon(iconRenderer.renderBadge(it)) }
        // A meter reads faster than a number: where the needle sits between the poor, fair and good
        // bands. ProgressStyle exists from Android 16; earlier versions keep the plain layout.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) content.meter?.let { builder.setStyle(meterStyle(it)) }

        if (content.recordingStartedAtMs != null) {
            // Native chronometer ticks elapsed recording time in SystemUI without waking the app.
            builder
                .setWhen(content.recordingStartedAtMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
        } else {
            builder
                .setShowWhen(false)
                .setUsesChronometer(false)
        }

        if (requestPromoted) {
            // The chip's text cannot be coloured, so its icon carries strength as lit bars.
            builder.setSmallIcon(signalIcon(content.signalLevel))
            content.shortCriticalText?.let { builder.setShortCriticalText(it) }
        } else if (useDynamicIcon && content.iconSpec != null) {
            builder.setSmallIcon(iconRenderer.render(content.iconSpec))
        } else {
            builder.setSmallIcon(R.drawable.ic_stat_hud)
        }

        val built = builder.build()
        return if (requestPromoted) withMetricStyle(built, content.metrics) else built
    }

    /**
     * NotificationCompat has no MetricStyle yet, so on Android 17.1+ the finished notification is
     * reopened as a platform builder and its progress meter swapped for figures, which read better
     * on the lock screen and always-on display. Anything unexpected keeps the compat version.
     */
    private fun withMetricStyle(notification: Notification, metrics: List<MetricSpec>): Notification {
        if (metrics.isEmpty() || Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN_1) return notification
        return runCatching {
            val style = Notification.MetricStyle().setMetrics(
                metrics.map { m ->
                    val value = if (m.intValue != null) {
                        Notification.Metric.FixedInt(m.intValue, m.unit)
                    } else {
                        Notification.Metric.FixedText(m.text.orEmpty())
                    }
                    Notification.Metric(value, m.label)
                },
            )
            Notification.Builder.recoverBuilder(this, notification).setStyle(style).build()
        }.getOrDefault(notification)
    }

    private fun meterStyle(m: MeterSpec): NotificationCompat.ProgressStyle {
        val t = m.thresholds
        val min = MeterSpec.MIN_DBM
        return NotificationCompat.ProgressStyle()
            // Keep each band its own colour instead of tinting everything up to the needle.
            .setStyledByProgress(false)
            .setProgressSegments(
                listOf(
                    NotificationCompat.ProgressStyle.Segment(t.rsrpFair - min).setColor(QualityColors.POOR),
                    NotificationCompat.ProgressStyle.Segment(t.rsrpGood - t.rsrpFair).setColor(QualityColors.FAIR),
                    NotificationCompat.ProgressStyle.Segment(MeterSpec.MAX_DBM - t.rsrpGood).setColor(QualityColors.GOOD),
                ),
            )
            .setProgress(m.rsrp - min)
            .setProgressTrackerIcon(iconRenderer.renderTracker(t.rsrpQuality(m.rsrp)))
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "CellScope/Monitor"
        private const val CHANNEL_ID = "monitor"
        private const val ICON_CHANNEL_ID = "monitor_icon"
        private const val LEGACY_HUD_CHANNEL_ID = "hud"
        private const val NOTIF_ID = 7

        private const val ACTION_SYNC = "dev.satotek.cellscope.monitor.SYNC"
        private const val ACTION_REFRESH_NOTIFICATION = "dev.satotek.cellscope.monitor.REFRESH_NOTIFICATION"
        private const val ACTION_STOP_RECORDING = "dev.satotek.cellscope.monitor.STOP_RECORDING"
        private const val ACTION_STOP_MONITORING = "dev.satotek.cellscope.monitor.STOP_MONITORING"
        private const val ACTION_CLOSE_HUD = "dev.satotek.cellscope.monitor.CLOSE_HUD"
        private const val DEMOTION_STRIKES = 3
        private const val DEMOTION_CHECK_MS = 10_000L
        private const val SCREEN_OFF_POST_MS = 60_000L
        private const val ACTION_NOTIFICATION_DISMISSED = "dev.satotek.cellscope.monitor.NOTIF_DISMISSED"

        private const val REQ_OPEN = 1
        private const val REQ_STOP_RECORDING = 2
        private const val REQ_STOP_MONITORING = 3
        private const val REQ_CLOSE_HUD = 4
        private const val REQ_DISMISSED = 5
        private const val REQ_RESUME = 6
        private const val RESUME_NOTIF_ID = 8

        /** Whether MonitorService is currently alive in this process. */
        @Volatile var running = false
            private set

        /** The saved overlay preference survives a killed process; this says whether the HUD is up. */
        @Volatile var overlayRunning = false
            private set

        fun start(ctx: Context) {
            val intent = Intent(ctx, MonitorService::class.java).setAction(ACTION_SYNC)
            runCatching { ctx.startForegroundService(intent) }
                .onFailure { Log.w(TAG, "Unable to start MonitorService from current app state", it) }
        }

        /**
         * Background monitoring cannot restart itself from the background: without background
         * location access the location-type service is refused, and cell info needs location.
         * A tap brings the app to the foreground, where the normal start succeeds.
         */
        fun postResumeNotification(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
            val open = PendingIntent.getActivity(
                ctx,
                REQ_RESUME,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notif = NotificationCompat.Builder(ctx, ICON_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_hud)
                .setContentTitle(ctx.getString(R.string.notif_resume_title))
                .setContentText(ctx.getString(R.string.notif_resume_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(RESUME_NOTIF_ID, notif)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, MonitorService::class.java))
        }

        fun refreshNotification(ctx: Context) {
            if (!running) return
            val intent = Intent(ctx, MonitorService::class.java).setAction(ACTION_REFRESH_NOTIFICATION)
            val _ = runCatching { ctx.startService(intent) }
        }
    }

    private fun signalIcon(level: Int): Int = when (level) {
        1 -> R.drawable.ic_stat_signal_1
        2 -> R.drawable.ic_stat_signal_2
        3 -> R.drawable.ic_stat_signal_3
        4 -> R.drawable.ic_stat_signal_4
        else -> R.drawable.ic_stat_hud
    }
}

/** The notification's words from resources; shared with the settings preview so both read the same. */
internal fun monitorLabels(res: android.content.res.Resources) = MonitorLabels(
    appName = res.getString(R.string.app_name),
    recording = res.getString(R.string.notif_recording),
    monitoring = res.getString(R.string.notif_monitoring),
    hud = res.getString(R.string.overlay_running),
    waiting = res.getString(R.string.notif_waiting),
    good = res.getString(R.string.quality_good),
    fair = res.getString(R.string.quality_fair),
    poor = res.getString(R.string.quality_poor),
    band = res.getString(R.string.status_bar_band),
    outOfService = res.getString(R.string.dashboard_out_of_service),
    emergencyOnly = res.getString(R.string.dashboard_emergency),
    radioOff = res.getString(R.string.no_service_radio_off_short),
    noServiceChip = res.getString(R.string.no_service_chip),
)
