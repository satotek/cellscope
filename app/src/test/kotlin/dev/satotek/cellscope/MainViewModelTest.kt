package dev.satotek.cellscope

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import dev.satotek.cellscope.data.DeviceRepository
import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.location.LocationReading
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.speed.SpeedProgress
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.TelephonySource
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.engine.SamplingEngine
import dev.satotek.cellscope.fakes.FakeLocationSource
import dev.satotek.cellscope.fakes.FakeSimSource
import dev.satotek.cellscope.fakes.FakeSimSummarySource
import dev.satotek.cellscope.fakes.FakeTelephonySource
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.overlay.HudSize
import dev.satotek.cellscope.ui.theme.Appearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Behaviour tests for [MainViewModel] over Robolectric SharedPreferences and the existing fake
 * engine sources. All coroutines (viewModelScope, SamplingEngine, MeasurementRepository) share
 * one virtual-time test scheduler; no su, foreground service, or network call ever runs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MainViewModelTest {

    private companion object {
        const val CLOCK_BASE = 1_700_000_000_000L
        const val DAY_MS = 24L * 60 * 60 * 1_000L
        const val PREFS_FILE = "settings"

        fun sim(id: Int, dds: Boolean = false) =
            SimInfo(id, id - 1, 0, "SIM $id", false, dds, false)

        fun servingCell(pci: Int, rsrp: Int = -90) = CellEntry(
            rat = Rat.LTE,
            registered = true,
            isPrimary = true,
            isSecondary = false,
            mcc = "440",
            mnc = "54",
            operator = "KDDI",
            cellId = 987654321L,
            gnbOrEnb = 385802L,
            sectorId = 17,
            pci = pci,
            tac = 12345,
            arfcn = 1300,
            bands = listOf(3),
            bandwidthKhz = 20_000,
            dlMhz = 1815.0,
            ulMhz = 1720.0,
            rssi = -75,
            rsrp = rsrp,
            rsrq = -10,
            sinr = 15,
            cqi = 12,
            ta = 4,
            csiRsrp = null,
            csiRsrq = null,
            csiSinr = null,
            level = 4,
            asuLevel = 50,
            timestampNanos = 0L,
        )
    }

    private class ControllableTelephonySource(
        val delegate: FakeTelephonySource,
    ) : TelephonySource by delegate {
        var allowedMask: Long? = null
        var nextAllowedMasks: ArrayDeque<Long?> = ArrayDeque()
        var setRatLockError: String? = null
        var setRatLockCalls = mutableListOf<RatLock.Mode>()

        override fun allowedNetworkTypes(): Long? =
            if (nextAllowedMasks.isNotEmpty()) nextAllowedMasks.removeFirst() else allowedMask

        override fun setRatLock(mode: RatLock.Mode): String? {
            setRatLockCalls += mode
            if (setRatLockError == null && nextAllowedMasks.isEmpty()) {
                allowedMask = mode.mask
            }
            return setRatLockError
        }
    }

    private class FakeDeviceRepository(context: Context) : DeviceRepository(context) {
        var overlayPermission = false
        var connectivityState = Connectivity(wifiOn = false, airplaneOn = false)
        val syncMonitorCalls = mutableListOf<Boolean>()
        var notificationRefreshCount = 0
        val deletedSnapshotPaths = mutableListOf<List<String>>()
        var snapshotWriteFailure: Throwable? = null
        var snapshotWriteFile: File = File("/tmp/fake-snapshot.png")
        var mapResult: Bitmap? = null
        val fetchMapCalls = mutableListOf<Pair<Double, Double>>()

        override fun connectivity(): Connectivity = connectivityState
        override suspend fun installPrivApp(): String? = null
        override fun canDrawOverlays(): Boolean = overlayPermission
        override fun syncMonitorService(shouldRun: Boolean) {
            syncMonitorCalls += shouldRun
        }
        override fun refreshMonitorNotification() {
            notificationRefreshCount++
        }
        override fun defaultDataSubId(): Int = 1
        override fun defaultDataSlot(): Int = 0
        override fun measureSpeed(server: String?, serving: CellEntry?, subId: Int?, plan: dev.satotek.cellscope.data.speed.SpeedPlan): Flow<SpeedProgress> =
            emptyFlow()
        override suspend fun fetchMap(latitude: Double, longitude: Double): Bitmap? {
            fetchMapCalls += latitude to longitude
            return mapResult
        }
        override fun writeSnapshot(
            bitmap: Bitmap,
            snapshot: Snapshot,
            takenAt: Long,
            includeLocation: Boolean,
            saveToGallery: Boolean,
            sessionId: Long?,
        ): Pair<File, SnapshotRecord> {
            snapshotWriteFailure?.let { throw it }
            return snapshotWriteFile to SnapshotRecord(
                t = takenAt,
                filePath = snapshotWriteFile.name,
                sessionId = sessionId,
            )
        }
        override fun deleteSnapshotFiles(filePaths: Collection<String>) {
            deletedSnapshotPaths += filePaths.toList()
        }
    }

    private class Harness(
        testScope: TestScope,
        sims: List<SimInfo> = listOf(sim(1, dds = true)),
        pingProbe: suspend (String) -> Double? = { 18.5 },
        initialPrefs: SharedPreferences.Editor.() -> Unit = {},
    ) {
        val context: Context = ApplicationProvider.getApplicationContext()
        val rawPrefs: SharedPreferences = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val scheduler = testScope.testScheduler
        val dispatcher = StandardTestDispatcher(scheduler)
        val device = FakeDeviceRepository(context)
        val db = FakeMeasurementDb()
        val simSource = FakeSimSource(sims)
        val summarySource = FakeSimSummarySource()
        val locationSource = FakeLocationSource()
        val appliedThemes = mutableListOf<String>()
        private val repos = LinkedHashMap<Int, ControllableTelephonySource>()
        private val viewModelStore = ViewModelStore()
        val deps: AppDependencies
        val vm: MainViewModel

        val nowMs: Long get() = CLOCK_BASE + scheduler.currentTime

        init {
            // Keep updateAuto off unless a test explicitly enables it so init never hits GitHub.
            rawPrefs.edit()
                .clear()
                .putBoolean("update_auto", false)
                .apply(initialPrefs)
                .commit()

            Dispatchers.setMain(dispatcher)

            deps = AppDependencies(
                context = context,
                device = device,
                database = db,
                ioDispatcher = dispatcher,
                storageScope = testScope.backgroundScope,
                clock = { nowMs },
                themeModeApplier = { appliedThemes += it },
                engineFactory = { d ->
                    SamplingEngine(
                        simsRepo = simSource,
                        summaryMonitor = summarySource,
                        telephonyFactory = { subId -> repo(subId) },
                        locationSource = locationSource,
                        storage = d.storage,
                        historyStore = d.history,
                        defaultDataSubId = device::defaultDataSubId,
                        defaultDataSlot = device::defaultDataSlot,
                        pollIntervalMs = { d.settings.pollIntervalMs.value },
                        pingHost = { d.settings.pingHost.value },
                        pingEnabled = { d.settings.pingEnabled.value },
                        gpsEnabled = { d.settings.gpsEnabled.value },
                        rootEnabled = { d.settings.rootEnabled.value },
                        setRootEnabledPref = { d.settings.rootEnabled.value = it },
                        visits = d.visits,
                        scope = testScope.backgroundScope,
                        clock = { nowMs },
                        elapsedRealtime = { scheduler.currentTime },
                        mobileBytes = { 0L to 0L },
                        pingProbe = pingProbe,
                    )
                },
            )

            vm = ViewModelProvider(
                viewModelStore,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(deps) as T
                },
            )[MainViewModel::class.java]

            // Let init's observeSettings() collectors subscribe and consume their initial value.
            scheduler.runCurrent()
        }

        fun repo(subId: Int): ControllableTelephonySource =
            repos.getOrPut(subId) { ControllableTelephonySource(FakeTelephonySource(subId)) }

        fun settle() = scheduler.runCurrent()

        fun advance(ms: Long) {
            scheduler.advanceTimeBy(ms)
            scheduler.runCurrent()
        }

        fun close() {
            viewModelStore.clear()
            scheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    // ---- settings setters & side effects --------------------------------------------------------

    @Test
    fun setPollIntervalClampsRangeAndRestartsEnginePolling() = runTest {
        val h = Harness(this)
        try {
            h.repo(1).delegate.cells.value = listOf(servingCell(pci = 42))
            h.vm.ensureSampling()
            h.settle()

            h.advance(1_000L)
            assertEquals(1, h.vm.history.value.samples.size)

            h.vm.setPollInterval(100L)
            h.settle()
            assertEquals(500L, h.vm.pollIntervalMs.value)
            assertEquals(500L, h.deps.settings.pollIntervalMs.value)
            h.advance(500L)
            assertEquals(2, h.vm.history.value.samples.size)

            h.vm.setPollInterval(99_999L)
            h.settle()
            assertEquals(10_000L, h.vm.pollIntervalMs.value)
            assertEquals(10_000L, h.deps.settings.pollIntervalMs.value)
            h.advance(5_000L)
            assertEquals(2, h.vm.history.value.samples.size)
            h.advance(5_000L)
            assertEquals(3, h.vm.history.value.samples.size)
        } finally {
            h.close()
        }
    }

    @Test
    fun setPingAndSpeedHostsTrimWhitespaceAndPersist() = runTest {
        val h = Harness(this)
        try {
            h.vm.setPingHost("  8.8.8.8  ")
            h.vm.setSpeedServer("  ndt.example.test  ")

            assertEquals("8.8.8.8", h.vm.pingHost.value)
            assertEquals("8.8.8.8", h.deps.settings.pingHost.value)
            assertEquals("ndt.example.test", h.vm.speedServer.value)
            assertEquals("ndt.example.test", h.deps.settings.speedServer.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun setPingEnabledTogglesEnginePingLoop() = runTest {
        var probes = 0
        val h = Harness(this, pingProbe = {
            probes++
            21.0
        })
        try {
            h.repo(1).delegate.cells.value = listOf(servingCell(pci = 42))
            h.vm.ensureSampling()
            h.settle()
            h.advance(1_000L)
            assertEquals(21.0, h.vm.history.value.lastSample?.rttMs)
            assertTrue(probes >= 1)

            h.vm.setPingEnabled(false)
            h.settle()
            assertFalse(h.vm.pingEnabled.value)
            val probesWhenDisabled = probes
            h.advance(1_000L)
            assertNull(h.vm.history.value.lastSample?.rttMs)
            assertEquals(probesWhenDisabled, probes)

            h.vm.setPingEnabled(true)
            h.settle()
            h.advance(1_000L)
            assertTrue(h.vm.pingEnabled.value)
            assertEquals(21.0, h.vm.history.value.lastSample?.rttMs)
            assertTrue(probes > probesWhenDisabled)
        } finally {
            h.close()
        }
    }

    @Test
    fun setGpsEnabledStopsLocationAndClearsLastFix() = runTest {
        val h = Harness(this)
        try {
            h.vm.ensureSampling()
            h.settle()
            h.locationSource.emit(LocationReading(35.68 to 139.76, accuracyM = 5f))
            assertEquals(35.68 to 139.76, h.vm.state.value.location)

            h.vm.setGpsEnabled(false)
            h.settle()

            assertFalse(h.vm.gpsEnabled.value)
            assertNull(h.vm.state.value.location)
            assertTrue(h.locationSource.stopCount >= 1)

            h.vm.setGpsEnabled(true)
            h.settle()
            h.locationSource.emit(LocationReading(34.69 to 135.50, accuracyM = 8f))
            assertEquals(34.69 to 135.50, h.vm.state.value.location)
        } finally {
            h.close()
        }
    }

    @Test
    fun setGnbBitsClampsRangeAndRefreshesTelephony() = runTest {
        val h = Harness(this)
        try {
            val before = h.repo(1).delegate.refreshCount

            h.vm.setGnbBits(10)
            h.settle()
            assertEquals(22, h.vm.gnbBits.value)
            assertEquals(before + 1, h.repo(1).delegate.refreshCount)

            h.vm.setGnbBits(40)
            h.settle()
            assertEquals(32, h.vm.gnbBits.value)
            assertEquals(before + 2, h.repo(1).delegate.refreshCount)
        } finally {
            h.close()
        }
    }

    @Test
    fun setStackedPanelsPersistsPanelList() = runTest {
        val h = Harness(this)
        try {
            val custom = listOf("SINR", "RSRP", "RTT")
            h.vm.setStackedPanels(custom)

            assertEquals(custom, h.vm.stackedPanels.value)
            assertEquals(custom, h.deps.settings.stackedPanels.value)
            assertEquals("SINR,RSRP,RTT", h.rawPrefs.getString("stack_panels", null))
        } finally {
            h.close()
        }
    }

    @Test
    fun setDisplayMapHudAndSnapshotPreferencesUpdateExposedFlows() = runTest {
        val h = Harness(this)
        try {
            h.vm.setPipAuto(true)
            h.vm.setKeepScreenOn(true)
            h.vm.setStatusBarMetric(StatusBarMetric.SINR)
            h.vm.setStatusBarStyle(StatusBarStyle.ICON)
            h.vm.setMapTrackMetric(TrackMetric.SINR)
            h.vm.setMapShowSites(true)
            h.vm.setMapShowEvents(false)
            h.vm.setRecordingFrame(false)
            h.vm.setHudSize(HudSize.DETAILED)
            h.vm.setHudOpacity(10)
            h.vm.setHudPosDp(12 to 34)
            h.vm.setSnapshotIncludeLocation(false)
            h.vm.setSnapshotSaveGallery(false)
            h.vm.setSnapshotIncludeDetails(true)
            h.vm.setSnapshotIncludeDevice(false)
            h.vm.setRootEnabled(false)

            assertTrue(h.vm.pipAuto.value)
            assertTrue(h.vm.keepScreenOn.value)
            assertEquals(StatusBarMetric.SINR, h.vm.statusBarMetric.value)
            assertEquals(StatusBarStyle.ICON, h.vm.statusBarStyle.value)
            assertEquals(TrackMetric.SINR, h.vm.mapTrackMetric.value)
            assertTrue(h.vm.mapShowSites.value)
            assertFalse(h.vm.mapShowEvents.value)
            assertFalse(h.vm.recordingFrame.value)
            assertEquals(HudSize.DETAILED, h.vm.hudSize.value)
            assertEquals(60, h.vm.hudOpacity.value)
            assertEquals(12 to 34, h.vm.hudPosDp.value)
            assertFalse(h.vm.snapshotIncludeLocation.value)
            assertFalse(h.vm.snapshotSaveGallery.value)
            assertTrue(h.vm.snapshotIncludeDetails.value)
            assertFalse(h.vm.snapshotIncludeDevice.value)
            assertEquals(false, h.deps.settings.rootEnabled.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun setAndToggleRatTileCycleMaintainAtLeastTwoModes() = runTest {
        val h = Harness(this)
        try {
            h.vm.setRatTileCycle(listOf(RatLock.Mode.LTE_ONLY, RatLock.Mode.AUTO))
            assertEquals(listOf(RatLock.Mode.AUTO, RatLock.Mode.LTE_ONLY), h.vm.ratTileCycle.value)

            // Refuses to shrink below two entries.
            h.vm.toggleRatTileMode(RatLock.Mode.AUTO)
            assertEquals(listOf(RatLock.Mode.AUTO, RatLock.Mode.LTE_ONLY), h.vm.ratTileCycle.value)

            // Adds a third entry, then allows removing one.
            h.vm.toggleRatTileMode(RatLock.Mode.NR_ONLY)
            assertEquals(
                listOf(RatLock.Mode.AUTO, RatLock.Mode.NR_ONLY, RatLock.Mode.LTE_ONLY),
                h.vm.ratTileCycle.value,
            )
            h.vm.toggleRatTileMode(RatLock.Mode.NR_ONLY)
            assertEquals(listOf(RatLock.Mode.AUTO, RatLock.Mode.LTE_ONLY), h.vm.ratTileCycle.value)
        } finally {
            h.close()
        }
    }

    // ---- external SharedPreferences writes (backup restore guarantee) ---------------------------

    @Test
    fun externalPollIntervalWriteRestartsEnginePolling() = runTest {
        val h = Harness(this)
        try {
            h.repo(1).delegate.cells.value = listOf(servingCell(pci = 42))
            h.vm.ensureSampling()
            h.settle()
            h.advance(1_000L)
            assertEquals(1, h.vm.history.value.samples.size)

            // Simulate backup restore writing the SharedPreferences file directly.
            h.rawPrefs.edit().putLong("poll_ms", 3_000L).commit()
            h.settle()

            assertEquals(3_000L, h.vm.pollIntervalMs.value)
            h.advance(1_000L)
            assertEquals(1, h.vm.history.value.samples.size)
            h.advance(2_000L)
            assertEquals(2, h.vm.history.value.samples.size)
        } finally {
            h.close()
        }
    }

    @Test
    fun externalThemeModeWriteTriggersApplyThemeMode() = runTest {
        val h = Harness(this)
        try {
            // AppDependencies.init applied the initial mode once; VM init's drop(1) did not repeat it.
            assertEquals(listOf("system"), h.appliedThemes)

            h.rawPrefs.edit().putString("theme", "dark").commit()
            h.settle()

            assertEquals("dark", h.vm.appearance.value.mode)
            assertEquals(listOf("system", "dark"), h.appliedThemes)
        } finally {
            h.close()
        }
    }

    @Test
    fun externalRetentionPolicyWritePrunesExpiredSamples() = runTest {
        val h = Harness(this)
        try {
            val expiredT = h.nowMs - 5 * DAY_MS
            val recentT = h.nowMs - 60 * 60 * 1_000L
            h.db.insertBatch(
                listOf(
                    SampleRecord(t = expiredT, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -90),
                    SampleRecord(t = recentT, subId = 1, rat = Rat.LTE, band = "B3", pci = 11, rsrp = -88),
                ),
                emptyList(),
            )
            assertEquals(2, h.db.samples.size)

            // Default retention is 7 days; tightening it externally to 1 day triggers immediate pruning.
            h.rawPrefs.edit().putInt("storage_retention_days", 1).commit()
            h.settle()

            assertEquals(1, h.vm.retentionDays.value)
            assertEquals(listOf(recentT), h.db.samples.map { it.t })
        } finally {
            h.close()
        }
    }

    @Test
    fun externalAlwaysRecordWriteStopsPersistingLiveSamples() = runTest {
        val h = Harness(this)
        try {
            h.repo(1).delegate.cells.value = listOf(servingCell(pci = 42))
            h.vm.ensureSampling()
            h.settle()

            h.rawPrefs.edit().putBoolean("storage_always_record", false).commit()
            h.settle()
            assertFalse(h.vm.alwaysRecord.value)

            h.advance(1_000L)
            h.vm.flushStorage()
            h.settle()

            assertEquals(1, h.vm.history.value.samples.size)
            assertTrue(h.db.samples.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun setRetentionDaysAndSizeCapApplyRetentionPolicy() = runTest {
        val h = Harness(this)
        try {
            val expiredT = h.nowMs - 4 * DAY_MS
            val recentT = h.nowMs - 10 * 60 * 1_000L
            h.db.insertBatch(
                listOf(
                    SampleRecord(t = expiredT, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -90),
                    SampleRecord(t = recentT, subId = 1, rat = Rat.LTE, band = "B3", pci = 11, rsrp = -88),
                ),
                emptyList(),
            )

            h.vm.setRetentionDays(1)
            h.vm.setSizeCapMb(100)
            h.settle()

            assertEquals(1, h.vm.retentionDays.value)
            assertEquals(100, h.vm.sizeCapMb.value)
            assertEquals(listOf(recentT), h.db.samples.map { it.t })
        } finally {
            h.close()
        }
    }

    // ---- recording lifecycle & sessions ---------------------------------------------------------

    @Test
    fun startAndStopRecordingFlipFlowAndCreateCloseSession() = runTest {
        val h = Harness(this)
        try {
            assertFalse(h.vm.recordingFlow.value)
            assertFalse(h.vm.recording)
            assertNull(h.vm.activeSession.value)

            assertTrue(h.vm.startRecording())
            h.settle()

            assertTrue(h.vm.recordingFlow.value)
            assertTrue(h.vm.recording)
            assertEquals(h.nowMs, h.vm.recordingStartedAtMs.value)
            val active = h.vm.activeSession.value
            assertNotNull(active)
            assertNull(active!!.endT)
            assertEquals(SessionKind.RECORD, active.kind)
            assertEquals(1, h.vm.sessions.value.size)
            assertEquals(true, h.device.syncMonitorCalls.last())

            // Starting again while active is a no-op and keeps the single open session.
            assertTrue(h.vm.startRecording())
            h.settle()
            assertEquals(1, h.vm.sessions.value.size)

            h.advance(2_000L)
            h.vm.stopRecording()
            h.settle()

            assertFalse(h.vm.recordingFlow.value)
            assertNull(h.vm.recordingStartedAtMs.value)
            assertNull(h.vm.activeSession.value)
            val closed = h.vm.sessions.value.single()
            assertEquals(h.nowMs, closed.endT)
            assertEquals(false, h.device.syncMonitorCalls.last())
        } finally {
            h.close()
        }
    }

    @Test
    fun retroactiveStartRecordingIncludesEarlierInMemorySamples() = runTest {
        val h = Harness(this, initialPrefs = { putBoolean("storage_always_record", false) })
        try {
            h.repo(1).delegate.cells.value = listOf(servingCell(pci = 42))
            h.vm.ensureSampling()
            h.settle()

            repeat(3) { h.advance(1_000L) }
            assertEquals(3, h.vm.history.value.samples.size)
            assertTrue(h.db.samples.isEmpty())

            assertTrue(h.vm.startRecording(retroactiveMinutes = 1))
            h.settle()

            val session = h.vm.activeSession.value!!
            assertEquals(h.nowMs - 60_000L, session.startT)
            val (_, persisted) = h.deps.storage.loadSessionSamples(session.id)
            assertEquals(3, persisted.size)
            assertEquals(listOf(42, 42, 42), persisted.map { it.pci })
        } finally {
            h.close()
        }
    }

    @Test
    fun toggleAndSetRecordingControlSessionState() = runTest {
        val h = Harness(this)
        try {
            assertTrue(h.vm.toggleRecording())
            h.settle()
            assertTrue(h.vm.recordingFlow.value)

            assertFalse(h.vm.toggleRecording())
            h.settle()
            assertFalse(h.vm.recordingFlow.value)

            assertTrue(h.vm.setRecording(true))
            h.settle()
            assertTrue(h.vm.recordingFlow.value)

            assertFalse(h.vm.setRecording(false))
            h.settle()
            assertFalse(h.vm.recordingFlow.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun deleteActiveSessionClearsRecordingStateAndStopsService() = runTest {
        val h = Harness(this)
        try {
            h.vm.startRecording()
            h.settle()
            val id = h.vm.activeSession.value!!.id

            h.vm.deleteSessions(listOf(id))
            h.settle()

            assertFalse(h.vm.recordingFlow.value)
            assertNull(h.vm.recordingStartedAtMs.value)
            assertNull(h.vm.activeSession.value)
            assertTrue(h.vm.sessions.value.isEmpty())
            assertEquals(false, h.device.syncMonitorCalls.last())
        } finally {
            h.close()
        }
    }

    @Test
    fun saveRecentCreatesSavedSessionWithInMemoryBackfill() = runTest {
        val h = Harness(this, initialPrefs = { putBoolean("storage_always_record", false) })
        try {
            h.repo(1).delegate.cells.value = listOf(servingCell(pci = 77))
            h.vm.ensureSampling()
            h.settle()
            repeat(2) { h.advance(1_000L) }

            val saved = h.vm.saveRecent(minutes = 5)
            h.settle()

            assertEquals(SessionKind.SAVED, saved.kind)
            assertNotNull(saved.endT)
            val (_, samples) = h.deps.storage.loadSessionSamples(saved.id)
            assertEquals(2, samples.size)
            assertEquals(listOf(77, 77), samples.map { it.pci })
        } finally {
            h.close()
        }
    }

    @Test
    fun previewFromReadsMemoryWhenAlwaysRecordOffAndStorageWhenOn() = runTest {
        val h = Harness(this, initialPrefs = { putBoolean("storage_always_record", false) })
        try {
            h.repo(1).delegate.cells.value = listOf(servingCell(pci = 42))
            h.vm.ensureSampling()
            h.settle()
            h.advance(1_000L)
            h.advance(1_000L)

            val memPreview = h.vm.previewFrom(h.nowMs - 60_000L)
            assertEquals(2, memPreview.sampleCount)

            val dbSampleT = h.nowMs - 30_000L
            h.db.insertBatch(
                listOf(SampleRecord(t = dbSampleT, subId = 1, rat = Rat.LTE, band = "B3", pci = 99, rsrp = -85)),
                emptyList(),
            )
            h.vm.setAlwaysRecord(true)
            h.settle()

            val dbPreview = h.vm.previewFrom(h.nowMs - 60_000L)
            assertEquals(1, dbPreview.sampleCount)
            assertEquals(dbSampleT, dbPreview.fromT)
        } finally {
            h.close()
        }
    }

    @Test
    fun aPastRangeIsPreviewedAndSavedWithoutWhatCameAfter() = runTest {
        val h = Harness(this)
        try {
            val day = 24 * 60 * 60_000L
            fun sample(t: Long, pci: Int) = SampleRecord(t = t, subId = 1, rat = Rat.LTE, band = "B3", pci = pci, rsrp = -85)
            val start = h.nowMs - 2 * day
            val end = h.nowMs - day
            h.db.insertBatch(
                listOf(sample(start - 1_000L, 1), sample(start + 60_000L, 2), sample(end - 60_000L, 3), sample(end + 1_000L, 4)),
                emptyList(),
            )

            val preview = h.vm.previewFrom(start, end)
            assertEquals(2, preview.sampleCount)
            assertEquals(start + 60_000L, preview.fromT)
            assertEquals("a past end is trimmed to the last measurement", end - 60_000L, preview.toT)

            val saved = h.vm.saveFrom(preview.fromT, preview.toT)
            h.settle()
            assertEquals(end - 60_000L, saved.endT)
            assertEquals(listOf(2, 3), h.deps.storage.loadSessionSamples(saved.id).second.map { it.pci })
        } finally {
            h.close()
        }
    }

    // ---- appearance StateFlow -------------------------------------------------------------------

    @Test
    fun appearanceCombinesThemeModePureBlackAccentAndThresholds() = runTest {
        val h = Harness(this)
        try {
            assertEquals(
                Appearance("system", true, 0, SignalThresholds.STANDARD),
                h.vm.appearance.value,
            )

            h.vm.setThemeMode("dark")
            h.settle()
            assertEquals(Appearance("dark", true, 0, SignalThresholds.STANDARD), h.vm.appearance.value)
            assertEquals(listOf("system", "dark"), h.appliedThemes)

            h.vm.setPureBlack(false)
            h.settle()
            assertEquals(Appearance("dark", false, 0, SignalThresholds.STANDARD), h.vm.appearance.value)

            val seed = 0xFF336699.toInt()
            h.vm.setAccentSeed(seed)
            h.settle()
            assertEquals(Appearance("dark", false, seed, SignalThresholds.STANDARD), h.vm.appearance.value)

            h.vm.setSignalThresholds(SignalThresholds.STRICT)
            h.settle()
            assertEquals(Appearance("dark", false, seed, SignalThresholds.STRICT), h.vm.appearance.value)
        } finally {
            h.close()
        }
    }

    // ---- overlay / FGS reconciliation, HUD, RAT lock, snapshots, restore, shutdown --------------

    @Test
    fun reconcileOverlayDisablesPrefWithoutPermissionAndSyncsMonitorService() = runTest {
        val h = Harness(this)
        try {
            h.device.overlayPermission = false
            h.vm.setOverlayEnabled(true)
            h.settle()
            assertEquals(false, h.device.syncMonitorCalls.last())

            h.vm.reconcileOverlay()
            h.settle()
            assertFalse(h.vm.overlayEnabled.value)
            assertEquals(false, h.device.syncMonitorCalls.last())

            h.device.overlayPermission = true
            h.vm.setOverlayEnabled(true)
            h.settle()
            assertTrue(h.vm.overlayEnabled.value)
            assertEquals(true, h.device.syncMonitorCalls.last())

            h.vm.setOverlayEnabled(false)
            h.settle()
            assertEquals(false, h.device.syncMonitorCalls.last())

            h.vm.setBackgroundMonitoring(true)
            h.settle()
            assertTrue(h.vm.backgroundMonitoring.value)
            assertEquals(true, h.device.syncMonitorCalls.last())

            h.vm.onNotificationPermissionChanged()
            assertEquals(1, h.device.notificationRefreshCount)
        } finally {
            h.close()
        }
    }

    @Test
    fun cycleHudTogglesBetweenServingAndThroughput() = runTest {
        val h = Harness(this)
        try {
            assertEquals(HudPage.SERVING, h.vm.hudPage.value)
            h.vm.cycleHud()
            assertEquals(HudPage.THROUGHPUT, h.vm.hudPage.value)
            h.vm.cycleHud()
            assertEquals(HudPage.SERVING, h.vm.hudPage.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun setRatLockPollsUntilAsyncReadbackMatchesAndSurfacesErrors() = runTest {
        val h = Harness(this)
        try {
            val telephony = h.repo(1)
            telephony.allowedMask = RatLock.Mode.AUTO.mask
            h.vm.refreshRatLock()
            assertEquals(RatLock.Mode.AUTO, h.vm.ratLock.value)

            // Modem initially returns stale AUTO bitmask before settling on LTE_ONLY.
            telephony.nextAllowedMasks = ArrayDeque(listOf(RatLock.Mode.AUTO.mask, RatLock.Mode.LTE_ONLY.mask))
            h.vm.setRatLock(RatLock.Mode.LTE_ONLY)
            h.advance(60L)

            assertNull(h.vm.ratLockError.value)
            assertEquals(RatLock.Mode.LTE_ONLY, h.vm.ratLock.value)
            assertEquals(RatLock.Mode.LTE_ONLY.mask, h.vm.ratLockRaw.value)

            telephony.setRatLockError = "denied"
            telephony.allowedMask = RatLock.Mode.LTE_ONLY.mask
            h.vm.setRatLock(RatLock.Mode.NR_ONLY)
            h.settle()

            assertEquals("denied", h.vm.ratLockError.value)
            assertEquals(RatLock.Mode.LTE_ONLY, h.vm.ratLock.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun snapshotCaptureTransitionsThroughRenderDoneErrorAndAck() = runTest {
        val h = Harness(this)
        try {
            h.vm.setSnapshotIncludeLocation(false)
            h.vm.takeSnapshot()
            h.settle()

            assertEquals(SnapshotState.Capturing, h.vm.snapshotState.value)
            assertNotNull(h.vm.snapshotRender.value)
            assertFalse(h.vm.snapshotRender.value!!.includeLocation)

            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            h.vm.onSnapshotCaptured(bitmap)
            h.settle()

            assertNull(h.vm.snapshotRender.value)
            assertEquals(SnapshotState.Done(h.device.snapshotWriteFile), h.vm.snapshotState.value)
            assertEquals(1, h.vm.snapshots.value.size)

            h.vm.ackSnapshotState()
            assertEquals(SnapshotState.Idle, h.vm.snapshotState.value)

            h.vm.deleteSnapshots(listOf(h.device.snapshotWriteFile.name))
            h.settle()
            assertEquals(listOf(listOf(h.device.snapshotWriteFile.name)), h.device.deletedSnapshotPaths)
            assertTrue(h.vm.snapshots.value.isEmpty())

            h.vm.takeSnapshot()
            h.settle()
            h.vm.onSnapshotFailed("render failed")
            assertNull(h.vm.snapshotRender.value)
            assertEquals(SnapshotState.Error("render failed"), h.vm.snapshotState.value)
            h.vm.ackSnapshotState()
            assertEquals(SnapshotState.Idle, h.vm.snapshotState.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun setSelectedSubSwitchesSimAndRefreshesRatLock() = runTest {
        val h = Harness(this, sims = listOf(sim(1, dds = true), sim(2)))
        try {
            h.repo(1).allowedMask = RatLock.Mode.AUTO.mask
            h.repo(2).allowedMask = RatLock.Mode.NR_ONLY.mask
            h.device.connectivityState = DeviceRepository.Connectivity(wifiOn = true, airplaneOn = false)
            h.vm.ensureSampling()
            h.settle()

            assertEquals(1, h.vm.selectedSub.value)
            assertEquals(RatLock.Mode.AUTO, h.vm.ratLock.value)
            assertTrue(h.vm.wifiOn.value)
            assertFalse(h.vm.airplaneOn.value)

            h.vm.setSelectedSub(2)
            h.settle()

            assertEquals(2, h.vm.selectedSub.value)
            assertEquals(RatLock.Mode.NR_ONLY, h.vm.ratLock.value)

            h.repo(2).delegate.cells.value = listOf(servingCell(pci = 55))
            h.advance(1_000L)
            assertEquals(1, h.vm.history.value.samples.size)

            h.vm.clearHistory()
            h.settle()
            assertTrue(h.vm.history.value.samples.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun onBackupRestoredRefreshesSessionsAndHydratesHistory() = runTest {
        val h = Harness(this)
        try {
            val sampleT = h.nowMs - 5_000L
            h.db.insertBatch(
                listOf(SampleRecord(t = sampleT, subId = 1, rat = Rat.LTE, band = "B3", pci = 88, rsrp = -82)),
                emptyList(),
            )
            h.db.insertSession(
                startT = sampleT,
                endT = sampleT + 1_000L,
                kind = SessionKind.SAVED,
                name = "restored",
                subId = 1,
            )

            h.vm.onBackupRestored(BackupArchive.Counts(settings = true, sessions = 1, samples = 1))
            h.settle()

            assertEquals(1, h.vm.sessions.value.size)
            assertEquals(listOf(88), h.vm.history.value.samples.map { it.pci })
        } finally {
            h.close()
        }
    }

    @Test
    fun shutdownClearsRecordingOverlayAndStopsService() = runTest {
        val h = Harness(this)
        try {
            h.device.overlayPermission = true
            h.vm.setOverlayEnabled(true)
            h.vm.startRecording()
            h.settle()
            assertTrue(h.vm.recordingFlow.value)
            assertTrue(h.vm.overlayEnabled.value)

            h.vm.shutdown()
            h.settle()

            assertFalse(h.vm.recordingFlow.value)
            assertNull(h.vm.recordingStartedAtMs.value)
            assertFalse(h.vm.overlayEnabled.value)
            assertEquals(false, h.device.syncMonitorCalls.last())
        } finally {
            h.close()
        }
    }

    @Test
    fun takeSnapshotWithLocationIncludesLocationAndFetchesMap() = runTest {
        val h = Harness(this)
        try {
            val mapBitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            h.device.mapResult = mapBitmap
            h.vm.ensureSampling()
            h.settle()
            h.locationSource.emit(LocationReading(35.68 to 139.76, accuracyM = 4f))

            h.vm.takeSnapshot()
            h.settle()

            val req = h.vm.snapshotRender.value!!
            assertTrue(req.includeLocation)
            assertEquals(35.68 to 139.76, req.snapshot.location)
            assertEquals(mapBitmap, req.map)
            assertEquals(listOf(35.68 to 139.76), h.device.fetchMapCalls)
        } finally {
            h.close()
        }
    }

    @Test
    fun onSnapshotCapturedFailureTransitionsToErrorState() = runTest {
        val h = Harness(this)
        try {
            h.vm.setSnapshotIncludeLocation(false)
            h.vm.takeSnapshot()
            h.settle()

            h.device.snapshotWriteFailure = IllegalStateException("disk full")
            h.vm.onSnapshotCaptured(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
            h.settle()

            assertNull(h.vm.snapshotRender.value)
            assertEquals(SnapshotState.Error("disk full"), h.vm.snapshotState.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun exportSessionsWritesGpxAndCountsFiniteGpsPoints() = runTest {
        val h = Harness(this)
        val outDir = File(System.getProperty("java.io.tmpdir"), "cellscope-vm-export-${System.nanoTime()}")
        try {
            val t0 = h.nowMs - 2_000L
            h.db.insertBatch(
                listOf(
                    SampleRecord(t = t0, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -90, lat = 35.68, lon = 139.76),
                    SampleRecord(t = t0 + 1_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -89, lat = null, lon = null),
                    SampleRecord(t = t0 + 2_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 10, rsrp = -88, lat = 35.69, lon = 139.77),
                ),
                emptyList(),
            )
            val id = h.db.insertSession(t0, t0 + 2_000L, SessionKind.RECORD, "drive", subId = 1)

            val result = h.vm.exportSessions(outDir, listOf(id), ExportFormat.GPX)

            assertEquals(1, result.files.size)
            assertTrue(result.files.single().isFile)
            assertEquals(2, result.gpsPoints)
        } finally {
            outDir.deleteRecursively()
            h.close()
        }
    }

    @Test
    fun onBackupRestoredWithoutSettingsReloadsVisitedAndSnapshotsOnly() = runTest {
        val h = Harness(this)
        try {
            val snap = SnapshotRecord(t = h.nowMs - 1_000L, filePath = "restored.png")
            h.db.insertSnapshotIfAbsent(snap)

            h.vm.onBackupRestored(BackupArchive.Counts(settings = false, snapshots = 1))
            h.settle()

            assertEquals(listOf("restored.png"), h.vm.snapshots.value.map { it.filePath })
        } finally {
            h.close()
        }
    }

    @Test
    fun setVisitNoteUpdatesPersistedVisitedCell() = runTest {
        val h = Harness(this)
        try {
            val cell = VisitedCell(
                key = "440-54:LTE:987654321",
                plmn = "440-54",
                rat = "LTE",
                cellId = 987654321L,
                band = "B3",
                pci = 42,
                arfcn = 1300,
                firstSeen = h.nowMs - 10_000L,
                lastSeen = h.nowMs,
                bestRsrp = -85,
                visits = 1,
                simLabels = setOf("SIM 1"),
            )
            h.db.upsertVisitObservation(cell, site = null)
            h.vm.reloadVisitedCells()
            h.settle()

            h.vm.setVisitNote(cell.key, "rooftop macro")
            h.settle()

            assertEquals("rooftop macro", h.vm.visitedCells.value.single().note)
        } finally {
            h.close()
        }
    }

    @Test
    fun setUpdateAutoPersistsFlagWithoutNetworkCheckWhenNotDue() = runTest {
        val h = Harness(this)
        try {
            // Mark an update check as already performed at virtual "now" so isDue() is false.
            h.context.getSharedPreferences("update", Context.MODE_PRIVATE)
                .edit()
                .putLong("checked_at", h.nowMs)
                .commit()

            h.vm.setUpdateAuto(true)
            h.settle()

            assertTrue(h.vm.updateAuto.value)
            assertEquals(dev.satotek.cellscope.data.update.UpdateState.Unknown, h.vm.update.value)
        } finally {
            h.close()
        }
    }
}
