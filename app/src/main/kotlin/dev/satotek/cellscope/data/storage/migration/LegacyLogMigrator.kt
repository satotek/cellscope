package dev.satotek.cellscope.data.storage.migration

import android.content.Context
import androidx.core.content.edit
import dev.satotek.cellscope.data.storage.LogFileParser
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SessionKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.TimeZone

/** Live status of the startup legacy-log migration, observed by the Logs pane. */
data class MigrationState(
    val running: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val failedFiles: List<String> = emptyList(),
)

enum class FileMigrationStatus { COMPLETED, FAILED }

data class FileMigrationRecord(
    val status: FileMigrationStatus,
    val fingerprint: String,
)

/** Per-file migration ledger kept Android-free so [LegacyLogMigrator] can run in JVM tests. */
interface MigrationStateStore {
    fun get(key: String): FileMigrationRecord?
    fun put(key: String, record: FileMigrationRecord)
    fun remove(key: String)
    fun keys(): Set<String>
}

class PrefsMigrationStateStore(
    context: Context,
    prefsName: String = PREFS_NAME,
) : MigrationStateStore {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun get(key: String): FileMigrationRecord? {
        val raw = prefs.getString(key, null) ?: return null
        val sep = raw.indexOf('|')
        if (sep <= 0) return null
        val status = runCatching { FileMigrationStatus.valueOf(raw.substring(0, sep)) }.getOrNull() ?: return null
        return FileMigrationRecord(status, raw.substring(sep + 1))
    }

    override fun put(key: String, record: FileMigrationRecord) {
        prefs.edit { putString(key, "${record.status.name}|${record.fingerprint}") }
    }

    override fun remove(key: String) {
        prefs.edit { remove(key) }
    }

    override fun keys(): Set<String> = prefs.all.keys.toSet()

    companion object {
        private const val PREFS_NAME = "legacy_log_migration"
    }
}

/** Result of importing one or more user-picked CSV/JSONL files from the Logs screen. */
data class LogImportSummary(
    val imported: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
)

/**
 * One-time startup migrator for legacy `.jsonl` and `.csv` files under `logs/` created by the
 * pre-SQLite recorder. Prefers `.jsonl` when paired with a matching `.csv` (JSONL carries
 * neighbour observations), verifies the inserted sample count before deleting the originals, and
 * skips unchanged failed files on later launches while surfacing them in [state].
 */
class LegacyLogMigrator(
    private val logsDir: File,
    private val repository: MeasurementRepository,
    private val stateStore: MigrationStateStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val tz: TimeZone = TimeZone.getDefault(),
) {
    private data class Candidate(
        val key: String,
        val source: File,
        val filesToDelete: List<File>,
        val displayName: String,
        val fingerprint: String,
    )

    private val runMutex = Mutex()
    private val _state = MutableStateFlow(MigrationState())
    val state: StateFlow<MigrationState> = _state

    /**
     * Scans [logsDir] and imports any unmigrated legacy log files into [repository]. Safe to invoke
     * on every startup: completed files are gone, and unchanged failed files are skipped without
     * re-parsing while remaining listed in [MigrationState.failedFiles].
     */
    suspend fun migrate(): MigrationState = withContext(ioDispatcher) {
        runMutex.withLock {
            val candidates = discoverCandidates(logsDir)
            val activeKeys = candidates.map { it.key }.toSet()
            for (staleKey in stateStore.keys()) {
                if (staleKey !in activeKeys) stateStore.remove(staleKey)
            }

            val retainedFailed = ArrayList<String>()
            val toProcess = ArrayList<Candidate>()
            for (c in candidates) {
                val prev = stateStore.get(c.key)
                when {
                    prev != null && prev.status == FileMigrationStatus.COMPLETED && prev.fingerprint == c.fingerprint -> {
                        // Already verified and imported; attempt cleanup if files still remain.
                        c.filesToDelete.forEach { it.delete() }
                    }

                    prev != null && prev.status == FileMigrationStatus.FAILED && prev.fingerprint == c.fingerprint -> {
                        // Unchanged failing file: skip re-parsing on later launches but keep the notice visible.
                        retainedFailed.add(c.displayName)
                    }

                    else -> toProcess.add(c)
                }
            }

            if (toProcess.isEmpty()) {
                val idle = MigrationState(
                    running = false,
                    completed = 0,
                    total = 0,
                    failedFiles = retainedFailed,
                )
                _state.value = idle
                return@withLock idle
            }

            val failed = ArrayList<String>(retainedFailed)
            _state.value = MigrationState(
                running = true,
                completed = 0,
                total = toProcess.size,
                failedFiles = failed.toList(),
            )

            toProcess.forEachIndexed { idx, candidate ->
                val ok = importCandidate(candidate)
                if (ok) {
                    candidate.filesToDelete.forEach { it.delete() }
                    stateStore.put(candidate.key, FileMigrationRecord(FileMigrationStatus.COMPLETED, candidate.fingerprint))
                } else {
                    stateStore.put(candidate.key, FileMigrationRecord(FileMigrationStatus.FAILED, candidate.fingerprint))
                    failed.add(candidate.displayName)
                }
                _state.value = MigrationState(
                    running = true,
                    completed = idx + 1,
                    total = toProcess.size,
                    failedFiles = failed.toList(),
                )
            }

            val done = MigrationState(
                running = false,
                completed = toProcess.size,
                total = toProcess.size,
                failedFiles = failed.toList(),
            )
            _state.value = done
            done
        }
    }

    /**
     * Imports user-selected `.csv` / `.jsonl` streams directly into DB sessions without saving
     * legacy files on disk. When both `.csv` and `.jsonl` share a filename stem in the same pick,
     * prefers the `.jsonl`.
     */
    suspend fun importStreams(
        items: List<Pair<String, () -> InputStream?>>,
    ): LogImportSummary = withContext(ioDispatcher) {
        if (items.isEmpty()) return@withContext LogImportSummary()
        val accepted = items.filter { (name, _) ->
            name.endsWith(".jsonl", ignoreCase = true) || name.endsWith(".csv", ignoreCase = true)
        }
        val grouped = LinkedHashMap<String, MutableList<Pair<String, () -> InputStream?>>>()
        for (item in accepted) {
            val stem = item.first.substringBeforeLast('.').lowercase(Locale.US)
            grouped.getOrPut(stem) { ArrayList() }.add(item)
        }

        var imported = 0
        var skipped = 0
        var failed = 0
        for ((_, group) in grouped) {
            val chosen = group.firstOrNull { it.first.endsWith(".jsonl", ignoreCase = true) } ?: group.first()
            val (name, open) = chosen
            val result = runCatching {
                val stream = open() ?: error("Could not open stream for $name")
                val parsed = stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    if (name.endsWith(".jsonl", ignoreCase = true)) {
                        LogFileParser.parseJsonl(reader)
                    } else {
                        LogFileParser.parseCsv(reader, tz)
                    }
                }
                if (!parsed.verified) error("Malformed or empty log: $name")
                val startT = parsed.samples.minOf { it.t }
                val sessionName = LogFileParser.sessionNameFromFileName(name, startT, tz)
                repository.importVerifiedSession(
                    samples = parsed.samples,
                    expectedCount = parsed.dataLines,
                    name = sessionName,
                    kind = SessionKind.RECORD,
                )
            }
            val _ = result.fold(
                onSuccess = { if (it.alreadyPresent) skipped++ else imported++ },
                onFailure = { failed++ },
            )
        }
        LogImportSummary(imported = imported, skipped = skipped, failed = failed)
    }

    private suspend fun importCandidate(candidate: Candidate): Boolean {
        val parsed = runCatching { LogFileParser.parseFile(candidate.source, tz) }.getOrNull() ?: return false
        if (!parsed.verified) return false
        val startT = parsed.samples.minOf { it.t }
        val name = LogFileParser.sessionNameFromFileName(candidate.source.name, startT, tz)
        return runCatching {
            repository.importVerifiedSession(
                samples = parsed.samples,
                expectedCount = parsed.dataLines,
                name = name,
                kind = SessionKind.RECORD,
            )
        }.isSuccess
    }

    private fun discoverCandidates(dir: File): List<Candidate> {
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val jsonls = HashMap<String, File>()
        val csvs = HashMap<String, File>()
        for (f in files) {
            val lower = f.name.lowercase(Locale.US)
            // Older builds dropped speed-test exports in logs/; never treat them as signal logs.
            if (lower == "speed.csv") continue
            when {
                lower.endsWith(".jsonl") -> jsonls[f.nameWithoutExtension.lowercase(Locale.US)] = f
                lower.endsWith(".csv") -> csvs[f.nameWithoutExtension.lowercase(Locale.US)] = f
            }
        }

        val stems = (jsonls.keys + csvs.keys).sorted()
        val out = ArrayList<Candidate>(stems.size)
        for (stem in stems) {
            val jsonl = jsonls[stem]
            val csv = csvs[stem]
            val source = jsonl ?: csv ?: continue
            val all = listOfNotNull(jsonl, csv).sortedBy { it.name }
            val fp = all.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
            out.add(
                Candidate(
                    key = stem,
                    source = source,
                    filesToDelete = all,
                    displayName = source.name,
                    fingerprint = fp,
                ),
            )
        }
        return out
    }
}
