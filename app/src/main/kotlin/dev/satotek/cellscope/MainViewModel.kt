package dev.satotek.cellscope

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.satotek.cellscope.data.backup.AutoBackup
import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.replay.LogReader
import dev.satotek.cellscope.data.replay.ReplayData
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.data.root.RootShell
import dev.satotek.cellscope.data.speed.SpeedKind
import dev.satotek.cellscope.data.speed.SpeedPlan
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.speed.SpeedTestController
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.data.storage.LastFix
import dev.satotek.cellscope.data.storage.RangePreview
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StorageUsage
import dev.satotek.cellscope.data.storage.TrackRangeResult
import dev.satotek.cellscope.data.storage.migration.LogImportSummary
import dev.satotek.cellscope.data.storage.migration.MigrationState
import dev.satotek.cellscope.data.storage.migration.StructuredMigrationState
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteEstimates
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.monitor.NotificationFields
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.overlay.HudSize
import dev.satotek.cellscope.ui.theme.Appearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class MainViewModel(private val dependencies: AppDependencies) : ViewModel() {

    private val engine = dependencies.engine
    val selectedSub: StateFlow<Int> = engine.selectedSub
    private val storage = dependencies.storage
    private val historyStore = dependencies.history
    val storageLastWriteMs: StateFlow<Long> = storage.lastWriteMs
    val sessions: StateFlow<List<SessionRecord>> = storage.sessions
    val activeSession: StateFlow<SessionRecord?> = storage.activeSession
    val snapshots: StateFlow<List<SnapshotRecord>> = storage.snapshots
    val storageUsage: StateFlow<StorageUsage> = storage.storageUsage
    val migrationState: StateFlow<MigrationState> = dependencies.migrator.state
    val structuredMigrationState: StateFlow<StructuredMigrationState> = dependencies.structuredMigrator.state

    val state: StateFlow<Snapshot> = engine.state
    val history: StateFlow<HistoryWindow> = engine.history
    private val visitedStore = dependencies.visits
    val visitedCells = visitedStore.entries
    val visitedSites = visitedStore.sites

    private val siteEstimates = SiteEstimates()

    /**
     * Every known site with its cells, estimate and name. Shared by the screens that need it, and
     * worked out off the main thread: the ledger changes with every sample.
     */
    val siteSummaries: StateFlow<List<SiteSummary>> =
        combine(visitedStore.entries, visitedStore.sites, visitedStore.labels, dependencies.settings.gnbBits.flow) { cells, sites, labels, bits ->
            { SiteSummaries.build(cells, sites, bits, labels, siteEstimates::of) }
        }.conflate().map { it() }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val placeName = dependencies.places.name
    fun resolvePlace(lat: Double, lon: Double) = dependencies.places.update(lat, lon)
    val visitStoreFailed = visitedStore.failed
    fun reloadVisitedCells() = viewModelScope.launch { visitedStore.reload() }
    fun setVisitNote(key: String, note: String) = viewModelScope.launch { visitedStore.setNote(key, note) }
    fun setSiteLabel(siteKey: String, name: String, note: String) = viewModelScope.launch { visitedStore.setSiteLabel(siteKey, name, note) }
    fun deleteVisited(cellKeys: Set<String>, siteKey: String? = null) = viewModelScope.launch { visitedStore.delete(cellKeys, siteKey) }
    fun resetSiteEstimate(siteKey: String) = viewModelScope.launch { visitedStore.resetEstimate(siteKey) }
    suspend fun cellDays(cellKeys: Collection<String>): List<CellDay> = visitedStore.days(cellKeys)

    private val settings = dependencies.settings

    // ---- update check --------------------------------------------------------------------------
    private val updates = dependencies.updates
    val update: StateFlow<dev.satotek.cellscope.data.update.UpdateState> = updates.state
    val updateAuto: StateFlow<Boolean> = settings.updateAuto.flow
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
        settings.updateAuto.value = on
    }

    val pollIntervalMs: StateFlow<Long> = settings.pollIntervalMs.flow
    val recording get() = _recordingFlow.value

    val pingHost: StateFlow<String> = settings.pingHost.flow
    val pingEnabled: StateFlow<Boolean> = settings.pingEnabled.flow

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
    fun uninstallPrivApp() = viewModelScope.launch {
        _privAppError.value = PrivAppInstaller.uninstall()
        refreshPrivApp()
    }
    fun rebootDevice() = viewModelScope.launch { PrivAppInstaller.reboot() }

    // ---- RAT lock (priv-app) & connectivity toggles (root) -------------------------------------
    private val _ratLock = MutableStateFlow<RatLock.Mode?>(null)
    val ratLock: StateFlow<RatLock.Mode?> = _ratLock
    private val _ratLockRaw = MutableStateFlow<Long?>(null)
    val ratLockRaw: StateFlow<Long?> = _ratLockRaw
    private val _ratLockError = MutableStateFlow<String?>(null)
    val ratLockError: StateFlow<String?> = _ratLockError
    val ratTileCycle: StateFlow<List<RatLock.Mode>> = settings.ratTileCycle.flow

    fun setRatTileCycle(modes: List<RatLock.Mode>) {
        settings.ratTileCycle.value = RatLock.normalizeCycle(modes)
    }

    fun toggleRatTileMode(mode: RatLock.Mode) {
        val cur = settings.ratTileCycle.value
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
        _ratLockRaw.value = raw
        _ratLock.value = raw?.let { RatLock.Mode.of(it) }
    }
    fun setRatLock(mode: RatLock.Mode) = viewModelScope.launch {
        val err = withContext(dependencies.ioDispatcher) { engine.setRatLock(mode) }
        _ratLockError.value = err
        if (err != null) {
            refreshRatLock()
            return@launch
        }
        // PhoneInterfaceManager applies setAllowedNetworkTypesForReason asynchronously on the
        // telephony thread, so an immediate readback can still return the previous bitmask.
        var raw = withContext(dependencies.ioDispatcher) { engine.allowedNetworkTypes() }
        var tries = 0
        while (raw != null && RatLock.Mode.of(raw) != mode && tries < 6) {
            delay(60L)
            raw = withContext(dependencies.ioDispatcher) { engine.allowedNetworkTypes() }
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
        RootShell.run("svc wifi ${if (on) "enable" else "disable"}", 5)
        delay(500)
        refreshConnectivity()
    }
    fun setAirplane(on: Boolean) = viewModelScope.launch {
        RootShell.run("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}", 5)
        delay(500)
        refreshConnectivity()
    }

    /** Airplane on → off: forces a fresh registration so cell reselection / RAT lock effects can be observed. */
    fun reconnect() = viewModelScope.launch {
        _reconnecting.value = true
        RootShell.run("cmd connectivity airplane-mode enable", 5)
        delay(3000)
        RootShell.run("cmd connectivity airplane-mode disable", 5)
        delay(500)
        refreshConnectivity()
        _reconnecting.value = false
    }

    fun setPingHost(h: String) {
        settings.pingHost.value = h.trim()
    }
    fun setPingEnabled(on: Boolean) {
        settings.pingEnabled.value = on
    }

    val speedServer: StateFlow<String> = settings.speedServer.flow
    fun setSpeedServer(s: String) {
        settings.speedServer.value = s.trim()
    }

    val speedPlan: StateFlow<SpeedPlan> = combine(settings.speedKind.flow, settings.speedSeconds.flow, settings.speedCapMb.flow) { k, sec, cap ->
        planOf(k, sec, cap)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, currentSpeedPlan())
    fun setSpeedKind(kind: SpeedKind) {
        settings.speedKind.value = kind.key
    }
    fun setSpeedSeconds(seconds: Int) {
        settings.speedSeconds.value = seconds
    }
    fun setSpeedCapMb(mb: Int) {
        settings.speedCapMb.value = mb
    }
    private fun currentSpeedPlan() = planOf(settings.speedKind.value, settings.speedSeconds.value, settings.speedCapMb.value)
    private fun planOf(kind: String, seconds: Int, capMb: Int) =
        SpeedPlan(SpeedKind.of(kind), seconds * 1_000L, capMb.takeIf { it > 0 }?.let { it * 1_000_000L })

    private val speed = SpeedTestController(
        scope = viewModelScope,
        store = dependencies.speedStore,
        snapshot = { state.value },
        server = { settings.speedServer.value },
        elapsedRealtimeNanos = android.os.SystemClock::elapsedRealtimeNanos,
        ioDispatcher = dependencies.ioDispatcher,
        onStoreChanged = { refreshStorageUsage() },
        plan = ::currentSpeedPlan,
        measure = dependencies.device::measureSpeed,
    )
    val speedState = speed.speedState
    val speedResults = speed.speedResults
    fun startSpeedTest(override: SpeedPlan? = null) = speed.start(override)
    fun cancelSpeedTest() = speed.cancel()
    fun deleteSpeedResult(result: SpeedResult) = speed.delete(result)
    suspend fun writeSpeedCsv(dir: File): File = withContext(dependencies.ioDispatcher) { speed.writeSpeedCsv(dir) }

    /** Read by every CellScopeTheme host (activity, overlay). */
    val appearance: StateFlow<Appearance> = combine(
        settings.themeMode.flow,
        settings.pureBlack.flow,
        settings.accentSeed.flow,
        settings.signalThresholds.flow,
    ) { mode, pureBlack, seed, thresholds -> Appearance(mode, pureBlack, seed, thresholds) }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            Appearance(settings.themeMode.value, settings.pureBlack.value, settings.accentSeed.value, settings.signalThresholds.value),
        )

    fun setThemeMode(mode: String) {
        settings.themeMode.value = mode
    }
    fun setPureBlack(on: Boolean) {
        settings.pureBlack.value = on
    }
    fun setAccentSeed(argb: Int) {
        settings.accentSeed.value = argb
    }
    fun setSignalThresholds(thresholds: SignalThresholds) {
        settings.signalThresholds.value = thresholds
    }

    /** Switches to custom bounds, starting from the last custom set or else from the current preset. */
    fun useCustomThresholds() {
        val current = settings.signalThresholds.value
        if (current.key == SignalThresholds.CUSTOM_KEY) return
        settings.signalThresholds.value = settings.savedCustomThresholds() ?: current.copy(key = SignalThresholds.CUSTOM_KEY)
    }

    /** Home gesture enters PiP. Default on; the header icon still works when this is off. */
    val pipAuto: StateFlow<Boolean> = settings.pipAuto.flow
    fun setPipAuto(on: Boolean) {
        settings.pipAuto.value = on
    }

    val keepScreenOn: StateFlow<Boolean> = settings.keepScreenOn.flow
    fun setKeepScreenOn(on: Boolean) {
        settings.keepScreenOn.value = on
    }

    val homePattern: StateFlow<Boolean> = settings.homePattern.flow
    fun setHomePattern(on: Boolean) {
        settings.homePattern.value = on
    }

    val navStyle: StateFlow<String> = settings.navStyle.flow
    fun setNavStyle(style: String) {
        settings.navStyle.value = style
    }

    val idleMode: StateFlow<String> = settings.idleMode.flow
    fun setIdleMode(mode: String) {
        settings.idleMode.value = mode
    }

    /** Asks the modem for fresh cell info; the sparse idle mode calls it when its alarm wakes the CPU. */
    fun refreshTelephony() = engine.refreshTelephony()

    val navBallSide: StateFlow<String> = settings.navBallSide.flow
    fun setNavBallSide(side: String) {
        settings.navBallSide.value = side
    }

    val homeCards: StateFlow<String> = settings.homeCards.flow
    fun setHomeCards(stored: String) {
        settings.homeCards.value = stored
    }

    /** What the ongoing notification shows under its title; the service and the settings preview both read it. */
    val notificationFields: StateFlow<NotificationFields> = settings.notificationFields.flow
        .map { NotificationFields.parse(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, NotificationFields.parse(settings.notificationFields.value))
    fun setNotificationFields(fields: NotificationFields) {
        settings.notificationFields.value = fields.format()
    }

    val homeCardOptions: StateFlow<String> = settings.homeCardOptions.flow
    fun setHomeCardOptions(stored: String) {
        settings.homeCardOptions.value = stored
    }

    // Held here rather than on Home so settings can open the editor: Root follows it to the Home tab.
    private val _homeEditing = MutableStateFlow(false)
    val homeEditing: StateFlow<Boolean> = _homeEditing
    fun setHomeEditing(on: Boolean) {
        _homeEditing.value = on
    }

    val overlayEnabled: StateFlow<Boolean> = settings.overlayEnabled.flow
    fun setOverlayEnabled(on: Boolean) {
        settings.overlayEnabled.value = on
    }

    /** After returning from permission settings or opening the app: sync the overlay pref and FGS. */
    fun reconcileOverlay() {
        val want = settings.overlayEnabled.value
        val can = dependencies.device.canDrawOverlays()
        if (want && !can) settings.overlayEnabled.value = false
        reconcileForegroundService()
    }

    val backgroundMonitoring: StateFlow<Boolean> = settings.backgroundMonitoring.flow
    fun setBackgroundMonitoring(on: Boolean) {
        settings.backgroundMonitoring.value = on
    }

    val statusBarMetric: StateFlow<StatusBarMetric> = settings.statusBarMetric.flow
    fun setStatusBarMetric(metric: StatusBarMetric) {
        settings.statusBarMetric.value = metric
    }

    val statusBarStyle: StateFlow<StatusBarStyle> = settings.statusBarStyle.flow
    fun setStatusBarStyle(style: StatusBarStyle) {
        settings.statusBarStyle.value = style
    }

    val mapTrackMetric: StateFlow<TrackMetric> = settings.mapTrackMetric.flow
    fun setMapTrackMetric(metric: TrackMetric) {
        settings.mapTrackMetric.value = metric
    }

    val mapShowSites: StateFlow<Boolean> = settings.mapShowSites.flow
    fun setMapShowSites(on: Boolean) {
        settings.mapShowSites.value = on
    }

    val mapHiddenCarriers: StateFlow<Set<String>> = settings.mapHiddenCarriers.flow
    fun setMapHiddenCarriers(keys: Set<String>) {
        settings.mapHiddenCarriers.value = keys
    }

    val mapHiddenSiteRats: StateFlow<Set<String>> = settings.mapHiddenSiteRats.flow
    fun setMapHiddenSiteRats(rats: Set<String>) {
        settings.mapHiddenSiteRats.value = rats
    }

    val mapPeriod: StateFlow<String> = settings.mapPeriod.flow
    fun setMapPeriod(encoded: String) {
        settings.mapPeriod.value = encoded
    }

    private val _mapSite = MutableStateFlow<String?>(null)

    /** A site another screen asked the map to point out; the map takes it with [mapSiteTaken]. */
    val mapSite: StateFlow<String?> = _mapSite

    /** Where the map's time cursor should stand for [mapSite], or null to leave it out. */
    var mapSiteTime: Long? = null
        private set
    fun showOnMap(encodedPeriod: String, siteKey: String?, at: Long? = null) {
        setMapPeriod(encodedPeriod)
        mapSiteTime = at
        _mapSite.value = siteKey
    }

    fun mapSiteTaken() {
        _mapSite.value = null
    }

    suspend fun loadSamplesAround(t: Long, marginMs: Long, subId: Int?): List<SignalSample> =
        storage.loadSamplesAround(t, marginMs, subId)

    suspend fun recordedDays(): Set<Long> = storage.recordedDays()

    val ledgerFindsOpen: StateFlow<Boolean> = settings.ledgerFindsOpen.flow
    fun setLedgerFindsOpen(on: Boolean) {
        settings.ledgerFindsOpen.value = on
    }

    val mapHexes: StateFlow<Boolean> = settings.mapHexes.flow
    fun setMapHexes(on: Boolean) {
        settings.mapHexes.value = on
    }

    val mapShowEvents: StateFlow<Boolean> = settings.mapShowEvents.flow
    fun setMapShowEvents(on: Boolean) {
        settings.mapShowEvents.value = on
    }

    val retentionDays: StateFlow<Int> = settings.retentionDays.flow
    fun setRetentionDays(days: Int) {
        settings.retentionDays.value = days
    }

    val sizeCapMb: StateFlow<Int> = settings.sizeCapMb.flow
    fun setSizeCapMb(mb: Int) {
        settings.sizeCapMb.value = mb
    }

    val alwaysRecord: StateFlow<Boolean> = settings.alwaysRecord.flow
    fun setAlwaysRecord(on: Boolean) {
        settings.alwaysRecord.value = on
    }

    val recordingFrame: StateFlow<Boolean> = settings.recordingFrame.flow
    fun setRecordingFrame(on: Boolean) {
        settings.recordingFrame.value = on
    }

    /** Chart metrics of the full-screen signal stack, in display order. */
    val stackedPanels: StateFlow<List<String>> = settings.stackedPanels.flow
    fun setStackedPanels(panels: List<String>) {
        settings.stackedPanels.value = panels
    }

    fun setMapVisible(visible: Boolean) = engine.setMapVisible(visible)

    /** Screen state from the monitoring service; GPS fixes are batched while it is off. */
    fun setScreenOn(on: Boolean) = engine.setScreenOn(on)

    suspend fun latestFix(): LastFix? = dependencies.storage.latestFix()

    val signalHintSeen: StateFlow<Boolean> = settings.signalHintSeen.flow
    fun markSignalHintSeen() {
        settings.signalHintSeen.value = true
    }

    private fun applyRetentionPolicy() {
        val retentionMs = RetentionPolicy.retentionMsForDays(settings.retentionDays.value)
        val capBytes = RetentionPolicy.sizeCapBytesForMb(settings.sizeCapMb.value)
        viewModelScope.launch { storage.updateRetentionPolicy(retentionMs, capBytes) }
    }

    fun refreshStorageUsage() = viewModelScope.launch { storage.refreshStorageUsage() }

    /**
     * Keeps the single foreground service running whenever CSV recording, background monitoring,
     * or the HUD overlay is active. Callers invoke this from foreground user actions or
     * Activity.onResume() so Android 14+ while-in-use restrictions for location FGS are met.
     */
    fun reconcileForegroundService() {
        val overlayActive = settings.overlayEnabled.value && dependencies.device.canDrawOverlays()
        val monitoringActive = (_recordingFlow.value || settings.backgroundMonitoring.value) && engine.hasPermissions()
        dependencies.device.syncMonitorService(overlayActive || monitoringActive)
    }

    fun onNotificationPermissionChanged() {
        dependencies.device.refreshMonitorNotification()
    }

    private val _hudPage = MutableStateFlow(HudPage.SERVING)
    val hudPage: StateFlow<HudPage> = _hudPage
    fun cycleHud() {
        _hudPage.value = _hudPage.value.next()
    }

    val hudSize: StateFlow<HudSize> = settings.hudSize.flow
    fun setHudSize(size: HudSize) {
        settings.hudSize.value = size
    }

    val hudOpacity: StateFlow<Int> = settings.hudOpacity.flow
    fun setHudOpacity(percent: Int) {
        settings.hudOpacity.value = percent
    }

    val hudPosDp: StateFlow<Pair<Int, Int>?> = settings.hudPosDp.flow
    fun setHudPosDp(pos: Pair<Int, Int>?) {
        settings.hudPosDp.value = pos
    }

    // ---- snapshot card ----------------------------------------------------------------------
    val snapshotIncludeLocation: StateFlow<Boolean> = settings.snapshotIncludeLocation.flow
    fun setSnapshotIncludeLocation(on: Boolean) {
        settings.snapshotIncludeLocation.value = on
    }

    val snapshotSaveGallery: StateFlow<Boolean> = settings.snapshotSaveGallery.flow
    fun setSnapshotSaveGallery(on: Boolean) {
        settings.snapshotSaveGallery.value = on
    }

    val snapshotIncludeDetails: StateFlow<Boolean> = settings.snapshotIncludeDetails.flow
    fun setSnapshotIncludeDetails(on: Boolean) {
        settings.snapshotIncludeDetails.value = on
    }

    val snapshotIncludeDevice: StateFlow<Boolean> = settings.snapshotIncludeDevice.flow
    fun setSnapshotIncludeDevice(on: Boolean) {
        settings.snapshotIncludeDevice.value = on
    }

    private val _snapshotState = MutableStateFlow<SnapshotState>(SnapshotState.Idle)
    val snapshotState: StateFlow<SnapshotState> = _snapshotState
    private val _snapshotRender = MutableStateFlow<SnapshotRenderRequest?>(null)
    val snapshotRender: StateFlow<SnapshotRenderRequest?> = _snapshotRender

    fun takeSnapshot() {
        if (_snapshotState.value is SnapshotState.Capturing) return
        viewModelScope.launch {
            _snapshotState.value = SnapshotState.Capturing
            val includeLocation = settings.snapshotIncludeLocation.value
            val saveToGallery = settings.snapshotSaveGallery.value
            val snap = state.value.let {
                if (includeLocation) {
                    it
                } else {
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
            val lastSample = history.value.lastSample
            val takenAt = dependencies.clock()
            val map = if (includeLocation) {
                withTimeoutOrNull(5_000) {
                    val loc = snap.location ?: return@withTimeoutOrNull null
                    dependencies.device.fetchMap(loc.first, loc.second)
                }
            } else {
                null
            }
            _snapshotRender.value = SnapshotRenderRequest(
                snap,
                map,
                takenAt,
                includeLocation,
                saveToGallery,
                includeDetails = settings.snapshotIncludeDetails.value,
                includeDevice = settings.snapshotIncludeDevice.value,
                lastSample = lastSample,
            )
        }
    }

    fun onSnapshotCaptured(bitmap: Bitmap) {
        val req = _snapshotRender.value ?: return
        viewModelScope.launch {
            val result = runCatching {
                val (png, record) = withContext(dependencies.ioDispatcher) {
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
            withContext(dependencies.ioDispatcher) { dependencies.device.deleteSnapshotFiles(filePaths) }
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
    val gnbBits: StateFlow<Int> = settings.gnbBits.flow
    fun setGnbBits(bits: Int) {
        settings.gnbBits.value = bits
    }

    /** A restore rewrites the prefs file; SettingsStore's listener refreshes its flows, so only non-settings state is reloaded here. */
    fun reloadPrefs() {
        settings.refresh()
        viewModelScope.launch {
            speed.reloadAsync()
            visitedStore.reload()
            storage.refreshSnapshots()
        }
        reconcileOverlay() // permission-gated: never start the service blindly
    }

    init {
        engine.startStorage {
            dependencies.migrator.migrate()
            dependencies.structuredMigrator.migrate()
            speed.reloadAsync()
            visitedStore.reload()
            storage.refreshSnapshots()
            storage.refreshStorageUsage()
            visitedStore.fillDays()
        }
        viewModelScope.launch { engine.selectedSub.drop(1).collect { refreshRatLock() } }
        observeSettings()
        dependencies.scheduleAutoBackup()
        if (settings.updateAuto.value && updates.isDue()) checkForUpdates()
    }

    /**
     * Side effects that used to live in the setters now follow the stored value, so a restored
     * backup runs them too. Dropping the initial emission keeps startup from repeating what the
     * engines and AppDependencies already read when they were constructed.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            settings.pollIntervalMs.flow.drop(1).distinctUntilChanged().collect { engine.onPollIntervalChanged() }
        }
        viewModelScope.launch {
            settings.pingEnabled.flow.drop(1).distinctUntilChanged().collect { engine.onPingEnabledChanged(it) }
        }
        viewModelScope.launch {
            settings.gpsEnabled.flow.drop(1).distinctUntilChanged().collect { engine.onGpsEnabledChanged(it) }
        }
        viewModelScope.launch {
            settings.themeMode.flow.drop(1).distinctUntilChanged().collect { dependencies.applyThemeMode(it) }
        }
        viewModelScope.launch {
            settings.alwaysRecord.flow.drop(1).distinctUntilChanged().collect { storage.setAlwaysRecord(it) }
        }
        viewModelScope.launch {
            combine(settings.retentionDays.flow, settings.sizeCapMb.flow) { days, mb -> days to mb }
                .drop(1)
                .distinctUntilChanged()
                .collect { applyRetentionPolicy() }
        }
        viewModelScope.launch {
            settings.overlayEnabled.flow.drop(1).distinctUntilChanged().collect { reconcileForegroundService() }
        }
        viewModelScope.launch {
            settings.backgroundMonitoring.flow.drop(1).distinctUntilChanged().collect { reconcileForegroundService() }
        }
        viewModelScope.launch {
            settings.gnbBits.flow.drop(1).distinctUntilChanged().collect { engine.refreshTelephony() }
        }
        viewModelScope.launch {
            settings.updateAuto.flow.drop(1).distinctUntilChanged().collect { on ->
                if (on && updates.isDue()) checkForUpdates()
            }
        }
        viewModelScope.launch {
            settings.rootEnabled.flow.drop(1).distinctUntilChanged().collect { enabled ->
                if (state.value.root.available == true) engine.applyRootEnabled(enabled != false)
            }
        }
    }

    /** Not persisted. Ignored when [subId] is not in the active list. */
    fun setSelectedSub(subId: Int) = engine.setSelectedSub(subId)

    fun onPermissionsResult() {
        engine.onPermissionsResult()
        refreshRatLock()
        refreshConnectivity()
    }

    /** The HUD can start from a Quick Settings tile with no activity, which is what normally starts sampling. */
    fun ensureSampling() {
        if (engine.ensureSampling()) {
            refreshRatLock()
            refreshConnectivity()
        }
    }

    fun setPollInterval(ms: Long) {
        settings.pollIntervalMs.value = ms
    }

    fun flushStorage() = engine.flushStorage()

    /** Screens are visible; display-only root detail is only worth reading while they are. */
    fun setUiVisible(visible: Boolean) = engine.setUiVisible(visible)

    fun clearHistory() = engine.clearHistory()

    // ---- root -------------------------------------------------------------------------------

    fun probeRoot() = engine.probeRoot(onRootAvailable = { refreshPrivApp() })

    fun setRootEnabled(on: Boolean) {
        settings.rootEnabled.value = on
    }

    // ---- recording / location ----------------------------------------------------------------

    val gpsEnabled: StateFlow<Boolean> = settings.gpsEnabled.flow
    fun setGpsEnabled(on: Boolean) {
        settings.gpsEnabled.value = on
    }

    // Two prefs rather than one enum so the existing on/off pref keeps its meaning for upgrades.
    val gpsMode: StateFlow<GpsMode> = combine(settings.gpsEnabled.flow, settings.gpsPauseWhenStill.flow, ::gpsModeOf)
        .stateIn(viewModelScope, SharingStarted.Eagerly, gpsModeOf(settings.gpsEnabled.value, settings.gpsPauseWhenStill.value))

    fun setGpsMode(mode: GpsMode) {
        if (mode != GpsMode.OFF) settings.gpsPauseWhenStill.value = mode == GpsMode.MOVING
        settings.gpsEnabled.value = mode != GpsMode.OFF
    }

    private val _recordingFlow = MutableStateFlow(false)
    val recordingFlow: StateFlow<Boolean> = _recordingFlow
    private val _recordingStartedAtMs = MutableStateFlow<Long?>(null)
    val recordingStartedAtMs: StateFlow<Long?> = _recordingStartedAtMs

    fun startRecording(retroactiveMinutes: Int = 0): Boolean =
        startRecordingFrom(dependencies.clock() - retroactiveMinutes.coerceAtLeast(0) * 60_000L)

    /** Starts a session whose range begins at [startAt]; a past time pulls earlier samples into it. */
    fun startRecordingFrom(startAt: Long): Boolean {
        if (_recordingFlow.value) return true
        val now = dependencies.clock()
        _recordingFlow.value = true
        _recordingStartedAtMs.value = startAt
        // Open the write gate before draining in-memory history so subsequent ticks queue directly.
        storage.setRecordingPending(true)
        val (backfillSamples, backfillEvents) = if (startAt < now) {
            historyStore.takeUnpersistedInRange(startAt, now)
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
        saveFrom(dependencies.clock() - minutes.coerceAtLeast(1) * 60_000L)

    /** Saves everything from [startAt] up to [endAt], or up to now, as a `saved` session. */
    suspend fun saveFrom(startAt: Long, endAt: Long? = null): SessionRecord {
        val end = endAt?.coerceAtMost(dependencies.clock()) ?: dependencies.clock()
        val (backfillSamples, backfillEvents) = historyStore.takeUnpersistedInRange(startAt, end)
        return storage.saveRange(
            startT = startAt,
            nowMs = end,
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
    suspend fun previewFrom(startAt: Long, endAt: Long? = null): RangePreview {
        val now = dependencies.clock()
        if (startAt == RangePreview.FROM_OLDEST_UNSAVED) return previewFrom(storage.oldestUnsavedTime() ?: now, endAt)
        val end = endAt?.coerceAtMost(now) ?: now
        val sub = selectedSub.value
        // Start at the first measurement, not the requested time: "today" on a phone that only began
        // measuring an hour ago would otherwise plot and save 22 empty hours. A past end is trimmed
        // the same way; a range up to now keeps now, because sampling goes on until it is saved.
        if (settings.alwaysRecord.value) return storage.loadRangePreview(startAt, end, sub, trimEnd = endAt != null)
        val samples = historyStore.samples(sub).filter { it.t in startAt..end }
        val from = samples.minOfOrNull { it.t }?.coerceAtLeast(startAt) ?: startAt
        val to = if (endAt == null) now else samples.maxOfOrNull { it.t }?.coerceAtMost(end) ?: end
        return RangePreview.of(from, to, samples)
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

    /** A stored session for replay, or a closer look at its part inside [within]. */
    suspend fun loadReplay(sessionId: Long, within: LongRange?): ReplayData =
        withContext(dependencies.ioDispatcher) { LogReader.loadSession(storage, sessionId, within) }

    suspend fun loadTrackRange(fromT: Long, toT: Long, subId: Int?): TrackRangeResult =
        storage.loadTrackRange(fromT, toT, subId)

    suspend fun loadSessionTrack(sessionId: Long, within: LongRange? = null): Pair<SessionRecord, TrackRangeResult> =
        storage.loadSessionTrack(sessionId, within = within)

    suspend fun importLogStreams(items: List<Pair<String, () -> InputStream?>>): LogImportSummary =
        dependencies.migrator.importStreams(items)

    suspend fun exportBackup(out: OutputStream, mode: MeasurementBackupMode): BackupArchive.Counts =
        withContext(dependencies.ioDispatcher) { dependencies.exportBackup(out, mode) }

    suspend fun importBackup(input: InputStream, restoreSettings: Boolean): BackupArchive.Counts =
        withContext(dependencies.ioDispatcher) { dependencies.importBackup(input, restoreSettings) }

    val autoBackup: StateFlow<AutoBackup.State> = dependencies.autoBackup.state

    /** [folder] as a tree URI, already granted for good; null turns automatic backup off. */
    fun setAutoBackupFolder(folder: String?) {
        dependencies.autoBackup.setFolder(folder)
        dependencies.scheduleAutoBackup()
        // The first one right away shows that the folder works.
        if (folder != null) runAutoBackup()
    }

    fun setAutoBackupMode(mode: MeasurementBackupMode) = dependencies.autoBackup.setMode(mode)

    fun runAutoBackup() {
        viewModelScope.launch(dependencies.ioDispatcher) { dependencies.autoBackup.run() }
    }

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
            viewModelScope.launch { visitedStore.fillDays(force = true) }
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
    ): SessionExportResult = withContext(dependencies.ioDispatcher) {
        val used = HashSet<String>()
        val files = ArrayList<File>(sessionIds.size)
        var gpsPoints = 0
        for (id in sessionIds) {
            val session = storage.session(id)
            SessionExporter.create(dir, session, format, used).use { out ->
                storage.forEachSessionPage(session, consumer = out::write)
                gpsPoints += out.gpsPoints
                files.add(out.file)
            }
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
        if (settings.overlayEnabled.value) {
            settings.overlayEnabled.value = false
        }
        engine.shutdown()
        dependencies.device.syncMonitorService(false)
    }

    override fun onCleared() {
        shutdown()
    }
}

enum class HudPage {
    SERVING,
    THROUGHPUT,
    ;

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
    val lastSample: SignalSample? = null,
)

data class SessionExportResult(
    val files: List<File>,
    val gpsPoints: Int = 0,
)

enum class GpsMode { MOVING, ALWAYS, OFF }

private fun gpsModeOf(enabled: Boolean, pauseWhenStill: Boolean) = when {
    !enabled -> GpsMode.OFF
    pauseWhenStill -> GpsMode.MOVING
    else -> GpsMode.ALWAYS
}
