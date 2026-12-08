package dev.satotek.cellscope.data.replay

import dev.satotek.cellscope.data.HistoryStore
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

data class ReplayData(
    val samples: List<SignalSample>,
    val events: List<dev.satotek.cellscope.data.model.CellEvent>,
)

/** One legacy log entry in `logs/`: either a `.csv` (with optional paired `.jsonl`) or a standalone `.jsonl`. */
data class LegacyLogFile(
    val primary: File,
    val companionJsonl: File? = null,
) {
    val totalBytes: Long get() = primary.length() + (companionJsonl?.length() ?: 0L)
    val hasJsonl: Boolean get() = primary.extension.equals("jsonl", true) || companionJsonl?.isFile == true
    val mime: String get() = if (primary.extension.equals("jsonl", true)) "application/x-ndjson" else "text/csv"
    fun delete() {
        companionJsonl?.delete()
        primary.delete()
    }
}

object LogReader {
    private val csvTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US)

    /** Converts DB [SampleRecord] rows into replay data with reconstructed cell-change events. */
    fun fromRecords(records: List<SampleRecord>): ReplayData {
        val samples = records.map { it.toSignalSample() }
        return ReplayData(samples, HistoryStore.eventsFrom(samples))
    }

    /** Loads a stored session from the SQLite database for replay. */
    suspend fun loadSession(repository: MeasurementRepository, sessionId: Long): ReplayData {
        val (_, records) = repository.loadSessionSamples(sessionId)
        return fromRecords(records)
    }

    /** Lists legacy `.csv` (paired with matching `.jsonl`) and standalone `.jsonl` files newest-first. */
    fun listLegacyFiles(dir: File): List<LegacyLogFile> {
        val all = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val csvs = all.filter { it.name.endsWith(".csv", ignoreCase = true) }
        val csvStems = csvs.map { it.nameWithoutExtension.lowercase(Locale.US) }.toHashSet()
        val jsonlsByStem = all
            .filter { it.name.endsWith(".jsonl", ignoreCase = true) }
            .associateBy { it.nameWithoutExtension.lowercase(Locale.US) }

        val entries = ArrayList<LegacyLogFile>(csvs.size + jsonlsByStem.size)
        for (csv in csvs) {
            val paired = jsonlsByStem[csv.nameWithoutExtension.lowercase(Locale.US)]
            entries.add(LegacyLogFile(primary = csv, companionJsonl = paired))
        }
        for ((stem, jsonl) in jsonlsByStem) {
            if (stem !in csvStems) {
                entries.add(LegacyLogFile(primary = jsonl, companionJsonl = null))
            }
        }
        return entries.sortedByDescending { it.primary.lastModified() }
    }

    suspend fun load(file: File): ReplayData = withContext(Dispatchers.IO) {
        val jsonl = when {
            file.extension.equals("jsonl", true) -> file
            else -> File(file.parentFile, file.nameWithoutExtension + ".jsonl")
        }
        if (jsonl.isFile) loadJsonl(jsonl) else loadCsv(file)
    }

    private fun loadJsonl(file: File): ReplayData {
        val samples = ArrayList<SignalSample>()
        file.forEachLine { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEachLine
            runCatching {
                val o = JSONObject(line)
                samples.add(parseSample(o))
            }
        }
        return ReplayData(samples, HistoryStore.eventsFrom(samples))
    }

    private fun parseSample(o: JSONObject): SignalSample {
        val nbs = o.optJSONArray("neighbours")
        val neighbours = buildList {
            if (nbs != null) for (i in 0 until nbs.length()) {
                val n = nbs.optJSONObject(i) ?: continue
                add(NbSample(
                    rat = ratOf(n.optString("rat")),
                    band = n.optString("band", "—"),
                    pci = n.optIntOrNull("pci"),
                    arfcn = n.optIntOrNull("arfcn"),
                    rsrp = n.optIntOrNull("rsrp"),
                    rsrq = n.optIntOrNull("rsrq"),
                    sinr = n.optIntOrNull("sinr"),
                ))
            }
        }
        return SignalSample(
            t = o.getLong("t"),
            rat = ratOf(o.optString("rat")),
            band = o.optString("band", "—"),
            pci = o.optIntOrNull("pci"),
            rsrp = o.optIntOrNull("rsrp"),
            rsrq = o.optIntOrNull("rsrq"),
            sinr = o.optIntOrNull("sinr"),
            nrRsrp = o.optIntOrNull("nrRsrp"),
            nrRsrq = o.optIntOrNull("nrRsrq"),
            nrSinr = o.optIntOrNull("nrSinr"),
            nrPci = o.optIntOrNull("nrPci"),
            rxBps = o.optLongOrNull("rxBps"),
            txBps = o.optLongOrNull("txBps"),
            ccCount = o.optInt("ccCount", 1),
            ccLte = o.optInt("ccLte", 0),
            ccNr = o.optInt("ccNr", 0),
            neighbours = neighbours,
            rttMs = if (o.has("rttMs")) o.getDouble("rttMs") else null,
            lat = if (o.has("lat")) o.optDouble("lat") else null,
            lon = if (o.has("lon")) o.optDouble("lon") else null,
        )
    }

    private fun loadCsv(file: File): ReplayData {
        val samples = ArrayList<SignalSample>()
        var header = true
        file.forEachLine { raw ->
            if (header) { header = false; return@forEachLine }
            val cols = raw.split(',')
            if (cols.size < 23) return@forEachLine
            runCatching {
                val t = csvTime.parse(cols[0].trim())?.time ?: return@runCatching
                val lat = cols[1].trim().toDoubleOrNull()
                val lon = cols[2].trim().toDoubleOrNull()
                val smp = SignalSample(
                    t = t,
                    rat = ratOf(cols[3].trim()),
                    band = cols[13].trim().ifEmpty { "—" },
                    pci = cols[10].trim().toIntOrNull(),
                    rsrp = cols[16].trim().toIntOrNull(),
                    rsrq = cols[17].trim().toIntOrNull(),
                    sinr = cols[18].trim().toIntOrNull(),
                    ccCount = cols[22].trim().toIntOrNull() ?: 1,
                    lat = lat, lon = lon,
                )
                samples.add(smp)
            }
        }
        return ReplayData(samples, HistoryStore.eventsFrom(samples))
    }

    private fun ratOf(name: String): Rat = runCatching { Rat.valueOf(name) }.getOrDefault(Rat.UNKNOWN)

    private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null
    private fun JSONObject.optLongOrNull(key: String): Long? = if (has(key) && !isNull(key)) optLong(key) else null
}
