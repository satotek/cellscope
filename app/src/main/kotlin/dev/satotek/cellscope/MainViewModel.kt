package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.withNrConnection
import kotlinx.coroutines.channels.Channel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.TrafficStats
import android.graphics.Bitmap
import dev.satotek.cellscope.data.HistoryStore
import dev.satotek.cellscope.data.Pinger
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
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.ccSplit
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.data.root.RootProbe
import dev.satotek.cellscope.data.root.RootShell
import dev.satotek.cellscope.data.speed.SpeedTestController
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.telephony.CellMapper
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.overlay.HudSize
import dev.satotek.cellscope.ui.theme.Appearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** The SIM list is event-driven; this is only the fallback re-read interval for a DDS switch. */
private const val SIM_REFRESH_MS = 10_000L

class MainViewModel(private val dependencies: AppDependencies) : ViewModel() {

    // Only the selected SIM requests scans; summary listeners are passive on all active SIMs.
    // subId is transient, so every process starts on the default data SIM.
    private val simsRepo = dependencies.sims
    private val summaryMonitor = dependencies.simSummaries
    private val _selectedSub = MutableStateFlow(dependencies.device.defaultDataSubId())
    val selectedSub: StateFlow<Int> = _selectedSub
    private var repo = dependencies.telephony(_selectedSub.value)
    private val repoJobs = ArrayList<Job>()
    private val storage = dependencies.storage
    val storageLastWriteMs: StateFlow<Long> = storage.lastWriteMs
    val sessions: StateFlow<List<SessionRecord>> = storage.sessions
    val activeSession: StateFlow<SessionRecord?> = storage.activeSession
    val snapshots: StateFlow<List<SnapshotRecord>> = storage.snapshots
    val storageUsage: StateFlow<StorageUsage> = storage.storageUsage
    val migrationState: StateFlow<MigrationState> = dependencies.migrator.state
    val structuredMigrationState: StateFlow<StructuredMigrationState> = dependencies.structuredMigrator.state
    private val locationSource = dependencies.location

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state
    private val visitedStore = dependencies.visits
    val visitedCells = visitedStore.entries
    val visitedSites = visitedStore.sites

    val placeName = dependencies.places.name
    fun resolvePlace(lat: Double, lon: Double) = dependencies.places.update(lat, lon)
    val visitStoreFailed = visitedStore.failed
    private val visitSamples = Channel<Snapshot>(Channel.CONFLATED)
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
            _state.value.root.available != true -> dev.satotek.cellscope.data.update.InstallRoute.PACKAGE_INSTALLER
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

    private var pollJob: Job? = null
    private var rootJob: Job? = null
    private var lastRx = -1L; private var lastTx = -1L; private var lastTrafficT = 0L
    private var lastSimRefresh = 0L

    private val _pingHost = MutableStateFlow(settings.pingHost)
    val pingHost: StateFlow<String> = _pingHost
    private val _pingEnabled = MutableStateFlow(settings.pingEnabled)
    val pingEnabled: StateFlow<Boolean> = _pingEnabled
    @Volatile private var lastRtt: Double? = null
    private var pingJob: Job? = null

    // ---- priv-app self-install ------------------------------------------------------------
    private val _privApp = MutableStateFlow<PrivAppInstaller.State?>(null)
    val privApp: StateFlow<PrivAppInstaller.State?> = _privApp
    private val _privAppError = MutableStateFlow<String?>(null)
    val privAppError: StateFlow<String?> = _privAppError

    fun refreshPrivApp() = viewModelScope.launch {
        if (_state.value.root.available == true) _privApp.value = PrivAppInstaller.state(repo.isPrivileged())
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
        val raw = repo.allowedNetworkTypes()
        _ratLockRaw.value = raw; _ratLock.value = raw?.let { RatLock.Mode.of(it) }
    }
    fun setRatLock(mode: RatLock.Mode) = viewModelScope.launch {
        val err = withContext(Dispatchers.IO) { repo.setRatLock(mode) }
        _ratLockError.value = err
        if (err != null) {
            refreshRatLock()
            return@launch
        }
        // PhoneInterfaceManager applies setAllowedNetworkTypesForReason asynchronously on the
        // telephony thread, so an immediate readback can still return the previous bitmask.
        var raw = withContext(Dispatchers.IO) { repo.allowedNetworkTypes() }
        var tries = 0
        while (raw != null && RatLock.Mode.of(raw) != mode && tries < 6) {
            delay(60L)
            raw = withContext(Dispatchers.IO) { repo.allowedNetworkTypes() }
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
    fun setPingEnabled(on: Boolean) { _pingEnabled.value = on; settings.pingEnabled = on; if (on) startPing() else { pingJob?.cancel(); lastRtt = null } }

    private val _speedServer = MutableStateFlow(settings.speedServer)
    val speedServer: StateFlow<String> = _speedServer
    fun setSpeedServer(s: String) { _speedServer.value = s.trim(); settings.speedServer = s.trim() }

    private val speed = SpeedTestController(
        scope = viewModelScope,
        store = dependencies.speedStore,
        snapshot = { _state.value },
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
        val monitoringActive = (_recordingFlow.value || _backgroundMonitoring.value) && repo.hasPermissions()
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
            val snap = _state.value.let {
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
        _gnbBits.value = b; CellMapper.gnbBits = b; settings.gnbBits = b
        viewModelScope.launch { repo.refresh() }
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
        if (_state.value.root.available == true) applyRootEnabled(settings.rootEnabled != false)
        viewModelScope.launch {
            speed.reloadAsync()
            visitedStore.reload()
            storage.refreshSnapshots()
        }
        reconcileOverlay()   // permission-gated: never start the service blindly
    }

    private fun startPing() {
        pingJob?.cancel()
        pingJob = viewModelScope.launch {
            while (isActive) {
                val t0 = System.currentTimeMillis()
                lastRtt = Pinger.probe(_pingHost.value)
                delay((_pollIntervalMs.value - (System.currentTimeMillis() - t0)).coerceAtLeast(200L))
            }
        }
    }

    init {
        CellMapper.gnbBits = _gnbBits.value
        HistoryStore.attach(storage::enqueue)
        storage.start {
            HistoryStore.hydrate(storage)
            val sub = _selectedSub.value
            _state.update { it.copy(history = HistoryStore.samples(sub), events = HistoryStore.events(sub)) }
            dependencies.migrator.migrate()
            dependencies.structuredMigrator.migrate()
            speed.reloadAsync()
            visitedStore.reload()
            storage.refreshSnapshots()
            storage.refreshStorageUsage()
        }
        bindRepoFlows()
        viewModelScope.launch { simsRepo.sims.collect { onSims(it) } }
        viewModelScope.launch { summaryMonitor.summaries.collect { summaries -> _state.update { it.copy(simSummaries = summaries) } } }
        if (_updateAuto.value && updates.isDue()) checkForUpdates()
        viewModelScope.launch {
            visitedStore.reload()
            for (sample in visitSamples) visitedStore.observe(sample)
        }
    }

    /** Set once the user touches the selector: their pick then outranks a data-SIM change. */
    private var subPickedByUser = false

    /** Not persisted. Ignored when [subId] is not in the active list. */
    fun setSelectedSub(subId: Int) {
        if (subId == _selectedSub.value) return
        if (_state.value.sims.none { it.subId == subId }) return
        subPickedByUser = true
        applySub(subId)
    }

    private fun onSims(list: List<SimInfo>) {
        if (repo.hasPermissions()) summaryMonitor.sync(list)
        // An empty list is also what arrives before permissions; keep history until a real list says otherwise.
        if (list.isNotEmpty()) HistoryStore.retain(list.map { it.subId }.toSet())
        val selected = _selectedSub.value
        // Switching the data SIM in Settings does not restart this process, so an app the user has
        // not steered would otherwise keep watching the SIM that was default when it launched.
        val dds = list.firstOrNull { it.isDds }
        if (!subPickedByUser && dds != null && dds.subId != selected) {
            _state.update { it.copy(sims = list) }
            applySub(dds.subId)
            return
        }
        val current = list.firstOrNull { it.subId == selected }
        if (current != null) {
            _state.update { it.copy(sims = list, sim = current) }
            return
        }
        val fallback = list.firstOrNull { it.isDds }?.subId
            ?: list.firstOrNull()?.subId
            ?: dependencies.device.defaultDataSubId()
        _state.update { it.copy(sims = list) }
        if (fallback != repo.subId) applySub(fallback)
        else _state.update { it.copy(sim = list.firstOrNull { s -> s.subId == fallback }) }
    }

    private fun applySub(subId: Int) {
        val changed = repo.subId != subId
        _selectedSub.value = subId
        if (changed) rebindRepo(subId)
        val sim = _state.value.sims.firstOrNull { it.subId == subId }
        if (!changed) {
            _state.update { it.copy(sim = sim) }
            return
        }
        // Each SIM keeps its own history, so the chart never stitches two SIMs into a fake handover.
        _state.update {
            it.copy(
                cells = emptyList(),
                network = NetworkState(),
                history = HistoryStore.samples(subId),
                events = HistoryStore.events(subId),
                sim = sim,
                root = it.root.copy(physicalChannels = emptyList(), physicalChannelsRaw = "", physicalChannelsSource = "", physicalChannelsReadAt = 0L, dataCalls = emptyList()),
            )
        }
        if (repo.hasPermissions()) repo.start()
        refreshRatLock()
    }

    private fun rebindRepo(subId: Int) {
        repo.stop()
        repoJobs.forEach { it.cancel() }
        repoJobs.clear()
        repo = dependencies.telephony(subId)
        bindRepoFlows()
    }

    private fun bindRepoFlows() {
        val r = repo
        repoJobs += viewModelScope.launch { r.cells.collect { cells -> _state.update { it.copy(cells = cells).withNrConnection() } } }
        repoJobs += viewModelScope.launch {
            r.network.collect { n ->
                _state.update {
                    val previous = it.network
                    val sameRadio = previous.dataNetworkType == n.dataNetworkType &&
                        previous.overrideNetworkType == n.overrideNetworkType
                    // Public callbacks do not carry the fields supplied by the root probe.
                    it.copy(network = n.copy(
                        imsRegistered = n.imsRegistered ?: previous.imsRegistered,
                        imsTransport = n.imsTransport ?: previous.imsTransport,
                        nrAnchorPci = if (sameRadio) previous.nrAnchorPci else n.nrAnchorPci,
                    )).withNrConnection()
                }
            }
        }
        repoJobs += viewModelScope.launch {
            r.physicalChannels.collect { pcc ->
                if (r.physicalChannelCallbackActive) _state.update {
                    it.copy(root = it.root.copy(physicalChannels = pcc, physicalChannelsSource = "callback", physicalChannelsReadAt = android.os.SystemClock.elapsedRealtime()), privilege = PrivilegeLevel.PRIV_APP).withNrConnection()
                }
            }
        }
    }

    /**
     * Phone 0 is the wrong guess on a device whose only active SIM sits in slot 1 (an eSIM keeps
     * its own phone), so fall back to the data SIM's slot rather than to zero.
     */
    private fun phoneId(): Int = _state.value.sim?.slotIndex
        ?: dependencies.device.defaultDataSlot()
        ?: 0

    fun onPermissionsResult() {
        val ok = repo.hasPermissions()
        _state.update { it.copy(permissionsGranted = ok, privilege = if (repo.isPrivileged()) PrivilegeLevel.PRIV_APP else it.privilege) }
        if (ok) {
            simsRepo.start(); summaryMonitor.sync(simsRepo.sims.value); repo.start(); startPolling()
            if (_gpsEnabled.value) startLocation() else locationSource.stop()
            if (_pingEnabled.value && pingJob == null) startPing()
        }
        refreshRatLock(); refreshConnectivity()
    }

    /** The HUD can start from a Quick Settings tile with no activity, which is what normally starts sampling. */
    fun ensureSampling() { if (pollJob == null) onPermissionsResult() }

    fun setPollInterval(ms: Long) { _pollIntervalMs.value = ms.coerceIn(500L, 10_000L); settings.pollIntervalMs = _pollIntervalMs.value; startPolling() }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            // Sample on a fixed clock, not on change events – StateFlow dedups identical cell lists.
            while (isActive) {
                // OnSubscriptionsChangedListener covers add/remove; this slow re-read only catches a
                // default-data-SIM switch, which the listener does not always report.
                val now = System.currentTimeMillis()
                if (now - lastSimRefresh >= SIM_REFRESH_MS) { lastSimRefresh = now; simsRepo.refresh() }
                repo.refresh(); delay(_pollIntervalMs.value); onTick()
            }
        }
    }

    private fun onTick() {
        val s = _state.value
        val c = s.serving
        val now = System.currentTimeMillis()
        // NR SCC in NSA: the strongest NR cell that isn't the serving one.
        val nr = if (c?.rat == dev.satotek.cellscope.data.model.Rat.NR) null
            else (s.secondaries + s.neighbours).filter { it.rat == dev.satotek.cellscope.data.model.Rat.NR }
                .let { l -> l.firstOrNull { it in s.secondaries } ?: l.firstOrNull() }
        // Mobile throughput from TrafficStats deltas.
        var rx = TrafficStats.getMobileRxBytes(); var tx = TrafficStats.getMobileTxBytes()
        if (rx <= 0L) { val (r, t) = sysfsMobileBytes(); rx = r; tx = t }
        var rxBps: Long? = null; var txBps: Long? = null
        if (lastRx >= 0 && now > lastTrafficT) {
            val dt = (now - lastTrafficT) / 1000.0
            rxBps = ((rx - lastRx) * 8 / dt).toLong().coerceAtLeast(0); txBps = ((tx - lastTx) * 8 / dt).toLong().coerceAtLeast(0)
        }
        lastRx = rx; lastTx = tx; lastTrafficT = now
        val (ccLte, ccNr) = if (s.root.physicalChannels.isNotEmpty()) ccSplit(s.root.physicalChannels) else {
            val all = listOfNotNull(c) + s.secondaries
            all.count { it.rat != dev.satotek.cellscope.data.model.Rat.NR } to all.count { it.rat == dev.satotek.cellscope.data.model.Rat.NR }
        }
        val cc = (ccLte + ccNr).coerceAtLeast(1)
        val sample = SignalSample(
            t = now, rat = c?.rat ?: dev.satotek.cellscope.data.model.Rat.UNKNOWN, band = c?.bandLabel ?: "—", pci = c?.pci,
            rsrp = c?.rsrp, rsrq = c?.rsrq, sinr = c?.sinr,
            nrRsrp = nr?.rsrp, nrRsrq = nr?.rsrq, nrSinr = nr?.sinr, nrPci = nr?.pci,
            rxBps = rxBps, txBps = txBps, ccCount = cc, ccLte = ccLte, ccNr = ccNr,
            neighbours = (s.secondaries + s.neighbours).map { NbSample(it.rat, it.bandLabel, it.pci, it.arfcn, it.rsrp, it.rsrq, it.sinr) },
            rttMs = if (_pingEnabled.value) lastRtt else null,
            lat = s.location?.first, lon = s.location?.second,
        )
        val sub = repo.subId
        val record = SampleRecord.fromSnapshot(s, sample, subId = sub, slot = s.sim?.slotIndex, simLabel = s.sim?.label)
        HistoryStore.addRecord(sub, record, sample)
        // Standby SIMs get a signal-only sample so switching to one shows its recent past.
        // Throughput and ping are device-wide, so they are copied rather than left as gaps.
        s.sims.filter { it.subId != sub }.forEach { sim ->
            val sum = s.simSummaries[sim.subId] ?: return@forEach
            val passiveSample = SignalSample(
                t = now, rat = dev.satotek.cellscope.data.model.Rat.entries.firstOrNull { it.name == sum.rat } ?: dev.satotek.cellscope.data.model.Rat.UNKNOWN,
                band = "—", pci = null, rsrp = sum.rsrp, rsrq = sum.rsrq, sinr = sum.sinr,
                nrRsrp = sum.nrRsrp, nrRsrq = sum.nrRsrq, nrSinr = sum.nrSinr,
                rxBps = rxBps, txBps = txBps, rttMs = sample.rttMs, passive = true, lat = sample.lat, lon = sample.lon,
            )
            val passiveRecord = SampleRecord.fromPassive(
                sample = passiveSample,
                subId = sim.subId,
                slot = sim.slotIndex,
                simLabel = sim.label,
                accM = s.locationAccuracyM,
            )
            HistoryStore.addRecord(sim.subId, passiveRecord, passiveSample)
        }
        _state.update { it.copy(history = HistoryStore.samples(sub), events = HistoryStore.events(sub), lastUpdate = now, updateCount = it.updateCount + 1).withNrConnection() }
        visitSamples.trySend(_state.value)
    }

    /** Fallback when TrafficStats reports nothing for mobile: sum the modem netdevs (Tensor = wwanN, others = rmnetN/ccmniN). */
    private fun sysfsMobileBytes(): Pair<Long, Long> {
        var rx = 0L; var tx = 0L
        java.io.File("/sys/class/net").listFiles()?.filter { it.name.startsWith("wwan") || it.name.startsWith("rmnet") || it.name.startsWith("ccmni") }?.forEach { d ->
            rx += runCatching { java.io.File(d, "statistics/rx_bytes").readText().trim().toLong() }.getOrDefault(0L)
            tx += runCatching { java.io.File(d, "statistics/tx_bytes").readText().trim().toLong() }.getOrDefault(0L)
        }
        return rx to tx
    }

    fun flushStorage() = storage.flush()

    fun clearHistory() {
        HistoryStore.clear()
        _state.update { it.copy(history = emptyList(), events = emptyList()) }
        viewModelScope.launch { storage.clearUnprotectedHistory() }
    }

    // ---- root -------------------------------------------------------------------------------

    fun probeRoot() = viewModelScope.launch {
        val ok = RootShell.available()
        _state.update { it.copy(root = it.root.copy(available = ok)) }
        if (ok) {
            applyRootEnabled(settings.rootEnabled != false)
            refreshPrivApp()
        } else {
            applyRootEnabled(false)
        }
    }

    fun setRootEnabled(on: Boolean) {
        settings.rootEnabled = on
        applyRootEnabled(on)
    }

    private fun applyRootEnabled(on: Boolean) {
        _state.update { it.copy(root = it.root.copy(enabled = on)) }
        rootJob?.cancel()
        if (!on) {
            _state.update {
                it.copy(privilege = if (it.privilege == PrivilegeLevel.ROOT) PrivilegeLevel.NORMAL else it.privilege,
                    root = if (repo.physicalChannelCallbackActive) it.root else it.root.copy(
                        physicalChannels = emptyList(), physicalChannelsSource = "", physicalChannelsReadAt = 0L),
                ).withNrConnection()
            }
            return
        }
        rootJob = viewModelScope.launch {
            val props = RootProbe.modemProps()
            _state.update { it.copy(root = it.root.copy(modemProps = props)) }
            var n = 0
            while (isActive) {
                runCatching {
                    val phoneId = phoneId()
                    val reg = RootProbe.telephonyRegistry(phoneId)
                    val log = if (n % 2 == 0) RootProbe.radioLog(phoneId = phoneId) else null
                    // The shell call outlived a SIM switch. Drop it instead of painting the other phone.
                    if (phoneId() != phoneId) return@runCatching
                    val hasChannelField = RootProbe.fieldForPhone(reg.raw, "mPhysicalChannelConfigs", phoneId) != null
                    val updateChannels = !repo.physicalChannelCallbackActive && hasChannelField
                    _state.update {
                        it.copy(
                            root = it.root.copy(
                                physicalChannels = if (updateChannels) reg.components else it.root.physicalChannels,
                                physicalChannelsSource = if (updateChannels) "root" else it.root.physicalChannelsSource,
                                physicalChannelsReadAt = if (updateChannels) android.os.SystemClock.elapsedRealtime() else it.root.physicalChannelsReadAt,
                                dataCalls = reg.dataCalls,
                                physicalChannelsRaw = RootProbe.fieldForPhone(reg.raw, "mPhysicalChannelConfigs", phoneId) ?: "",
                                radioLog = log?.lines ?: it.root.radioLog, lastError = null,
                            ),
                            network = it.network.copy(
                                imsRegistered = log?.imsTech?.let { t -> t >= 0 } ?: it.network.imsRegistered,
                                imsTransport = RootProbe.imsTechName(log?.imsTech) ?: it.network.imsTransport,
                                nrAnchorPci = log?.anchorNrPci ?: it.network.nrAnchorPci,
                            ),
                            privilege = if (it.privilege == PrivilegeLevel.PRIV_APP) it.privilege else PrivilegeLevel.ROOT,
                        ).withNrConnection()
                    }
                }.onFailure { e -> _state.update { it.copy(root = it.root.copy(lastError = e.message)) } }
                n++
                delay((_pollIntervalMs.value * 2).coerceAtLeast(2000L))
            }
        }
    }

    // ---- recording / location ----------------------------------------------------------------

    private val _gpsEnabled = MutableStateFlow(settings.gpsEnabled)
    val gpsEnabled: StateFlow<Boolean> = _gpsEnabled
    fun setGpsEnabled(on: Boolean) {
        _gpsEnabled.value = on
        settings.gpsEnabled = on
        if (on) {
            if (repo.hasPermissions()) startLocation()
        } else {
            locationSource.stop()
            _state.update {
                it.copy(
                    location = null,
                    locationAccuracyM = null,
                    locationAltitudeM = null,
                    locationSpeedMps = null,
                    locationBearing = null,
                    locationHasBearing = false,
                )
            }
        }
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
            HistoryStore.takeUnpersistedInRange(startAt, now)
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
        val (backfillSamples, backfillEvents) = HistoryStore.takeUnpersistedInRange(startAt, now)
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
        val sub = _selectedSub.value
        val samples = if (_alwaysRecord.value) {
            storage.loadRangeSamples(startAt, now, sub)
        } else {
            HistoryStore.samples(sub).filter { it.t >= startAt }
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
            HistoryStore.hydrate(storage)
            val sub = _selectedSub.value
            _state.update { it.copy(history = HistoryStore.samples(sub), events = HistoryStore.events(sub)) }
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
        pollJob?.cancel(); rootJob?.cancel(); pingJob?.cancel(); speed.cancel()
        pollJob = null; rootJob = null; pingJob = null
        if (_recordingFlow.value) {
            _recordingFlow.value = false
            _recordingStartedAtMs.value = null
        }
        locationSource.stop()
        simsRepo.stop()
        summaryMonitor.stop()
        repo.stop()
        if (_overlayEnabled.value) {
            _overlayEnabled.value = false
            settings.overlayEnabled = false
        }
        storage.shutdownAsync()
        dependencies.device.syncMonitorService(false)
    }

    private fun startLocation() {
        locationSource.start { location ->
            _state.update {
                it.copy(
                    location = location.coordinates,
                    locationAccuracyM = location.accuracyM,
                    locationAltitudeM = location.altitudeM,
                    locationSpeedMps = location.speedMps,
                    locationBearing = location.bearing,
                    locationHasBearing = location.hasBearing,
                )
            }
        }
    }

    override fun onCleared() {
        shutdown()
        repoJobs.forEach { it.cancel() }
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
