package dev.satotek.cellscope

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.graphics.Bitmap
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.data.storage.ExportFormat
import java.io.OutputStream
import dev.satotek.cellscope.data.storage.LogImportSummary
import dev.satotek.cellscope.data.storage.MigrationState
import dev.satotek.cellscope.data.storage.RangePreview
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StructuredMigrationState
import dev.satotek.cellscope.data.storage.TrackRangeResult
import dev.satotek.cellscope.data.storage.StorageUsage
import java.io.InputStream
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.data.root.RootShell
import dev.satotek.cellscope.data.speed.SpeedTestController
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.overlay.HudSize
import dev.satotek.cellscope.ui.theme.Appearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

class MainViewModel(private val dependencies: AppDependencies) : ViewModel() {

    private val engine = dependencies.engine
    val selectedSub: StateFlow<Int> = engine.selectedSub
    private val storage = dependencies.storage
    private val history = dependencies.history
    val storageLastWriteMs: StateFlow<Long> = storage.lastWriteMs
    val sessions: StateFlow<List<SessionRecord>> = storage.sessions
    val activeSession: StateFlow<SessionRecord?> = storage.activeSession
    val snapshots: StateFlow<List<SnapshotRecord>> = storage.snapshots
    val storageUsage: StateFlow<StorageUsage> = storage.storageUsage
    val migrationState: StateFlow<MigrationState> = dependencies.migrator.state
    val structuredMigrationState: StateFlow<StructuredMigrationState> = dependencies.structuredMigrator.state

    val state: StateFlow<Snapshot> = engine.state
    private val visitedStore = dependencies.visits
    val visitedCells = visitedStore.entries
    val visitedSites = visitedStore.sites

    val placeName = dependencies.places.name
    fun resolvePlace(lat: Double, lon: Double) = dependencies.places.update(lat, lon)
    val visitStoreFailed = visitedStore.failed
    fun reloadVisitedCells() = viewModelScope.launch { visitedStore.reload() }
    fun setVisitNote(key: String, note: String) = viewModelScope.launch { visitedStore.setNote(key, note) }

    private val settings = dependencies.settings

    // ---- update check --------------------------------------------------------------------------
    private val updates = dependencies.updates
    val update: StateFlow<dev.satotek.cellscope.data.update.UpdateState> = updates.state
    private val _updateAuto = MutableStateFlow(settings.updateAuto)
    val updateAuto: StateFlow<Boolean> = _updateAuto
    fun checkForUpdates() = viewModelScope.launch { updates.check() }

    private val installer = dependencies.updateInstaller
    val install: StateFlow<dev.satotek.cellscope.data.update.InstallState> = installer.state
    /** Debug builds are another package under another key; a release APK can never update them. */
    val canInstallUpdates = !BuildConfig.DEBUG
    fun installUpdate() {
        val release = (update.value as? dev.satotek.cellscope.data.update.UpdateState.Available)?.latest ?: return
        val route = when {
            state.value.root.available != true -> dev.satotek.cellscope.data.update.InstallRoute.PACKAGE_INSTALLER
            _privApp.value == PrivAppInstaller.State.ACTIVE -> dev.satotek.cellscope.data.update.InstallRoute.ROOT_PRIVAPP
            else -> dev.satotek.cellscope.data.update.InstallRoute.ROOT
        }
        viewModelScope.launch { installer.install(release, route) }
    }
    fun dismissInstall() = installer.dismiss()
    fun installConfirmationShown() = installer.confirmationShown()
    fun setUpdateAuto(on: Boolean) {
        _updateAuto.value = on; settings.updateAuto = on
        if (on && updates.isDue()) checkForUpdates()
    }

    private val _pollIntervalMs = MutableStateFlow(settings.pollIntervalMs)
    val pollIntervalMs: StateFlow<Long> = _pollIntervalMs
    val recording get() = _recordingFlow.value

    private val _pingHost = MutableStateFlow(settings.pingHost)
    val pingHost: StateFlow<String> = _pingHost
    private val _pingEnabled = MutableStateFlow(settings.pingEnabled)
    val pingEnabled: StateFlow<Boolean> = _pingEnabled

    // ---- priv-app self-install ------------------------------------------------------------
    private val _privApp = MutableStateFlow<PrivAppInstaller.State?>(null)
    val privApp: StateFlow<PrivAppInstaller.State?> = _privApp
    private val _privAppError = MutableStateFlow<String?>(null)
    val privAppError: StateFlow<String?> = _privAppError

    fun refreshPrivApp() = viewModelScope.launch {
        if (state.value.root.available == true) _privApp.value = PrivAppInstaller.state(engine.isPrivileged())
    }
    fun installPrivApp() = viewModelScope.launch {
        _privAppError.value = dependencies.device.installPrivApp()
        refreshPrivApp()
    }
    fun uninstallPrivApp() = viewModelScope.launch { _privAppError.value = PrivAppInstaller.uninstall(); refreshPrivApp() }
    fun rebootDevice() = viewModelScope.launch { PrivAppInstaller.reboot() }

    // ---- RAT lock (priv-app) & connectivity toggles (root) -------------------------------------
    private val _ratLock = MutableStateFlow<RatLock.Mode?>(null)
    val ratLock: StateFlow<RatLock.Mode?> = _ratLock
    private val _ratLockRaw = MutableStateFlow<Long?>(null)
    val ratLockRaw: StateFlow<Long?> = _ratLockRaw
    private val _ratLockError = MutableStateFlow<String?>(null)
    val ratLockError: StateFlow<String?> = _ratLockError
    private val _ratTileCycle = MutableStateFlow(settings.ratTileCycle)
    val ratTileCycle: StateFlow<List<RatLock.Mode>> = _ratTileCycle

    fun setRatTileCycle(modes: List<RatLock.Mode>) {
        val clean = RatLock.normalizeCycle(modes)
        _ratTileCycle.value = clean
        settings.ratTileCycle = clean
    }

    fun toggleRatTileMode(mode: RatLock.Mode) {
        val cur = _ratTileCycle.value
        val next = if (mode in cur) {
            if (cur.size <= 2) return
            cur - mode
        } else {
            cur + mode
        }
        setRatTileCycle(next)
    }

    fun refreshRatLock() {
        val raw = engine.allowedNetworkTypes()
        _ratLockRaw.value = raw; _ratLock.value = raw?.let { RatLock.Mode.of(it) }
    }
    fun setRatLock(mode: RatLock.Mode) = viewModelScope.launch {
        val err = withContext(Dispatchers.IO) { engine.setRatLock(mode) }
        _ratLockError.value = err
        if (err != null) {
            refreshRatLock()
            return@launch
        }
        // PhoneInterfaceManager applies setAllowedNetworkTypesForReason asynchronously on the
        // telephony thread, so an immediate readback can still return the previous bitmask.
        var raw = withContext(Dispatchers.IO) { engine.allowedNetworkTypes() }
        var tries = 0
        while (raw != null && RatLock.Mode.of(raw) != mode && tries < 6) {
            delay(60L)
            raw = withContext(Dispatchers.IO) { engine.allowedNetworkTypes() }
            tries++
        }
        _ratLockRaw.value = raw
        _ratLock.value = raw?.let { RatLock.Mode.of(it) }
    }

    private val _wifiOn = MutableStateFlow(false)
    val wifiOn: StateFlow<Boolean> = _wifiOn
    private val _airplaneOn = MutableStateFlow(false)
    val airplaneOn: StateFlow<Boolean> = _airplaneOn
    private val _reconnecting = MutableStateFlow(false)
    val reconnecting: StateFlow<Boolean> = _reconnecting

    fun refreshConnectivity() {
        val connectivity = dependencies.device.connectivity()
        _wifiOn.value = connectivity.wifiOn
        _airplaneOn.value = connectivity.airplaneOn
    }
    fun setWifi(on: Boolean) = viewModelScope.launch {
        RootShell.run("svc wifi ${if (on) "enable" else "disable"}", 5); delay(500); refreshConnectivity()
    }
    fun setAirplane(on: Boolean) = viewModelScope.launch {
        RootShell.run("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}", 5); delay(500); refreshConnectivity()
    }
    /** Airplane on → off: forces a fresh registration so cell reselection / RAT lock effects can be observed. */
    fun reconnect() = viewModelScope.launch {
        _reconnecting.value = true
        RootShell.run("cmd connectivity airplane-mode enable", 5); delay(3000)
        RootShell.run("cmd connectivity airplane-mode disable", 5); delay(500)
        refreshConnectivity(); _reconnecting.value = false
    }

    fun setPingHost(h: String) { _pingHost.value = h.trim(); settings.pingHost = h.trim() }
    fun setPingEnabled(on: Boolean) { _pingEnabled.value = on; settings.pingEnabled = on; engine.onPingEnabledChanged(on) }

    private val _speedServer = MutableStateFlow(settings.speedServer)
    val speedServer: StateFlow<String> = _speedServer
    fun setSpeedServer(s: String) { _speedServer.value = s.trim(); settings.speedServer = s.trim() }

    private val speed = SpeedTestController(
        scope = viewModelScope,
        store = dependencies.speedStore,
        snapshot = { state.value },
        server = { _speedServer.value },
        elapsedRealtimeNanos = android.os.SystemClock::elapsedRealtimeNanos,
        onStoreChanged = { refreshStorageUsage() },
        measure = dependencies.device::measureSpeed,
    )
    val speedState = speed.speedState
    val speedResults = speed.speedResults
    fun startSpeedTest() = speed.start()
    fun cancelSpeedTest() = speed.cancel()
    fun deleteSpeedResult(result: SpeedResult) = speed.delete(result)
    suspend fun writeSpeedCsv(dir: File): File = withContext(Dispatchers.IO) { speed.writeSpeedCsv(dir) }

    /** Read by every CellScopeTheme host (activity, overlay). */
    private val _appearance = MutableStateFlow(Appearance(settings.themeMode, settings.pureBlack, settings.accentSeed, settings.signalThresholds))
    val appearance: StateFlow<Appearance> = _appearance
    fun setThemeMode(mode: String) { _appearance.update { it.copy(mode = mode) }; settings.themeMode = mode; dependencies.applyThemeMode(mode) }
    fun setPureBlack(on: Boolean) { _appearance.update { it.copy(pureBlack = on) }; settings.pureBlack = on }
    fun setAccentSeed(argb: Int) { _appearance.update { it.copy(seed = argb) }; settings.accentSeed = argb }
    fun setSignalThresholds(thresholds: SignalThresholds) { _appearance.update { it.copy(thresholds = thresholds) }; settings.signalThresholds = thresholds }

    /** Home gesture enters PiP. Default on; the header icon still works when this is off. */
    private val _pipAuto = MutableStateFlow(settings.pipAuto)
    val pipAuto: StateFlow<Boolean> = _pipAuto
    fun setPipAuto(on: Boolean) { _pipAuto.value = on; settings.pipAuto = on }

    private val _keepScreenOn = MutableStateFlow(settings.keepScreenOn)
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn
    fun setKeepScreenOn(on: Boolean) { _keepScreenOn.value = on; settings.keepScreenOn = on }

    private val _overlayEnabled = MutableStateFlow(settings.overlayEnabled)
    val overlayEnabled: StateFlow<Boolean> = _overlayEnabled
    fun setOverlayEnabled(on: Boolean) {
        _overlayEnabled.value = on
        settings.overlayEnabled = on
        reconcileForegroundService()
    }
    /** After returning from permission settings or opening the app: sync the overlay pref and FGS. */
    fun reconcileOverlay() {
        val want = settings.overlayEnabled
        val can = dependencies.device.canDrawOverlays()
        if (want && can) {
            _overlayEnabled.value = true
        } else if (want && !can) {
            _overlayEnabled.value = false
            settings.overlayEnabled = false
        }
        reconcileForegroundService()
    }

    private val _backgroundMonitoring = MutableStateFlow(settings.backgroundMonitoring)
    val backgroundMonitoring: StateFlow<Boolean> = _backgroundMonitoring
    fun setBackgroundMonitoring(on: Boolean) {
        _backgroundMonitoring.value = on
        settings.backgroundMonitoring = on
        reconcileForegroundService()
    }

    private val _statusBarMetric = MutableStateFlow(settings.statusBarMetric)
    val statusBarMetric: StateFlow<StatusBarMetric> = _statusBarMetric
    fun setStatusBarMetric(metric: StatusBarMetric) {
        _statusBarMetric.value = metric
        settings.statusBarMetric = metric
    }

    private val _statusBarStyle = MutableStateFlow(settings.statusBarStyle)
    val statusBarStyle: StateFlow<StatusBarStyle> = _statusBarStyle
    fun setStatusBarStyle(style: StatusBarStyle) {
        _statusBarStyle.value = style
        settings.statusBarStyle = style
    }

    private val _mapTrackMetric = MutableStateFlow(settings.mapTrackMetric)
    val mapTrackMetric: StateFlow<TrackMetric> = _mapTrackMetric
    fun setMapTrackMetric(metric: TrackMetric) {
        _mapTrackMetric.value = metric
        settings.mapTrackMetric = metric
    }

    private val _mapShowSites = MutableStateFlow(settings.mapShowSites)
    val mapShowSites: StateFlow<Boolean> = _mapShowSites
    fun setMapShowSites(on: Boolean) {
        _mapShowSites.value = on
        settings.mapShowSites = on
    }

    private val _mapShowEvents = MutableStateFlow(settings.mapShowEvents)
    val mapShowEvents: StateFlow<Boolean> = _mapShowEvents
    fun setMapShowEvents(on: Boolean) {
        _mapShowEvents.value = on
        settings.mapShowEvents = on
    }
    private val _retentionDays = MutableStateFlow(settings.retentionDays)
    val retentionDays: StateFlow<Int> = _retentionDays
    fun setRetentionDays(days: Int) {
        val normalized = RetentionPolicy.normalizeRetentionDays(days)
        _retentionDays.value = normalized
        settings.retentionDays = normalized
        applyRetentionPolicy()
    }

    private val _sizeCapMb = MutableStateFlow(settings.sizeCapMb)
    val sizeCapMb: StateFlow<Int> = _sizeCapMb
    fun setSizeCapMb(mb: Int) {
        val normalized = RetentionPolicy.normalizeSizeCapMb(mb)
        _sizeCapMb.value = normalized
        settings.sizeCapMb = normalized
        applyRetentionPolicy()
    }

    private val _alwaysRecord = MutableStateFlow(settings.alwaysRecord)
    val alwaysRecord: StateFlow<Boolean> = _alwaysRecord
    fun setAlwaysRecord(on: Boolean) {
        _alwaysRecord.value = on
        settings.alwaysRecord = on
        storage.setAlwaysRecord(on)
    }

    private val _recordingFrame = MutableStateFlow(settings.recordingFrame)
    val recordingFrame: StateFlow<Boolean> = _recordingFrame
    fun setRecordingFrame(on: Boolean) {
        _recordingFrame.value = on
        settings.recordingFrame = on
    }

    private fun applyRetentionPolicy() {
        val retentionMs = RetentionPolicy.retentionMsForDays(_retentionDays.value)
        val capBytes = RetentionPolicy.sizeCapBytesForMb(_sizeCapMb.value)
        viewModelScope.launch { storage.updateRetentionPolicy(retentionMs, capBytes) }
    }

    fun refreshStorageUsage() = viewModelScope.launch { storage.refreshStorageUsage() }

    /**
     * Keeps the single foreground service running whenever CSV recording, background monitoring,
     * or the HUD overlay is active. Callers invoke this from foreground user actions or
     * Activity.onResume() so Android 14+ while-in-use restrictions for location FGS are met.
     */
    fun reconcileForegroundService() {
        val overlayActive = _overlayEnabled.value && dependencies.device.canDrawOverlays()
        val monitoringActive = (_recordingFlow.value || _backgroundMonitoring.value) && engine.hasPermissions()
        dependencies.device.syncMonitorService(overlayActive || monitoringActive)
    }

    fun onNotificationPermissionChanged() {
        dependencies.device.refreshMonitorNotification()
    }

    private val _hudPage = MutableStateFlow(HudPage.SERVING)
    val hudPage: StateFlow<HudPage> = _hudPage
    fun cycleHud() { _hudPage.value = _hudPage.value.next() }

    private val _hudSize = MutableStateFlow(settings.hudSize)
    val hudSize: StateFlow<HudSize> = _hudSize
    fun setHudSize(size: HudSize) { _hudSize.value = size; settings.hudSize = size }

    private val _hudOpacity = MutableStateFlow(settings.hudOpacity)
    val hudOpacity: StateFlow<Int> = _hudOpacity
    fun setHudOpacity(percent: Int) {
        val clamped = percent.coerceIn(60, 100)
        _hudOpacity.value = clamped; settings.hudOpacity = clamped
    }

    private val _hudPosDp = MutableStateFlow(settings.hudPosDp)
    val hudPosDp: StateFlow<Pair<Int, Int>?> = _hudPosDp
    fun setHudPosDp(pos: Pair<Int, Int>?) { _hudPosDp.value = pos; settings.hudPosDp = pos }

    // ---- snapshot card ----------------------------------------------------------------------
    private val _snapshotIncludeLocation = MutableStateFlow(settings.snapshotIncludeLocation)
    val snapshotIncludeLocation: StateFlow<Boolean> = _snapshotIncludeLocation
    fun setSnapshotIncludeLocation(on: Boolean) { _snapshotIncludeLocation.value = on; settings.snapshotIncludeLocation = on }

    private val _snapshotSaveGallery = MutableStateFlow(settings.snapshotSaveGallery)
    val snapshotSaveGallery: StateFlow<Boolean> = _snapshotSaveGallery
    fun setSnapshotSaveGallery(on: Boolean) { _snapshotSaveGallery.value = on; settings.snapshotSaveGallery = on }

    private val _snapshotIncludeDetails = MutableStateFlow(settings.snapshotIncludeDetails)
    val snapshotIncludeDetails: StateFlow<Boolean> = _snapshotIncludeDetails
    fun setSnapshotIncludeDetails(on: Boolean) { _snapshotIncludeDetails.value = on; settings.snapshotIncludeDetails = on }

    private val _snapshotIncludeDevice = MutableStateFlow(settings.snapshotIncludeDevice)
    val snapshotIncludeDevice: StateFlow<Boolean> = _snapshotIncludeDevice
    fun setSnapshotIncludeDevice(on: Boolean) { _snapshotIncludeDevice.value = on; settings.snapshotIncludeDevice = on }

    private val _snapshotState = MutableStateFlow<SnapshotState>(SnapshotState.Idle)
    val snapshotState: StateFlow<SnapshotState> = _snapshotState
    private val _snapshotRender = MutableStateFlow<SnapshotRenderRequest?>(null)
    val snapshotRender: StateFlow<SnapshotRenderRequest?> = _snapshotRender

    fun takeSnapshot() {
        if (_snapshotState.value is SnapshotState.Capturing) return
        viewModelScope.launch {
            _snapshotState.value = SnapshotState.Capturing
            val includeLocation = _snapshotIncludeLocation.value
            val saveToGallery = _snapshotSaveGallery.value
            val snap = state.value.let {
                if (includeLocation) it else it.copy(
                    location = null,
                    locationAccuracyM = null,
                    locationAltitudeM = null,
                    locationSpeedMps = null,
                    locationBearing = null,
                    locationHasBearing = false,
                )
            }
            val takenAt = System.currentTimeMillis()
            val map = if (includeLocation) {
                withTimeoutOrNull(5_000) {
                    val loc = snap.location ?: return@withTimeoutOrNull null
                    dependencies.device.fetchMap(loc.first, loc.second)
                }
            } else null
            _snapshotRender.value = SnapshotRenderRequest(
                snap, map, takenAt, includeLocation, saveToGallery,
                includeDetails = _snapshotIncludeDetails.value, includeDevice = _snapshotIncludeDevice.value,
            )
        }
    }

    fun onSnapshotCaptured(bitmap: Bitmap) {
        val req = _snapshotRender.value ?: return
        viewModelScope.launch {
            val result = runCatching {
                val (png, record) = withContext(Dispatchers.IO) {
                    dependencies.device.writeSnapshot(
                        bitmap = bitmap,
                        snapshot = req.snapshot,
                        takenAt = req.takenAt,
                        includeLocation = req.includeLocation,
                        saveToGallery = req.saveToGallery,
                        sessionId = storage.activeSession.value?.id,
                    )
                }
                storage.insertSnapshot(record)
                png
            }
            _snapshotRender.value = null
            _snapshotState.value = result.fold(
                onSuccess = { SnapshotState.Done(it) },
                onFailure = { SnapshotState.Error(it.message ?: "failed") },
            )
        }
    }

    fun refreshSnapshots() = viewModelScope.launch { storage.refreshSnapshots() }

    fun deleteSnapshots(filePaths: Collection<String>) {
        if (filePaths.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dependencies.device.deleteSnapshotFiles(filePaths) }
            storage.deleteSnapshots(filePaths)
        }
    }

    fun onSnapshotFailed(msg: String) {
        _snapshotRender.value = null
        _snapshotState.value = SnapshotState.Error(msg)
    }

    fun ackSnapshotState() {
        val s = _snapshotState.value
        if (s is SnapshotState.Done || s is SnapshotState.Error) _snapshotState.value = SnapshotState.Idle
    }

    /** gNB identifier length used to split NCI into gNB / cell (operator-specific, 22..32). */
    private val _gnbBits = MutableStateFlow(settings.gnbBits)
    val gnbBits: StateFlow<Int> = _gnbBits
    fun setGnbBits(bits: Int) {
        val b = bits.coerceIn(22, 32)
        _gnbBits.value = b; settings.gnbBits = b
        engine.refreshTelephony()
    }

    /**
     * A restored backup rewrites the prefs file underneath the StateFlows, which were seeded
     * once in the constructor. Push every value back through the normal setters so their side
     * effects run too (polling cadence, ping job, NCI split, overlay service).
     */
    fun reloadPrefs() {
        setPollInterval(settings.pollIntervalMs)
        setPingHost(settings.pingHost)
        setPingEnabled(settings.pingEnabled)
        setSpeedServer(settings.speedServer)
        setThemeMode(settings.themeMode)
        setPureBlack(settings.pureBlack)
        setAccentSeed(settings.accentSeed)
        setSignalThresholds(settings.signalThresholds)
        setPipAuto(settings.pipAuto)
        setKeepScreenOn(settings.keepScreenOn)
        setGpsEnabled(settings.gpsEnabled)
        setSnapshotIncludeLocation(settings.snapshotIncludeLocation)
        setSnapshotSaveGallery(settings.snapshotSaveGallery)
        setSnapshotIncludeDetails(settings.snapshotIncludeDetails)
        setSnapshotIncludeDevice(settings.snapshotIncludeDevice)
        setHudSize(settings.hudSize)
        setHudOpacity(settings.hudOpacity)
        setHudPosDp(settings.hudPosDp)
        setRatTileCycle(settings.ratTileCycle)
        setBackgroundMonitoring(settings.backgroundMonitoring)
        setStatusBarMetric(settings.statusBarMetric)
        setStatusBarStyle(settings.statusBarStyle)
        setMapTrackMetric(settings.mapTrackMetric)
        setMapShowSites(settings.mapShowSites)
        setMapShowEvents(settings.mapShowEvents)
        setRetentionDays(settings.retentionDays)
        setSizeCapMb(settings.sizeCapMb)
        setAlwaysRecord(settings.alwaysRecord)
        setRecordingFrame(settings.recordingFrame)
        setGnbBits(settings.gnbBits)
        setUpdateAuto(settings.updateAuto)
        if (state.value.root.available == true) engine.applyRootEnabled(settings.rootEnabled != false)
        viewModelScope.launch {
            speed.reloadAsync()
            visitedStore.reload()
            storage.refreshSnapshots()
        }
        reconcileOverlay()   // permission-gated: never start the service blindly
    }

    init {
        engine.startStorage {
            dependencies.migrator.migrate()
            dependencies.structuredMigrator.migrate()
            speed.reloadAsync()
            visitedStore.reload()
            storage.refreshSnapshots()
            storage.refreshStorageUsage()
        }
        viewModelScope.launch { engine.selectedSub.drop(1).collect { refreshRatLock() } }
        if (_updateAuto.value && updates.isDue()) checkForUpdates()
    }

    /** Not persisted. Ignored when [subId] is not in the active list. */
    fun setSelectedSub(subId: Int) = engine.setSelectedSub(subId)

    fun onPermissionsResult() {
        engine.onPermissionsResult()
        refreshRatLock(); refreshConnectivity()
    }

    /** The HUD can start from a Quick Settings tile with no activity, which is what normally starts sampling. */
    fun ensureSampling() {
        if (engine.ensureSampling()) {
            refreshRatLock(); refreshConnectivity()
        }
    }

    fun setPollInterval(ms: Long) {
        val clamped = ms.coerceIn(500L, 10_000L)
        _pollIntervalMs.value = clamped
        settings.pollIntervalMs = clamped
        engine.onPollIntervalChanged()
    }

    fun flushStorage() = engine.flushStorage()

    fun clearHistory() = engine.clearHistory()

    // ---- root -------------------------------------------------------------------------------

    fun probeRoot() = engine.probeRoot(onRootAvailable = { refreshPrivApp() })

    fun setRootEnabled(on: Boolean) = engine.setRootEnabled(on)

    // ---- recording / location ----------------------------------------------------------------

    private val _gpsEnabled = MutableStateFlow(settings.gpsEnabled)
    val gpsEnabled: StateFlow<Boolean> = _gpsEnabled
    fun setGpsEnabled(on: Boolean) {
        _gpsEnabled.value = on
        settings.gpsEnabled = on
        engine.onGpsEnabledChanged(on)
    }

    private val _recordingFlow = MutableStateFlow(false)
    val recordingFlow: StateFlow<Boolean> = _recordingFlow
    private val _recordingStartedAtMs = MutableStateFlow<Long?>(null)
    val recordingStartedAtMs: StateFlow<Long?> = _recordingStartedAtMs

    fun startRecording(retroactiveMinutes: Int = 0): Boolean =
        startRecordingFrom(System.currentTimeMillis() - retroactiveMinutes.coerceAtLeast(0) * 60_000L)

    /** Starts a session whose range begins at [startAt]; a past time pulls earlier samples into it. */
    fun startRecordingFrom(startAt: Long): Boolean {
        if (_recordingFlow.value) return true
        val now = System.currentTimeMillis()
        _recordingFlow.value = true
        _recordingStartedAtMs.value = startAt
        // Open the write gate before draining in-memory history so subsequent ticks queue directly.
        storage.setRecordingPending(true)
        val (backfillSamples, backfillEvents) = if (startAt < now) {
            history.takeUnpersistedInRange(startAt, now)
        } else {
            emptyList<SampleRecord>() to emptyList()
        }
        reconcileForegroundService()
        viewModelScope.launch {
            storage.startRecording(
                startAtMs = startAt.coerceAtMost(now),
                backfillSamples = backfillSamples,
                backfillEvents = backfillEvents,
            )
        }
        return true
    }

    fun toggleRecording(): Boolean = setRecording(!_recordingFlow.value)

    fun setRecording(on: Boolean, retroactiveMinutes: Int = 0): Boolean {
        if (on) return startRecording(retroactiveMinutes)
        stopRecording()
        return false
    }

    fun stopRecording() {
        if (!_recordingFlow.value) return
        _recordingFlow.value = false
        _recordingStartedAtMs.value = null
        storage.setRecordingPending(false)
        reconcileForegroundService()
        viewModelScope.launch { storage.stopRecording() }
    }

    suspend fun saveRecent(minutes: Int): SessionRecord =
        saveFrom(System.currentTimeMillis() - minutes.coerceAtLeast(1) * 60_000L)

    /** Saves everything from [startAt] up to now as a `saved` session. */
    suspend fun saveFrom(startAt: Long): SessionRecord {
        val now = System.currentTimeMillis()
        val (backfillSamples, backfillEvents) = history.takeUnpersistedInRange(startAt, now)
        return storage.saveRange(
            startT = startAt,
            nowMs = now,
            backfillSamples = backfillSamples,
            backfillEvents = backfillEvents,
        )
    }

    /**
     * Signal of the shown SIM since [startAt], for the save dialog's preview. With always-record the
     * database is the full copy; the in-memory hour is empty just after a cold start (an assistant
     * call can be the very first thing that wakes the app) and would trim the range to seconds.
     * Without always-record, memory is the only copy.
     */
    suspend fun previewFrom(startAt: Long): RangePreview {
        val now = System.currentTimeMillis()
        val sub = selectedSub.value
        val samples = if (_alwaysRecord.value) {
            storage.loadRangeSamples(startAt, now, sub)
        } else {
            history.samples(sub).filter { it.t >= startAt }
        }
        // Start at the first measurement, not the requested time: "today" on a phone that only began
        // measuring an hour ago would otherwise plot and save 22 empty hours.
        val from = samples.minOfOrNull { it.t }?.coerceAtLeast(startAt) ?: startAt
        return RangePreview.of(from, now, samples)
    }

    fun refreshSessions() = viewModelScope.launch { storage.refreshSessions() }

    fun deleteSessions(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val stoppedActive = storage.deleteSessions(ids)
            if (stoppedActive) {
                _recordingFlow.value = false
                _recordingStartedAtMs.value = null
                reconcileForegroundService()
            }
        }
    }

    suspend fun loadSessionSamples(sessionId: Long): Pair<SessionRecord, List<SampleRecord>> =
        storage.loadSessionSamples(sessionId)

    suspend fun loadTrackRange(fromT: Long, toT: Long, subId: Int?): TrackRangeResult =
        storage.loadTrackRange(fromT, toT, subId)

    suspend fun loadSessionTrack(sessionId: Long): Pair<SessionRecord, TrackRangeResult> =
        storage.loadSessionTrack(sessionId)

    suspend fun importLogStreams(items: List<Pair<String, () -> InputStream?>>): LogImportSummary =
        dependencies.migrator.importStreams(items)

    suspend fun exportBackup(out: OutputStream, mode: MeasurementBackupMode): BackupArchive.Counts =
        withContext(Dispatchers.IO) { dependencies.exportBackup(out, mode) }

    suspend fun importBackup(input: InputStream, restoreSettings: Boolean): BackupArchive.Counts =
        withContext(Dispatchers.IO) { dependencies.importBackup(input, restoreSettings) }

    fun onBackupRestored(counts: BackupArchive.Counts) {
        if (counts.settings) {
            reloadPrefs()
        } else {
            viewModelScope.launch {
                speed.reloadAsync()
                visitedStore.reload()
                storage.refreshSnapshots()
                storage.refreshStorageUsage()
            }
        }
        if (counts.sessions > 0 || counts.samples > 0) {
            onMeasurementsRestored()
        }
    }

    fun onMeasurementsRestored() {
        viewModelScope.launch {
            storage.refreshSessions()
            storage.refreshStorageUsage()
            engine.hydrateHistory()
        }
    }

    suspend fun exportSessions(
        dir: File,
        sessionIds: List<Long>,
        format: ExportFormat,
    ): SessionExportResult = withContext(Dispatchers.IO) {
        val used = HashSet<String>()
        val files = ArrayList<File>(sessionIds.size)
        var gpsPoints = 0
        for (id in sessionIds) {
            val (session, samples) = storage.loadSessionSamples(id)
            if (format == ExportFormat.GPX) {
                gpsPoints += samples.count { it.lat?.isFinite() == true && it.lon?.isFinite() == true }
            }
            files.add(SessionExporter.exportToFile(dir, session, samples, format, used))
        }
        SessionExportResult(files, gpsPoints)
    }

    /** Stop everything that would otherwise keep running after the activity is gone (process-wide VM). */
    fun shutdown() {
        speed.cancel()
        if (_recordingFlow.value) {
            _recordingFlow.value = false
            _recordingStartedAtMs.value = null
        }
        if (_overlayEnabled.value) {
            _overlayEnabled.value = false
            settings.overlayEnabled = false
        }
        engine.shutdown()
        dependencies.device.syncMonitorService(false)
    }

    override fun onCleared() {
        shutdown()
    }
}

enum class HudPage { SERVING, THROUGHPUT;
    fun next() = if (this == SERVING) THROUGHPUT else SERVING
}

sealed class SnapshotState {
    data object Idle : SnapshotState()
    data object Capturing : SnapshotState()
    data class Done(val file: File) : SnapshotState()
    data class Error(val msg: String) : SnapshotState()
}

data class SnapshotRenderRequest(
    val snapshot: Snapshot,
    val map: Bitmap?,
    val takenAt: Long,
    val includeLocation: Boolean = true,
    val saveToGallery: Boolean = true,
    val includeDetails: Boolean = false,
    val includeDevice: Boolean = true,
)

data class SessionExportResult(
    val files: List<File>,
    val gpsPoints: Int = 0,
)
