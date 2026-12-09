package dev.satotek.cellscope.data.storage.migration

import dev.satotek.cellscope.data.settings.SettingsStore
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StructuredDataCodecs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.TimeZone

/** Live status of the stage 3.5 startup migration for speed tests, visits, and snapshot sidecars. */
data class StructuredMigrationState(
    val running: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val failedSpeed: List<String> = emptyList(),
    val failedVisits: List<String> = emptyList(),
    val failedSnapshots: List<String> = emptyList(),
) {
    val failedFiles: List<String> get() = failedSpeed + failedVisits + failedSnapshots
}

/** Android-free access to the legacy `"speed_results"` SharedPreferences entry. */
interface LegacySpeedPrefsSource {
    fun readRaw(): String?
    fun clear()
}

class SettingsSpeedPrefsSource(private val settings: SettingsStore) : LegacySpeedPrefsSource {
    override fun readRaw(): String? = settings.readLegacySpeedResultsRaw()
    override fun clear() = settings.clearLegacySpeedResults()
}

/**
 * One-time verified startup migrator moving legacy structured files and preferences into SQLite:
 *  - Speed tests from legacy SharedPreferences (`speed_results`) and `logs/speed.csv` -> `speed_tests`
 *  - Visited cells & sites from legacy JSON files under `visits/` -> `visited_cells` / `visited_sites`
 *  - Snapshot JSON sidecars under `snapshots/` -> `snapshots` (keeping PNG files untouched)
 *
 * Each source is verified by reading back row counts/keys from [db] before the original file or
 * preference is removed. Corrupt or unverified sources are kept in place, skipped on subsequent
 * launches while unchanged, and surfaced in [state].
 */
class StructuredDataMigrator(
    private val db: MeasurementDb,
    private val logsDir: File,
    private val visitsDir: File,
    private val snapshotsDir: File,
    private val speedPrefs: LegacySpeedPrefsSource,
    private val stateStore: MigrationStateStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val tz: TimeZone = TimeZone.getDefault(),
) {
    private enum class Category { SPEED, VISITS, SNAPSHOTS }

    private sealed class Candidate {
        abstract val key: String
        abstract val category: Category
        abstract val displayName: String
        abstract val fingerprint: String

        data class SpeedPrefs(
            override val key: String,
            override val displayName: String,
            override val fingerprint: String,
            val raw: String,
        ) : Candidate() {
            override val category = Category.SPEED
        }

        data class SpeedCsv(
            override val key: String,
            override val displayName: String,
            override val fingerprint: String,
            val file: File,
        ) : Candidate() {
            override val category = Category.SPEED
        }

        data class VisitsJson(
            override val key: String,
            override val displayName: String,
            override val fingerprint: String,
            val file: File,
        ) : Candidate() {
            override val category = Category.VISITS
        }

        data class SnapshotSidecar(
            override val key: String,
            override val displayName: String,
            override val fingerprint: String,
            val file: File,
        ) : Candidate() {
            override val category = Category.SNAPSHOTS
        }
    }

    private val runMutex = Mutex()
    private val _state = MutableStateFlow(StructuredMigrationState())
    val state: StateFlow<StructuredMigrationState> = _state

    suspend fun migrate(): StructuredMigrationState = withContext(ioDispatcher) {
        runMutex.withLock {
            val candidates = discoverCandidates()
            val activeKeys = candidates.map { it.key }.toSet()
            for (staleKey in stateStore.keys()) {
                if (staleKey !in activeKeys) stateStore.remove(staleKey)
            }

            val failedSpeed = ArrayList<String>()
            val failedVisits = ArrayList<String>()
            val failedSnapshots = ArrayList<String>()
            val toProcess = ArrayList<Candidate>()

            fun recordFailed(c: Candidate) {
                when (c.category) {
                    Category.SPEED -> failedSpeed.add(c.displayName)
                    Category.VISITS -> failedVisits.add(c.displayName)
                    Category.SNAPSHOTS -> failedSnapshots.add(c.displayName)
                }
            }

            for (c in candidates) {
                val prev = stateStore.get(c.key)
                when {
                    prev != null && prev.status == FileMigrationStatus.COMPLETED && prev.fingerprint == c.fingerprint -> {
                        cleanupSource(c)
                    }

                    prev != null && prev.status == FileMigrationStatus.FAILED && prev.fingerprint == c.fingerprint -> {
                        recordFailed(c)
                    }

                    else -> toProcess.add(c)
                }
            }

            if (toProcess.isNotEmpty()) {
                _state.value = StructuredMigrationState(
                    running = true,
                    completed = 0,
                    total = toProcess.size,
                    failedSpeed = failedSpeed.toList(),
                    failedVisits = failedVisits.toList(),
                    failedSnapshots = failedSnapshots.toList(),
                )
                toProcess.forEachIndexed { idx, candidate ->
                    val ok = migrateOne(candidate)
                    if (ok) {
                        cleanupSource(candidate)
                        stateStore.put(
                            candidate.key,
                            FileMigrationRecord(FileMigrationStatus.COMPLETED, candidate.fingerprint),
                        )
                    } else {
                        stateStore.put(
                            candidate.key,
                            FileMigrationRecord(FileMigrationStatus.FAILED, candidate.fingerprint),
                        )
                        recordFailed(candidate)
                    }
                    _state.value = StructuredMigrationState(
                        running = true,
                        completed = idx + 1,
                        total = toProcess.size,
                        failedSpeed = failedSpeed.toList(),
                        failedVisits = failedVisits.toList(),
                        failedSnapshots = failedSnapshots.toList(),
                    )
                }
            }

            // Catalogue any standalone PNGs that have no JSON sidecar (and no failed sidecar waiting).
            catalogueUncataloguedPngs()

            val done = StructuredMigrationState(
                running = false,
                completed = toProcess.size,
                total = toProcess.size,
                failedSpeed = failedSpeed.toList(),
                failedVisits = failedVisits.toList(),
                failedSnapshots = failedSnapshots.toList(),
            )
            _state.value = done
            done
        }
    }

    private fun discoverCandidates(): List<Candidate> {
        val out = ArrayList<Candidate>()

        val rawSpeedPrefs = speedPrefs.readRaw()
        if (rawSpeedPrefs != null) {
            out.add(
                Candidate.SpeedPrefs(
                    key = "speed:prefs",
                    displayName = "settings:${SettingsStore.LEGACY_SPEED_RESULTS_KEY}",
                    fingerprint = "prefs:${rawSpeedPrefs.length}:${rawSpeedPrefs.hashCode()}",
                    raw = rawSpeedPrefs,
                ),
            )
        }

        val speedCsv = File(logsDir, "speed.csv")
        if (speedCsv.isFile) {
            out.add(
                Candidate.SpeedCsv(
                    key = "speed:csv",
                    displayName = "logs/${speedCsv.name}",
                    fingerprint = fileFingerprint(speedCsv),
                    file = speedCsv,
                ),
            )
        }

        if (visitsDir.isDirectory) {
            visitsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.forEach { f ->
                    out.add(
                        Candidate.VisitsJson(
                            key = "visits:${f.name.lowercase(Locale.US)}",
                            displayName = "visits/${f.name}",
                            fingerprint = fileFingerprint(f),
                            file = f,
                        ),
                    )
                }
        }

        if (snapshotsDir.isDirectory) {
            snapshotsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.forEach { f ->
                    out.add(
                        Candidate.SnapshotSidecar(
                            key = "snapshot:${f.name.lowercase(Locale.US)}",
                            displayName = "snapshots/${f.name}",
                            fingerprint = fileFingerprint(f),
                            file = f,
                        ),
                    )
                }
        }

        return out
    }

    private fun migrateOne(candidate: Candidate): Boolean = when (candidate) {
        is Candidate.SpeedPrefs -> migrateSpeedPrefs(candidate.raw)
        is Candidate.SpeedCsv -> migrateSpeedCsv(candidate.file)
        is Candidate.VisitsJson -> migrateVisitsFile(candidate.file)
        is Candidate.SnapshotSidecar -> migrateSnapshotSidecar(candidate.file)
    }

    private fun migrateSpeedPrefs(raw: String): Boolean = runCatching {
        val parsed = StructuredDataCodecs.parseSpeedJsonArray(raw)
        if (!parsed.verified) return false
        val distinct = parsed.results.distinctBy { it.t }
        if (distinct.isEmpty()) return true
        db.insertSpeedTests(distinct)
        verifySpeedTimestampsPresent(distinct.map { it.t })
    }.getOrDefault(false)

    private fun migrateSpeedCsv(file: File): Boolean = runCatching {
        val parsed = file.bufferedReader(Charsets.UTF_8).use { StructuredDataCodecs.parseSpeedCsv(it, tz) }
        if (!parsed.verified) return false
        val distinct = parsed.results.distinctBy { it.t }
        if (distinct.isEmpty()) return true
        db.insertSpeedTests(distinct)
        verifySpeedTimestampsPresent(distinct.map { it.t })
    }.getOrDefault(false)

    private fun verifySpeedTimestampsPresent(expectedTs: List<Long>): Boolean {
        val storedTs = db.listSpeedTests().mapTo(HashSet()) { it.t }
        return expectedTs.count { it in storedTs } == expectedTs.size
    }

    private fun migrateVisitsFile(file: File): Boolean = runCatching {
        val parsed = StructuredDataCodecs.parseLegacyVisitsJson(file.readText(Charsets.UTF_8))
        if (parsed.cells.isEmpty() && parsed.sites.isEmpty()) return true
        db.mergeVisitedData(parsed.cells, parsed.sites)
        val storedCells = db.listVisitedCells().mapTo(HashSet()) { it.key }
        val storedSites = db.listVisitedSites().mapTo(HashSet()) { it.key }
        parsed.cells.count { it.key in storedCells } == parsed.cells.size &&
            parsed.sites.count { it.key in storedSites } == parsed.sites.size
    }.getOrDefault(false)

    private fun migrateSnapshotSidecar(file: File): Boolean = runCatching {
        val pngName = "${file.nameWithoutExtension}.png"
        val filePath = "snapshots/$pngName"
        val record = StructuredDataCodecs.parseLegacySnapshotSidecar(
            raw = file.readText(Charsets.UTF_8),
            filePath = filePath,
            fallbackName = pngName,
        )
        db.insertSnapshotIfAbsent(record)
        val stored = db.getSnapshotByPath(filePath)
        stored != null && stored.filePath == filePath && stored.t == record.t
    }.getOrDefault(false)

    private fun catalogueUncataloguedPngs() {
        if (!snapshotsDir.isDirectory) return
        val pngs = snapshotsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".png", ignoreCase = true) }
            ?.sortedBy { it.name }
            .orEmpty()
        for (png in pngs) {
            val sidecar = File(snapshotsDir, "${png.nameWithoutExtension}.json")
            // If a corrupt sidecar is still sitting beside this PNG, do not shadow it with a stub row.
            if (sidecar.isFile) continue
            val path = "snapshots/${png.name}"
            if (db.getSnapshotByPath(path) != null) continue
            val t = StructuredDataCodecs.timestampFromSnapshotName(png.name, png.lastModified(), tz)
            db.insertSnapshotIfAbsent(
                SnapshotRecord(
                    t = t,
                    filePath = path,
                    servingSummary = png.name,
                ),
            )
        }
    }

    private fun cleanupSource(candidate: Candidate) {
        when (candidate) {
            is Candidate.SpeedPrefs -> speedPrefs.clear()
            is Candidate.SpeedCsv -> candidate.file.delete()
            is Candidate.VisitsJson -> candidate.file.delete()
            is Candidate.SnapshotSidecar -> candidate.file.delete()
        }
    }

    private fun fileFingerprint(f: File): String = "${f.name}:${f.length()}:${f.lastModified()}"

    companion object {
        const val STATE_PREFS_NAME = "structured_data_migration"
    }
}
