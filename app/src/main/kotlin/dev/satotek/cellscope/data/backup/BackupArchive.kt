package dev.satotek.cellscope.data.backup

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.satotek.cellscope.data.storage.LogFileParser
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.escapeJson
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
 * Whole-app archive: measurements (schema-independent JSONL), snapshots, visited-cell ledger, and
 * settings in one .zip that the user stores wherever they like (SAF). This is the only copy that
 * survives an uninstall or a signing-key change — getExternalFilesDir() is wiped together with the
 * app, and android:allowBackup="false" means the platform will not restore it either.
 *
 * Layout (format 2):
 *   manifest.json                    app/format/version/timestamp/counts
 *   settings.json                    typed dump of the "settings" SharedPreferences
 *   snapshots/                       cellscope-*.png and .json
 *   visits/                          visited-cell ledger JSON
 *   measurements/sessions.json       session metadata array (when mode != NONE)
 *   measurements/session-XXXX.jsonl  per-session JSONL sample stream
 *   measurements/unprotected.jsonl   non-session JSONL sample stream (when mode == ALL)
 *
 * Legacy format-1 archives without `measurements/` (including optional `.csv` and `.jsonl` files
 * under `logs/`) remain restorable.
 */
object BackupArchive {
    const val MIME = "application/zip"
    private const val PREFS = "settings"
    private const val FORMAT_VERSION = 2
    private const val MEASUREMENTS_DIR = "measurements"
    private const val SESSIONS_META_PATH = "$MEASUREMENTS_DIR/sessions.json"
    private const val UNPROTECTED_FILE = "unprotected.jsonl"
    private const val RESTORE_BATCH_SIZE = 500

    /** External-files dirs copied verbatim on export and merged back on restore. */
    private val FILE_DIRS = mapOf(
        "visits" to setOf("json"),
        "snapshots" to setOf("png", "json"),
    )

    private val LEGACY_LOG_EXTS = setOf("csv", "jsonl")

    data class Counts(
        val sessions: Int = 0,
        val samples: Int = 0,
        val snapshots: Int = 0,
        val settings: Boolean = false,
        val skipped: Int = 0,
        val visits: Int = 0,
    ) {
        val empty get() = sessions == 0 && samples == 0 && snapshots == 0 && visits == 0 && !settings
    }

    internal data class MeasurementRestoreResult(
        val sessions: Int = 0,
        val samples: Int = 0,
        val skipped: Int = 0,
    )

    fun suggestedName(): String =
        "cellscope-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip"

    // ---- export ---------------------------------------------------------------------------

    suspend fun export(
        context: Context,
        out: OutputStream,
        repository: MeasurementRepository,
        measurementMode: MeasurementBackupMode = MeasurementBackupMode.SESSIONS_ONLY,
    ): Counts {
        var snaps = 0
        var visits = 0
        ZipOutputStream(out.buffered()).use { zip ->
            FILE_DIRS.keys.forEach { d ->
                File(context.getExternalFilesDir(null), d).listFiles()
                    ?.filter { it.isFile }
                    ?.sortedBy { it.name }
                    ?.forEach { f ->
                        zip.putNextEntry(ZipEntry("$d/${f.name}").apply { time = f.lastModified() })
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        // Count the primary file of each snapshot pair so the number matches the UI list.
                        if (f.name.endsWith(".png", true)) snaps++
                        if (d == "visits") visits++
                    }
            }
            val (sessions, unprotectedSamples) = exportMeasurements(zip, repository, measurementMode)
            val counts = Counts(
                sessions = sessions,
                samples = unprotectedSamples,
                snapshots = snaps,
                settings = true,
                visits = visits,
            )
            zip.entry("settings.json", settingsJson(context).toString(2))
            zip.entry("manifest.json", manifest(context, counts, measurementMode).toString(2))
            return counts
        }
    }

    /** Pure-JVM entry point used by unit tests to verify measurement ZIP serialization. */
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
            val t = when (v) {
                is String -> "s"; is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"
                else -> return@forEach   // string sets are not used here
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
            .put("secrets", false)
    }

    // ---- import ---------------------------------------------------------------------------

    /**
     * Merges an archive back in. Files are added next to the existing ones; identical files and
     * already-present sessions `(start_t, end_t, kind, sub_id)` are skipped so re-importing the
     * same archive is idempotent. Old format-1 archives without `measurements/` still restore.
     */
    suspend fun import(
        context: Context,
        input: InputStream,
        restoreSettings: Boolean,
        repository: MeasurementRepository,
    ): Counts {
        var snaps = 0
        var visits = 0
        var skipped = 0
        var settings = false
        val spoolDir = File(context.cacheDir, "backup-restore-${System.nanoTime()}").apply { mkdirs() }
        val measurementsDir = File(spoolDir, MEASUREMENTS_DIR)
        val legacyLogsDir = File(spoolDir, "logs")
        var sessionsMetaJson: String? = null

        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e: ZipEntry = zip.nextEntry ?: break
                    if (e.isDirectory) { zip.closeEntry(); continue }
                    val path = e.name.replace('\\', '/')
                    val dir = path.substringBeforeLast('/', "")
                    // Only the base name is ever used, so "../" in an entry cannot escape (Zip Slip).
                    val name = path.substringAfterLast('/')
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    when {
                        path == "settings.json" -> if (restoreSettings) {
                            settings = applySettings(context, JSONObject(zip.readBytes().decodeToString()))
                        }
                        path == SESSIONS_META_PATH -> {
                            sessionsMetaJson = zip.readBytes().decodeToString()
                        }
                        dir == MEASUREMENTS_DIR && ext == "jsonl" && name.isNotEmpty() -> {
                            spoolEntry(measurementsDir, name, zip)
                        }
                        dir == "logs" && ext in LEGACY_LOG_EXTS && name.isNotEmpty() -> {
                            spoolEntry(legacyLogsDir, name, zip)
                        }
                        FILE_DIRS.containsKey(dir) && ext in FILE_DIRS.getValue(dir) -> {
                            when (write(File(context.getExternalFilesDir(null), dir), name, zip.readBytes())) {
                                Written.NEW -> {
                                    if (name.endsWith(".png", true)) snaps++
                                    if (dir == "visits") visits++
                                }
                                Written.DUPLICATE -> {
                                    if (name.endsWith(".png", true) || dir == "visits") skipped++
                                }
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val restored = restoreSpoolMeasurements(
                measurementsDir = measurementsDir,
                legacyLogsDir = legacyLogsDir,
                sessionsMetaJson = sessionsMetaJson,
                repository = repository,
            )
            return Counts(
                sessions = restored.sessions,
                samples = restored.samples,
                snapshots = snaps,
                settings = settings,
                skipped = skipped + restored.skipped,
                visits = visits,
            )
        } finally {
            spoolDir.deleteRecursively()
        }
    }

    /** Pure-JVM entry point used by unit tests to verify measurement & legacy-log ZIP restore. */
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
                    if (e.isDirectory) { zip.closeEntry(); continue }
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
                    val name = obj.optString("name") ?: dev.satotek.cellscope.data.storage.SessionRecord.defaultName(startT, tz)
                    val subId = obj.optInt("sub_id")
                    val rawFile = obj.optString("file")?.replace('\\', '/')?.substringAfterLast('/')
                    val rows = if (!rawFile.isNullOrEmpty()) {
                        val file = File(measurementsDir, rawFile)
                        if (file.isFile) {
                            file.bufferedReader(Charsets.UTF_8).use { LogFileParser.parseJsonl(it).samples }
                        } else emptyList()
                    } else emptyList()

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

    private fun spoolEntry(dir: File, name: String, zip: ZipInputStream) {
        dir.mkdirs()
        File(dir, name).outputStream().buffered().use { out -> zip.copyTo(out) }
    }

    private enum class Written { NEW, DUPLICATE }

    private fun write(dir: File, name: String, bytes: ByteArray): Written {
        dir.mkdirs()
        var target = File(dir, name)
        var n = 1
        while (target.exists()) {
            if (target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)) return Written.DUPLICATE
            target = File(dir, "${name.substringBeforeLast('.')}-${n++}.${name.substringAfterLast('.')}")
        }
        target.writeBytes(bytes)
        return Written.NEW
    }

    private fun applySettings(context: Context, o: JSONObject): Boolean {
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        o.keys().forEach { k ->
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
