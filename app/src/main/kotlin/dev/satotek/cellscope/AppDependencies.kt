package dev.satotek.cellscope

import android.app.UiModeManager
import android.content.Context
import dev.satotek.cellscope.data.DeviceRepository
import dev.satotek.cellscope.engine.HistoryStore
import dev.satotek.cellscope.data.backup.BackupArchive
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import dev.satotek.cellscope.data.snapshot.SnapshotWriter
import dev.satotek.cellscope.data.speed.DbSpeedResultStore
import dev.satotek.cellscope.data.storage.CellScopeDatabase
import java.io.InputStream
import java.io.OutputStream
import dev.satotek.cellscope.data.storage.migration.LegacyLogMigrator
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.migration.PrefsMigrationStateStore
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.migration.SettingsSpeedPrefsSource
import dev.satotek.cellscope.data.storage.migration.StructuredDataMigrator
import java.io.File
import dev.satotek.cellscope.data.telephony.CellMapper
import dev.satotek.cellscope.data.telephony.SimRepository
import dev.satotek.cellscope.data.telephony.SimSummaryMonitor
import dev.satotek.cellscope.data.telephony.TelephonyRepository
import dev.satotek.cellscope.data.visits.VisitedCellsStore
import dev.satotek.cellscope.data.location.LocationRepository
import dev.satotek.cellscope.data.location.PlaceNameResolver
import dev.satotek.cellscope.data.settings.SettingsStore
import dev.satotek.cellscope.data.update.UpdateRepository
import dev.satotek.cellscope.engine.SamplingEngine

/** Owns shared data sources independently of Compose and activity recreation. */
class AppDependencies(context: Context) {
    private val app = context.applicationContext
    val settings = SettingsStore(app)
    val device = DeviceRepository(app)
    val sims = SimRepository(app)
    val simSummaries = SimSummaryMonitor(app)
    val database = CellScopeDatabase(app)
    val speedStore = DbSpeedResultStore(database)
    val storage = MeasurementRepository(
        db = database,
        retentionMs = RetentionPolicy.retentionMsForDays(settings.retentionDays.value),
        maxSizeBytes = RetentionPolicy.sizeCapBytesForMb(settings.sizeCapMb.value),
        alwaysRecord = settings.alwaysRecord.value,
        snapshotImagesBytes = { SnapshotWriter.imagesSizeBytes(app) },
    )
    val migrator = LegacyLogMigrator(
        logsDir = File(app.getExternalFilesDir(null), "logs"),
        repository = storage,
        stateStore = PrefsMigrationStateStore(app),
    )
    val structuredMigrator = StructuredDataMigrator(
        db = database,
        logsDir = File(app.getExternalFilesDir(null), "logs"),
        visitsDir = File(app.getExternalFilesDir(null), "visits"),
        snapshotsDir = File(app.getExternalFilesDir(null), SnapshotWriter.DIR_NAME),
        speedPrefs = SettingsSpeedPrefsSource(settings),
        stateStore = PrefsMigrationStateStore(app, StructuredDataMigrator.STATE_PREFS_NAME),
    )
    val history = HistoryStore()
    val cellMapper = CellMapper { settings.gnbBits.value }
    val visits = VisitedCellsStore(database)
    fun telephony(subId: Int) = TelephonyRepository(app, subId, cellMapper)

    val location = LocationRepository(app)
    val places = PlaceNameResolver(app)
    val updates = UpdateRepository(app)
    val updateInstaller = dev.satotek.cellscope.data.update.UpdateInstaller(app)

    val engine: SamplingEngine by lazy {
        SamplingEngine(
            simsRepo = sims,
            summaryMonitor = simSummaries,
            telephonyFactory = ::telephony,
            locationSource = location,
            storage = storage,
            historyStore = history,
            defaultDataSubId = device::defaultDataSubId,
            defaultDataSlot = device::defaultDataSlot,
            pollIntervalMs = { settings.pollIntervalMs.value },
            pingHost = { settings.pingHost.value },
            pingEnabled = { settings.pingEnabled.value },
            gpsEnabled = { settings.gpsEnabled.value },
            rootEnabled = { settings.rootEnabled.value },
            setRootEnabledPref = { settings.rootEnabled.value = it },
            visits = visits,
        )
    }

    init { applyThemeMode(settings.themeMode.value) }

    /**
     * Tells the system which night mode this app wants. Compose alone cannot reach the splash screen
     * or the window background, which the system draws from `values-night` before the first frame,
     * so without this a forced theme starts in the wrong colour and flips once Compose draws.
     */
    fun applyThemeMode(mode: String) {
        val night = when (mode) {
            "light" -> UiModeManager.MODE_NIGHT_NO
            "dark" -> UiModeManager.MODE_NIGHT_YES
            else -> UiModeManager.MODE_NIGHT_AUTO
        }
        app.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(night)
    }

    suspend fun exportBackup(out: OutputStream, mode: MeasurementBackupMode): BackupArchive.Counts =
        BackupArchive.export(app, out, database, storage, mode)

    suspend fun importBackup(input: InputStream, restoreSettings: Boolean): BackupArchive.Counts =
        BackupArchive.import(app, input, restoreSettings, database, storage)
}
