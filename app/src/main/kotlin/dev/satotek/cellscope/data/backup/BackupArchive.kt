package dev.satotek.cellscope.data.backup

import android.annotation.SuppressLint
import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.satotek.cellscope.data.settings.SettingsStore
import dev.satotek.cellscope.data.snapshot.SnapshotWriter
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.storage.LogFileParser
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.PortableSnapshotRecord
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.StructuredDataCodecs
import dev.satotek.cellscope.data.storage.escapeJson
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Controls which SQLite measurement data is included when exporting a backup archive. */
enum class MeasurementBackupMode {
    NONE,
    SESSIONS_ONLY,
    ALL,
}

/**
 * Whole-app archive: measurements, speed tests, visited cells/sites, snapshot catalogue (all
 * schema-independent JSON/JSONL, never raw SQLite files), snapshot PNGs, and settings in one .zip
 * that the user stores wherever they like (SAF). This is the only copy that survives an uninstall
 * or a signing-key change — getExternalFilesDir() is wiped together with the app, and
 * android:allowBackup="false" means the platform will not restore it either.
 *
 * Layout (format 3):
 *   manifest.json                    app/format(=3)/version/timestamp/counts
 *   settings.json                    typed dump of the "settings" SharedPreferences
 *   snapshots/cellscope-*.png        PNG snapshot images only (no per-image .json sidecars)
 *   snapshots/catalogue.jsonl        snapshot metadata rows from `snapshots`
 *   speed_tests.jsonl                speed-test rows from `speed_tests`
 *   visits/cells.jsonl               visited cells from `visited_cells`
 *   visits/sites.jsonl               estimated site aggregates from `visited_sites`
 *   visits/days.jsonl                days each cell was used, from `cell_days`
 *   visits/labels.jsonl              the user's names and notes for sites, from `site_labels`
 *   measurements/sessions.json       session metadata array (when mode != NONE)
 *   measurements/session-XXXX.jsonl  per-session JSONL sample stream
 *   measurements/unprotected.jsonl   non-session JSONL sample stream (when mode == ALL)
 *
 * Format-1 and format-2 archives (legacy `visits/` JSON, `snapshots/` JSON sidecars,
 * `logs/speed.csv`, legacy `logs/` CSV/JSONL, and `speed_results` inside `settings.json`) remain
 * restorable and import directly into the SQLite tables with deduplication.
 */
object BackupArchive {
    const val MIME = "application/zip"
    private const val PREFS = "settings"
    const val FORMAT_VERSION = 3

    private const val MEASUREMENTS_DIR = "measurements"
    private const val SESSIONS_META_PATH = "$MEASUREMENTS_DIR/sessions.json"
    private const val UNPROTECTED_FILE = "unprotected.jsonl"
    private const val SPEED_TESTS_PATH = "speed_tests.jsonl"
    private const val VISITS_DIR = "visits"
    private const val VISITS_CELLS_PATH = "$VISITS_DIR/cells.jsonl"
    private const val VISITS_SITES_PATH = "$VISITS_DIR/sites.jsonl"
    private const val VISITS_DAYS_PATH = "$VISITS_DIR/days.jsonl"
    private const val VISITS_LABELS_PATH = "$VISITS_DIR/labels.jsonl"
    private const val SNAPSHOTS_DIR = SnapshotWriter.DIR_NAME
    private const val SNAPSHOTS_CATALOGUE_PATH = "$SNAPSHOTS_DIR/catalogue.jsonl"
    private const val RESTORE_BATCH_SIZE = 500

    private val LEGACY_LOG_EXTS = setOf("csv", "jsonl")

    data class Counts(
        val sessions: Int = 0,
        val samples: Int = 0,
        val snapshots: Int = 0,
        val settings: Boolean = false,
        val skipped: Int = 0,
        val visits: Int = 0,
        val sites: Int = 0,
        val speedTests: Int = 0,
    ) {
        val empty
            get() = sessions == 0 && samples == 0 && snapshots == 0 &&
                visits == 0 && sites == 0 && speedTests == 0 && !settings
    }

    internal data class MeasurementRestoreResult(
        val sessions: Int = 0,
        val samples: Int = 0,
        val skipped: Int = 0,
    )

    private data class WriteOutcome(val actualName: String, val status: Written)
    private enum class Written { NEW, DUPLICATE }

    fun suggestedName(): String =
        "cellscope-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip"

    // ---- export ---------------------------------------------------------------------------

    suspend fun export(
        context: Context,
        out: OutputStream,
        db: MeasurementDb,
        repository: MeasurementRepository,
        measurementMode: MeasurementBackupMode = MeasurementBackupMode.SESSIONS_ONLY,
    ): Counts {
        val snapshotsDir = File(context.getExternalFilesDir(null), SNAPSHOTS_DIR)
        ZipOutputStream(out.buffered()).use { zip ->
            val counts = exportArchiveEntries(
                zip = zip,
                db = db,
                repository = repository,
                snapshotsDir = snapshotsDir,
                measurementMode = measurementMode,
            ).copy(settings = true)
            zip.entry("settings.json", settingsJson(context).toString(2))
            zip.entry("manifest.json", manifest(context, counts, measurementMode).toString(2))
            return counts
        }
    }

    /** Pure-JVM entry point used by unit tests to verify format 3 backup export. */
    internal suspend fun exportArchiveZip(
        out: OutputStream,
        db: MeasurementDb,
        repository: MeasurementRepository,
        snapshotsDir: File,
        mode: MeasurementBackupMode,
    ): Counts {
        ZipOutputStream(out.buffered()).use { zip ->
            val counts = exportArchiveEntries(zip, db, repository, snapshotsDir, mode)
            zip.entry("manifest.json", jvmManifest(counts, mode))
            return counts
        }
    }

    /** Pure-JVM entry point retained for measurement-focused backup unit tests. */
    internal suspend fun exportMeasurementsZip(
        out: OutputStream,
        repository: MeasurementRepository,
        mode: MeasurementBackupMode,
    ): Counts {
        ZipOutputStream(out.buffered()).use { zip ->
            val (sessions, samples) = exportMeasurements(zip, repository, mode)
            return Counts(sessions = sessions, samples = samples)
        }
    }

    private suspend fun exportArchiveEntries(
        zip: ZipOutputStream,
        db: MeasurementDb,
        repository: MeasurementRepository,
        snapshotsDir: File,
        measurementMode: MeasurementBackupMode,
    ): Counts {
        var pngCount = 0
        if (snapshotsDir.isDirectory) {
            snapshotsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".png", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.forEach { f ->
                    zip.putNextEntry(ZipEntry("$SNAPSHOTS_DIR/${f.name}").apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    pngCount++
                }
        }

        val sessionsById = db.listSessions().associateBy { it.id }
        val snapshotRows = db.listSnapshots().sortedWith(compareBy<SnapshotRecord> { it.t }.thenBy { it.id })
        if (snapshotRows.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(SNAPSHOTS_CATALOGUE_PATH))
            val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
            for (row in snapshotRows) {
                val sess = row.sessionId?.let { sessionsById[it] }
                val portable = PortableSnapshotRecord(
                    record = row,
                    sessionStartT = sess?.startT,
                    sessionEndT = sess?.endT,
                    sessionKind = sess?.kind,
                    sessionSubId = sess?.subId,
                )
                writer.write(StructuredDataCodecs.encodePortableSnapshotJson(portable))
                writer.write('\n'.code)
            }
            writer.flush()
            zip.closeEntry()
        }

        val speedRows = db.listSpeedTests().sortedBy { it.t }
        if (speedRows.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(SPEED_TESTS_PATH))
            val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
            for (r in speedRows) {
                writer.write(StructuredDataCodecs.encodeSpeedJson(r))
                writer.write('\n'.code)
            }
            writer.flush()
            zip.closeEntry()
        }

        val visitedCells = db.listVisitedCells().sortedBy { it.key }
        if (visitedCells.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(VISITS_CELLS_PATH))
            val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
            for (c in visitedCells) {
                writer.write(StructuredDataCodecs.encodeVisitedCellJson(c))
                writer.write('\n'.code)
            }
            writer.flush()
            zip.closeEntry()
        }

        val visitedSites = db.listVisitedSites().sortedBy { it.key }
        if (visitedSites.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(VISITS_SITES_PATH))
            val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
            for (s in visitedSites) {
                writer.write(StructuredDataCodecs.encodeVisitedSiteJson(s))
                writer.write('\n'.code)
            }
            writer.flush()
            zip.closeEntry()
        }

        writeLines(zip, VISITS_DAYS_PATH, db.listCellDays().sortedWith(compareBy({ it.cellKey }, { it.day })), StructuredDataCodecs::encodeCellDayJson)
        writeLines(zip, VISITS_LABELS_PATH, db.listSiteLabels().sortedBy { it.siteKey }, StructuredDataCodecs::encodeSiteLabelJson)

        val (sessions, unprotectedSamples) = exportMeasurements(zip, repository, measurementMode)
        return Counts(
            sessions = sessions,
            samples = unprotectedSamples,
            snapshots = maxOf(pngCount, snapshotRows.size),
            visits = visitedCells.size,
            sites = visitedSites.size,
            speedTests = speedRows.size,
        )
    }

    private fun <T> writeLines(zip: ZipOutputStream, entry: String, rows: List<T>, encode: (T) -> String) {
        if (rows.isEmpty()) return
        zip.putNextEntry(ZipEntry(entry))
        val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
        for (r in rows) {
            writer.write(encode(r))
            writer.write('\n'.code)
        }
        writer.flush()
        zip.closeEntry()
    }

    /** The readable lines of [file]; a damaged one is left out rather than failing the restore. */
    private fun <T : Any> readLines(file: File?, parse: (JsonObject) -> T): List<T> {
        if (file == null || !file.isFile) return emptyList()
        return file.useLines(Charsets.UTF_8) { lines ->
            lines.filter { it.isNotBlank() }
                .mapNotNull { line -> runCatching { parse(JsonParser.parseString(line).asJsonObject) }.getOrNull() }
                .toList()
        }
    }

    internal suspend fun exportMeasurements(
        zip: ZipOutputStream,
        repository: MeasurementRepository,
        mode: MeasurementBackupMode,
    ): Pair<Int, Int> {
        if (mode == MeasurementBackupMode.NONE) return 0 to 0

        val metaJson = StringBuilder("[\n")
        var sessionIndex = 0
        var unprotectedEntryOpen = false
        var unprotectedWriter: BufferedWriter? = null
        var unprotectedCount = 0

        repository.exportForBackup(
            includeUnprotected = mode == MeasurementBackupMode.ALL,
            onSession = { session, rows ->
                sessionIndex++
                val fileName = String.format(Locale.US, "session-%04d.jsonl", sessionIndex)
                val entryPath = "$MEASUREMENTS_DIR/$fileName"
                zip.putNextEntry(ZipEntry(entryPath))
                val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
                SessionExporter.writeBackupJsonl(writer, rows)
                writer.flush()
                zip.closeEntry()

                if (sessionIndex > 1) metaJson.append(",\n")
                metaJson.append("  {")
                metaJson.append("\"file\":\"").append(escapeJson(entryPath)).append('"')
                metaJson.append(",\"start_t\":").append(session.startT)
                session.endT?.let { metaJson.append(",\"end_t\":").append(it) }
                metaJson.append(",\"kind\":\"").append(escapeJson(session.kind.dbValue)).append('"')
                metaJson.append(",\"name\":\"").append(escapeJson(session.name)).append('"')
                session.subId?.let { metaJson.append(",\"sub_id\":").append(it) }
                metaJson.append('}')
            },
            onUnprotectedBatch = { batch ->
                if (batch.isEmpty()) return@exportForBackup
                if (!unprotectedEntryOpen) {
                    zip.putNextEntry(ZipEntry("$MEASUREMENTS_DIR/$UNPROTECTED_FILE"))
                    unprotectedWriter = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
                    unprotectedEntryOpen = true
                }
                SessionExporter.writeBackupJsonl(unprotectedWriter!!, batch)
                unprotectedCount += batch.size
            },
        )
        if (unprotectedEntryOpen) {
            unprotectedWriter?.flush()
            zip.closeEntry()
        }
        metaJson.append("\n]\n")
        zip.entry(SESSIONS_META_PATH, metaJson.toString())
        return sessionIndex to unprotectedCount
    }

    private fun ZipOutputStream.entry(name: String, body: String) {
        putNextEntry(ZipEntry(name))
        write(body.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    /** SharedPreferences are untyped on the way out, so each value carries its type tag. */
    private fun settingsJson(context: Context): JSONObject {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val o = JSONObject()
        p.all.forEach { (k, v) ->
            // Speed tests now live in speed_tests.jsonl; omit any leftover legacy key.
            if (k == SettingsStore.LEGACY_SPEED_RESULTS_KEY) return@forEach
            val t = when (v) {
                is String -> "s"
                is Boolean -> "b"
                is Int -> "i"
                is Long -> "l"
                is Float -> "f"
                else -> return@forEach // string sets are not used here
            }
            o.put(k, JSONObject().put("t", t).put("v", v))
        }
        return o
    }

    private fun manifest(context: Context, c: Counts, mode: MeasurementBackupMode): JSONObject {
        val pi = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        return JSONObject()
            .put("app", context.packageName)
            .put("format", FORMAT_VERSION)
            .put("versionName", pi?.versionName ?: "")
            .put("versionCode", pi?.longVersionCode ?: 0L)
            .put("created", System.currentTimeMillis())
            .put("sessions", c.sessions)
            .put("samples", c.samples)
            .put("measurementMode", mode.name.lowercase(Locale.US))
            .put("snapshots", c.snapshots)
            .put("visits", c.visits)
            .put("sites", c.sites)
            .put("speedTests", c.speedTests)
            .put("secrets", false)
    }

    private fun jvmManifest(c: Counts, mode: MeasurementBackupMode): String = buildString {
        append('{')
        append("\"format\":").append(FORMAT_VERSION)
        append(",\"sessions\":").append(c.sessions)
        append(",\"samples\":").append(c.samples)
        append(",\"measurementMode\":\"").append(mode.name.lowercase(Locale.US)).append('"')
        append(",\"snapshots\":").append(c.snapshots)
        append(",\"visits\":").append(c.visits)
        append(",\"sites\":").append(c.sites)
        append(",\"speedTests\":").append(c.speedTests)
        append(",\"secrets\":false")
        append('}')
    }

    // ---- import ---------------------------------------------------------------------------

    /**
     * Merges a format 1, 2, or 3 archive back in. Already-present sessions, samples, speed tests,
     * visited cells/sites, and snapshots are skipped/merged so re-importing the same archive is
     * idempotent.
     */
    suspend fun import(
        context: Context,
        input: InputStream,
        restoreSettings: Boolean,
        db: MeasurementDb,
        repository: MeasurementRepository,
    ): Counts {
        val snapshotsDir = File(context.getExternalFilesDir(null), SNAPSHOTS_DIR)
        return importInternal(
            input = input,
            spoolRoot = context.cacheDir,
            snapshotsDir = snapshotsDir,
            db = db,
            repository = repository,
            applySettingsJson = if (restoreSettings) {
                { raw ->
                    applySettings(context, JSONObject(raw))
                }
            } else {
                null
            },
        )
    }

    /** Pure-JVM entry point used by unit tests to verify format 1/2/3 archive restore. */
    internal suspend fun importArchiveZip(
        input: InputStream,
        spoolRoot: File,
        snapshotsDir: File,
        db: MeasurementDb,
        repository: MeasurementRepository,
        tz: TimeZone = TimeZone.getDefault(),
    ): Counts = importInternal(
        input = input,
        spoolRoot = spoolRoot,
        snapshotsDir = snapshotsDir,
        db = db,
        repository = repository,
        applySettingsJson = null,
        tz = tz,
    )

    /** Pure-JVM entry point retained for measurement-focused backup unit tests. */
    internal suspend fun importMeasurementsZip(
        input: InputStream,
        spoolRoot: File,
        repository: MeasurementRepository,
        tz: TimeZone = TimeZone.getDefault(),
    ): Counts {
        val spoolDir = File(spoolRoot, "restore-${System.nanoTime()}").apply { mkdirs() }
        val measurementsDir = File(spoolDir, MEASUREMENTS_DIR)
        val legacyLogsDir = File(spoolDir, "logs")
        var sessionsMetaJson: String? = null
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    val path = e.name.replace('\\', '/')
                    val dir = path.substringBeforeLast('/', "")
                    val name = path.substringAfterLast('/')
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    when {
                        path == SESSIONS_META_PATH -> sessionsMetaJson = zip.readBytes().decodeToString()
                        dir == MEASUREMENTS_DIR && ext == "jsonl" && name.isNotEmpty() -> spoolEntry(measurementsDir, name, zip)
                        dir == "logs" && ext in LEGACY_LOG_EXTS && name.isNotEmpty() -> spoolEntry(legacyLogsDir, name, zip)
                    }
                    zip.closeEntry()
                }
            }
            val restored = restoreSpoolMeasurements(measurementsDir, legacyLogsDir, sessionsMetaJson, repository, tz)
            return Counts(
                sessions = restored.sessions,
                samples = restored.samples,
                skipped = restored.skipped,
            )
        } finally {
            spoolDir.deleteRecursively()
        }
    }

    private suspend fun importInternal(
        input: InputStream,
        spoolRoot: File,
        snapshotsDir: File,
        db: MeasurementDb,
        repository: MeasurementRepository,
        applySettingsJson: ((String) -> Boolean)?,
        tz: TimeZone = TimeZone.getDefault(),
    ): Counts {
        var settings = false
        val spoolDir = File(spoolRoot, "backup-restore-${System.nanoTime()}").apply { mkdirs() }
        val measurementsDir = File(spoolDir, MEASUREMENTS_DIR)
        val legacyLogsDir = File(spoolDir, "logs")
        val legacySpeedDir = File(spoolDir, "legacy_speed")
        val legacyVisitsDir = File(spoolDir, "visits_legacy")
        val legacySnapshotsDir = File(spoolDir, "snapshots_legacy")
        var sessionsMetaJson: String? = null
        var speedTestsFile: File? = null
        var visitsCellsFile: File? = null
        var visitsSitesFile: File? = null
        var visitsDaysFile: File? = null
        var visitsLabelsFile: File? = null
        var snapshotsCatalogueFile: File? = null
        var legacySpeedPrefsRaw: String? = null

        val pngNameMap = LinkedHashMap<String, String>()
        val writtenNewPngNames = LinkedHashSet<String>()
        val duplicatePngNames = LinkedHashSet<String>()

        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e: ZipEntry = zip.nextEntry ?: break
                    if (e.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    val path = e.name.replace('\\', '/')
                    val dir = path.substringBeforeLast('/', "")
                    // Only the base name is ever used, so "../" in an entry cannot escape (Zip Slip).
                    val name = path.substringAfterLast('/')
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    when {
                        path == "settings.json" -> {
                            val raw = zip.readBytes().decodeToString()
                            legacySpeedPrefsRaw = extractLegacySpeedResultsFromSettings(raw)
                            if (applySettingsJson != null) {
                                settings = applySettingsJson(raw)
                            }
                        }

                        path == SESSIONS_META_PATH -> {
                            sessionsMetaJson = zip.readBytes().decodeToString()
                        }

                        dir == MEASUREMENTS_DIR && ext == "jsonl" && name.isNotEmpty() -> {
                            spoolEntry(measurementsDir, name, zip)
                        }

                        path == SPEED_TESTS_PATH -> {
                            speedTestsFile = spoolEntry(spoolDir, "speed_tests.jsonl", zip)
                        }

                        path == VISITS_CELLS_PATH -> {
                            visitsCellsFile = spoolEntry(File(spoolDir, "visits_v3"), "cells.jsonl", zip)
                        }

                        path == VISITS_SITES_PATH -> {
                            visitsSitesFile = spoolEntry(File(spoolDir, "visits_v3"), "sites.jsonl", zip)
                        }

                        path == VISITS_DAYS_PATH -> {
                            visitsDaysFile = spoolEntry(File(spoolDir, "visits_v3"), "days.jsonl", zip)
                        }

                        path == VISITS_LABELS_PATH -> {
                            visitsLabelsFile = spoolEntry(File(spoolDir, "visits_v3"), "labels.jsonl", zip)
                        }

                        path == SNAPSHOTS_CATALOGUE_PATH -> {
                            snapshotsCatalogueFile = spoolEntry(File(spoolDir, "snapshots_v3"), "catalogue.jsonl", zip)
                        }

                        dir == "logs" && name.equals("speed.csv", ignoreCase = true) -> {
                            spoolEntry(legacySpeedDir, "speed.csv", zip)
                        }

                        dir == "logs" && ext in LEGACY_LOG_EXTS && name.isNotEmpty() -> {
                            spoolEntry(legacyLogsDir, name, zip)
                        }

                        dir == VISITS_DIR && ext == "json" && name.isNotEmpty() -> {
                            spoolEntry(legacyVisitsDir, name, zip)
                        }

                        dir == SNAPSHOTS_DIR && ext == "json" && name.isNotEmpty() -> {
                            spoolEntry(legacySnapshotsDir, name, zip)
                        }

                        dir == SNAPSHOTS_DIR && ext == "png" && name.isNotEmpty() -> {
                            val outcome = writeFileDedup(snapshotsDir, name, zip.readBytes())
                            pngNameMap[name] = outcome.actualName
                            if (outcome.status == Written.NEW) {
                                writtenNewPngNames.add(outcome.actualName)
                            } else {
                                duplicatePngNames.add(outcome.actualName)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }

            // 1. Measurements and sessions first so snapshot session references can resolve.
            val restoredMeas = restoreSpoolMeasurements(
                measurementsDir = measurementsDir,
                legacyLogsDir = legacyLogsDir,
                sessionsMetaJson = sessionsMetaJson,
                repository = repository,
                tz = tz,
            )

            // 2. Speed tests (format 3 JSONL + format 1/2 settings.json & logs/speed.csv).
            val (speedImported, speedSkipped) = restoreSpeedTests(
                speedJsonlFile = speedTestsFile,
                legacySpeedCsv = File(legacySpeedDir, "speed.csv").takeIf { it.isFile },
                legacySpeedPrefsRaw = legacySpeedPrefsRaw,
                db = db,
                tz = tz,
            )

            // 3. Visited cells & sites (format 3 JSONL + format 1/2 visits/*.json).
            val visitsRes = restoreVisitedData(
                cellsJsonl = visitsCellsFile,
                sitesJsonl = visitsSitesFile,
                legacyVisitsDir = legacyVisitsDir,
                db = db,
            )

            db.mergeCellDays(readLines(visitsDaysFile, StructuredDataCodecs::parseCellDayJson))
            val labels = db.listSiteLabels().associateBy { it.siteKey }
            readLines(visitsLabelsFile, StructuredDataCodecs::parseSiteLabelJson)
                .filter { it.modifiedAt > (labels[it.siteKey]?.modifiedAt ?: Long.MIN_VALUE) }
                .forEach(db::putSiteLabel)

            // 4. Snapshot catalogue (format 3 catalogue.jsonl + format 1/2 snapshots/*.json + bare PNGs).
            val (snapsImported, snapsSkipped) = restoreSnapshots(
                catalogueFile = snapshotsCatalogueFile,
                legacySidecarsDir = legacySnapshotsDir,
                pngNameMap = pngNameMap,
                writtenNewPngNames = writtenNewPngNames,
                duplicatePngNames = duplicatePngNames,
                snapshotsDir = snapshotsDir,
                db = db,
                tz = tz,
            )

            return Counts(
                sessions = restoredMeas.sessions,
                samples = restoredMeas.samples,
                snapshots = snapsImported,
                settings = settings,
                skipped = restoredMeas.skipped + speedSkipped + visitsRes.cellsSkipped + visitsRes.sitesSkipped + snapsSkipped,
                visits = visitsRes.cellsImported,
                sites = visitsRes.sitesImported,
                speedTests = speedImported,
            )
        } finally {
            spoolDir.deleteRecursively()
        }
    }

    private fun restoreSpeedTests(
        speedJsonlFile: File?,
        legacySpeedCsv: File?,
        legacySpeedPrefsRaw: String?,
        db: MeasurementDb,
        tz: TimeZone,
    ): Pair<Int, Int> {
        val incoming = LinkedHashMap<Long, SpeedResult>()
        if (speedJsonlFile != null && speedJsonlFile.isFile) {
            runCatching {
                speedJsonlFile.bufferedReader(Charsets.UTF_8).use { StructuredDataCodecs.parseSpeedJsonl(it).results }
            }.getOrDefault(emptyList()).forEach { incoming.putIfAbsent(it.t, it) }
        }
        if (legacySpeedPrefsRaw != null) {
            runCatching {
                StructuredDataCodecs.parseSpeedJsonArray(legacySpeedPrefsRaw).results
            }.getOrDefault(emptyList()).forEach { incoming.putIfAbsent(it.t, it) }
        }
        if (legacySpeedCsv != null && legacySpeedCsv.isFile) {
            runCatching {
                legacySpeedCsv.bufferedReader(Charsets.UTF_8).use { StructuredDataCodecs.parseSpeedCsv(it, tz).results }
            }.getOrDefault(emptyList()).forEach { incoming.putIfAbsent(it.t, it) }
        }
        if (incoming.isEmpty()) return 0 to 0
        val rows = incoming.values.toList()
        val inserted = db.insertSpeedTests(rows)
        val skipped = (rows.size - inserted).coerceAtLeast(0)
        return inserted to skipped
    }

    private fun restoreVisitedData(
        cellsJsonl: File?,
        sitesJsonl: File?,
        legacyVisitsDir: File,
        db: MeasurementDb,
    ): dev.satotek.cellscope.data.storage.VisitMergeResult {
        val cells = LinkedHashMap<String, VisitedCell>()
        val sites = LinkedHashMap<String, VisitedSite>()

        if (cellsJsonl != null && cellsJsonl.isFile) {
            cellsJsonl.bufferedReader(Charsets.UTF_8).use { br ->
                while (true) {
                    val line = br.readLine()?.trim() ?: break
                    if (line.isEmpty()) continue
                    val parsed = runCatching {
                        val el = JsonParser.parseString(line)
                        if (el.isJsonObject) StructuredDataCodecs.parseVisitedCellJson(el.asJsonObject) else null
                    }.getOrNull() ?: continue
                    cells[parsed.key] = cells[parsed.key]?.merge(parsed) ?: parsed
                }
            }
        }
        if (sitesJsonl != null && sitesJsonl.isFile) {
            sitesJsonl.bufferedReader(Charsets.UTF_8).use { br ->
                while (true) {
                    val line = br.readLine()?.trim() ?: break
                    if (line.isEmpty()) continue
                    val parsed = runCatching {
                        val el = JsonParser.parseString(line)
                        if (el.isJsonObject) StructuredDataCodecs.parseVisitedSiteJson(el.asJsonObject) else null
                    }.getOrNull() ?: continue
                    sites[parsed.key] = sites[parsed.key]?.merge(parsed) ?: parsed
                }
            }
        }
        if (legacyVisitsDir.isDirectory) {
            legacyVisitsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    val parsed = runCatching {
                        StructuredDataCodecs.parseLegacyVisitsJson(file.readText(Charsets.UTF_8))
                    }.getOrNull() ?: return@forEach
                    for (c in parsed.cells) cells[c.key] = cells[c.key]?.merge(c) ?: c
                    for (s in parsed.sites) sites[s.key] = sites[s.key]?.merge(s) ?: s
                }
        }
        return db.mergeVisitedData(cells.values.toList(), sites.values.toList())
    }

    private fun restoreSnapshots(
        catalogueFile: File?,
        legacySidecarsDir: File,
        pngNameMap: Map<String, String>,
        writtenNewPngNames: Set<String>,
        duplicatePngNames: Set<String>,
        snapshotsDir: File,
        db: MeasurementDb,
        tz: TimeZone,
    ): Pair<Int, Int> {
        var imported = 0
        var skipped = 0
        val handledPngNames = HashSet<String>()

        if (catalogueFile != null && catalogueFile.isFile) {
            catalogueFile.bufferedReader(Charsets.UTF_8).use { br ->
                while (true) {
                    val line = br.readLine()?.trim() ?: break
                    if (line.isEmpty()) continue
                    val portable = runCatching {
                        val el = JsonParser.parseString(line)
                        if (el.isJsonObject) StructuredDataCodecs.parsePortableSnapshotJson(el.asJsonObject) else null
                    }.getOrNull() ?: continue
                    val origName = portable.record.filePath.replace('\\', '/').substringAfterLast('/')
                    val actualName = pngNameMap[origName] ?: origName
                    handledPngNames.add(actualName)
                    val resolvedSessionId = if (portable.sessionStartT != null && portable.sessionKind != null) {
                        db.findSession(
                            startT = portable.sessionStartT,
                            endT = portable.sessionEndT,
                            kind = portable.sessionKind,
                            subId = portable.sessionSubId,
                        )?.id
                    } else {
                        null
                    }
                    val rec = portable.record.copy(
                        filePath = "$SNAPSHOTS_DIR/$actualName",
                        sessionId = resolvedSessionId,
                    )
                    if (db.insertSnapshotIfAbsent(rec)) imported++ else skipped++
                }
            }
        }

        if (legacySidecarsDir.isDirectory) {
            legacySidecarsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.forEach { sidecar ->
                    val origPng = "${sidecar.nameWithoutExtension}.png"
                    val actualName = pngNameMap[origPng] ?: origPng
                    if (actualName in handledPngNames) return@forEach
                    val rec = runCatching {
                        StructuredDataCodecs.parseLegacySnapshotSidecar(
                            raw = sidecar.readText(Charsets.UTF_8),
                            filePath = "$SNAPSHOTS_DIR/$actualName",
                            fallbackName = actualName,
                        )
                    }.getOrNull() ?: return@forEach
                    handledPngNames.add(actualName)
                    if (db.insertSnapshotIfAbsent(rec)) imported++ else skipped++
                }
        }

        for (pngName in writtenNewPngNames) {
            if (pngName in handledPngNames) continue
            val pngFile = File(snapshotsDir, pngName)
            val t = StructuredDataCodecs.timestampFromSnapshotName(pngName, pngFile.lastModified(), tz)
            val rec = SnapshotRecord(
                t = t,
                filePath = "$SNAPSHOTS_DIR/$pngName",
                servingSummary = pngName,
            )
            if (db.insertSnapshotIfAbsent(rec)) imported++ else skipped++
        }
        for (pngName in duplicatePngNames) {
            if (pngName in handledPngNames) continue
            skipped++
        }

        return imported to skipped
    }

    private fun extractLegacySpeedResultsFromSettings(rawSettingsJson: String): String? = runCatching {
        val root = JsonParser.parseString(rawSettingsJson).asJsonObject
        val entry = root.get(SettingsStore.LEGACY_SPEED_RESULTS_KEY)?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return null
        if (entry.optString("t") != "s") return null
        entry.optString("v")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private suspend fun restoreSpoolMeasurements(
        measurementsDir: File,
        legacyLogsDir: File,
        sessionsMetaJson: String?,
        repository: MeasurementRepository,
        tz: TimeZone = TimeZone.getDefault(),
    ): MeasurementRestoreResult {
        var sessions = 0
        var samples = 0
        var skipped = 0

        if (sessionsMetaJson != null) {
            val arr = runCatching { JsonParser.parseString(sessionsMetaJson).asJsonArray }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.size()) {
                    val obj = arr[i].takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val startT = obj.optLong("start_t") ?: continue
                    val endT = obj.optLong("end_t")
                    val kind = SessionKind.fromDb(obj.optString("kind"))
                    val name = obj.optString("name") ?: SessionRecord.defaultName(startT, tz)
                    val subId = obj.optInt("sub_id")
                    val rawFile = obj.optString("file")?.replace('\\', '/')?.substringAfterLast('/')
                    val rows = if (!rawFile.isNullOrEmpty()) {
                        val file = File(measurementsDir, rawFile)
                        if (file.isFile) {
                            file.bufferedReader(Charsets.UTF_8).use { LogFileParser.parseJsonl(it).samples }
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }

                    val inserted = repository.restoreSession(
                        startT = startT,
                        endT = endT,
                        kind = kind,
                        name = name,
                        subId = subId,
                        samples = rows,
                    )
                    if (inserted) sessions++ else skipped++
                }
            }
        }

        val unprotectedFile = File(measurementsDir, UNPROTECTED_FILE)
        if (unprotectedFile.isFile) {
            samples += streamRestoreUnprotected(unprotectedFile, repository)
        }

        // Old format-1 archives carried raw logs/*.csv and logs/*.jsonl instead of measurements/.
        if (sessionsMetaJson == null && legacyLogsDir.isDirectory) {
            val legacy = restoreLegacyLogs(legacyLogsDir, repository, tz)
            sessions += legacy.sessions
            skipped += legacy.skipped
        }

        return MeasurementRestoreResult(sessions = sessions, samples = samples, skipped = skipped)
    }

    private suspend fun streamRestoreUnprotected(
        file: File,
        repository: MeasurementRepository,
    ): Int {
        var total = 0
        val batch = ArrayList<SampleRecord>(RESTORE_BATCH_SIZE)
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                val raw = reader.readLine() ?: break
                val line = raw.trim()
                if (line.isEmpty()) continue
                val sample = runCatching {
                    val el = JsonParser.parseString(line)
                    if (el.isJsonObject) LogFileParser.parseJsonSample(el.asJsonObject) else null
                }.getOrNull() ?: continue
                batch.add(sample)
                if (batch.size >= RESTORE_BATCH_SIZE) {
                    total += repository.restoreUnprotectedSamples(batch)
                    batch.clear()
                }
            }
        }
        if (batch.isNotEmpty()) {
            total += repository.restoreUnprotectedSamples(batch)
        }
        return total
    }

    private suspend fun restoreLegacyLogs(
        dir: File,
        repository: MeasurementRepository,
        tz: TimeZone,
    ): MeasurementRestoreResult {
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val jsonls = HashMap<String, File>()
        val csvs = HashMap<String, File>()
        for (f in files) {
            val lower = f.name.lowercase(Locale.US)
            if (lower == "speed.csv") continue
            when {
                lower.endsWith(".jsonl") -> jsonls[f.nameWithoutExtension.lowercase(Locale.US)] = f
                lower.endsWith(".csv") -> csvs[f.nameWithoutExtension.lowercase(Locale.US)] = f
            }
        }
        var sessions = 0
        var skipped = 0
        for (stem in (jsonls.keys + csvs.keys).sorted()) {
            val source = jsonls[stem] ?: csvs[stem] ?: continue
            val parsed = runCatching { LogFileParser.parseFile(source, tz) }.getOrNull() ?: continue
            if (parsed.samples.isEmpty()) continue
            val startT = parsed.samples.minOf { it.t }
            val endT = parsed.samples.maxOf { it.t }
            val subId = parsed.samples.mapNotNull { it.subId }.distinct().singleOrNull()
            val name = LogFileParser.sessionNameFromFileName(source.name, startT, tz)
            val inserted = repository.restoreSession(
                startT = startT,
                endT = endT,
                kind = SessionKind.RECORD,
                name = name,
                subId = subId,
                samples = parsed.samples,
            )
            if (inserted) sessions++ else skipped++
        }
        return MeasurementRestoreResult(sessions = sessions, skipped = skipped)
    }

    private fun spoolEntry(dir: File, name: String, zip: ZipInputStream): File {
        dir.mkdirs()
        val file = File(dir, name)
        file.outputStream().buffered().use { out -> zip.copyTo(out) }
        return file
    }

    private fun writeFileDedup(dir: File, name: String, bytes: ByteArray): WriteOutcome {
        dir.mkdirs()
        var target = File(dir, name)
        var n = 1
        while (target.exists()) {
            if (target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)) {
                return WriteOutcome(target.name, Written.DUPLICATE)
            }
            target = File(dir, "${name.substringBeforeLast('.')}-${n++}.${name.substringAfterLast('.')}")
        }
        target.writeBytes(bytes)
        return WriteOutcome(target.name, Written.NEW)
    }

    // SharedPreferences.edit(commit = true) discards commit()'s Boolean return value.
    @SuppressLint("UseKtx")
    private fun applySettings(context: Context, o: JSONObject): Boolean {
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        o.keys().forEach { k ->
            // Legacy speed_results from format 1/2 backups are imported directly into speed_tests.
            if (k == SettingsStore.LEGACY_SPEED_RESULTS_KEY) return@forEach
            val v = o.optJSONObject(k) ?: return@forEach
            when (v.optString("t")) {
                "s" -> ed.putString(k, v.optString("v"))
                "b" -> ed.putBoolean(k, v.optBoolean("v"))
                "i" -> ed.putInt(k, v.optInt("v"))
                "l" -> ed.putLong(k, v.optLong("v"))
                "f" -> ed.putFloat(k, v.optDouble("v").toFloat())
            }
        }
        return ed.commit()
    }

    private fun JsonObject.optString(key: String): String? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive) null else el.asString
    }

    private fun JsonObject.optInt(key: String): Int? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive) null else el.asInt
    }

    private fun JsonObject.optLong(key: String): Long? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive) null else el.asLong
    }
}
