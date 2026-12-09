package dev.satotek.cellscope.data.storage

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import java.io.BufferedReader
import java.io.File
import java.io.Reader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Result of parsing a CSV or JSONL measurement log with strict line-level accounting. */
data class ParsedLog(
    val samples: List<SampleRecord>,
    val dataLines: Int,
    val failedLines: Int,
) {
    /** True only when at least one data line existed and every non-blank data line parsed cleanly. */
    val verified: Boolean get() = dataLines > 0 && failedLines == 0 && samples.size == dataLines
}

/**
 * Pure-JVM parser for legacy CellScope `.jsonl` / `.csv` files and backup measurement streams.
 * Kept free of `org.json` so migration, import, and backup tests run directly on the JVM.
 */
object LogFileParser {
    private val FILE_STAMP_RE = Regex("""(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})""")

    fun parseFile(file: File, tz: TimeZone = TimeZone.getDefault()): ParsedLog =
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            if (file.extension.equals("jsonl", ignoreCase = true)) {
                parseJsonl(reader)
            } else {
                parseCsv(reader, tz)
            }
        }

    fun parseJsonl(reader: Reader): ParsedLog {
        val br = if (reader is BufferedReader) reader else BufferedReader(reader)
        val samples = ArrayList<SampleRecord>()
        var dataLines = 0
        var failedLines = 0
        while (true) {
            val raw = br.readLine() ?: break
            val line = raw.trim()
            if (line.isEmpty()) continue
            dataLines++
            val parsed = runCatching {
                val elem = JsonParser.parseString(line)
                if (!elem.isJsonObject) error("Expected JSON object")
                parseJsonSample(elem.asJsonObject)
            }.getOrNull()
            if (parsed != null) {
                samples.add(parsed)
            } else {
                failedLines++
            }
        }
        return ParsedLog(samples, dataLines, failedLines)
    }

    fun parseCsv(reader: Reader, tz: TimeZone = TimeZone.getDefault()): ParsedLog {
        val br = if (reader is BufferedReader) reader else BufferedReader(reader)
        val fmtMs = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).apply {
            timeZone = tz
            isLenient = false
        }
        val fmtSec = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = tz
            isLenient = false
        }
        var headerLine: String? = null
        while (true) {
            val raw = br.readLine() ?: break
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                headerLine = trimmed
                break
            }
        }
        if (headerLine == null || !headerLine.startsWith("time,")) {
            return ParsedLog(emptyList(), dataLines = 0, failedLines = 1)
        }

        val samples = ArrayList<SampleRecord>()
        var dataLines = 0
        var failedLines = 0
        while (true) {
            val raw = br.readLine() ?: break
            if (raw.isBlank()) continue
            dataLines++
            val cols = splitCsvLine(raw)
            if (cols == null || cols.size < 23) {
                failedLines++
                continue
            }
            val parsed = parseCsvRow(cols, fmtMs, fmtSec)
            if (parsed != null) {
                samples.add(parsed)
            } else {
                failedLines++
            }
        }
        return ParsedLog(samples, dataLines, failedLines)
    }

    /**
     * Derives a human-readable session name (`yyyy-MM-dd HH:mm:ss`) from a `yyyyMMdd-HHmmss`
     * timestamp in [fileName], falling back to [fallbackStartT] when the filename carries none.
     */
    fun sessionNameFromFileName(
        fileName: String,
        fallbackStartT: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): String {
        val m = FILE_STAMP_RE.find(fileName)
        if (m != null) {
            val (y, mo, d, h, mi, s) = m.destructured
            return "$y-$mo-$d $h:$mi:$s"
        }
        return SessionRecord.defaultName(fallbackStartT, tz)
    }

    internal fun parseJsonSample(o: JsonObject): SampleRecord {
        val t = o.optLong("t") ?: error("Missing timestamp")
        val rat = parseRat(o.optString("rat"))
        val hasCcSplit = o.hasNonNull("ccLte") || o.hasNonNull("ccNr")
        val ccCountRaw = o.optInt("ccCount")
        val ccLte = if (hasCcSplit) {
            o.optInt("ccLte") ?: 0
        } else if (rat != Rat.NR && ccCountRaw != null && ccCountRaw > 0) {
            ccCountRaw
        } else {
            0
        }
        val ccNr = if (hasCcSplit) {
            o.optInt("ccNr") ?: 0
        } else if (rat == Rat.NR && ccCountRaw != null && ccCountRaw > 0) {
            ccCountRaw
        } else {
            0
        }

        val neighbours = parseNeighbours(o.get("neighbours"))
        return SampleRecord(
            t = t,
            subId = o.optInt("sub"),
            slot = o.optInt("slot"),
            simLabel = o.optString("simLabel"),
            passive = o.optBoolean("passive") ?: false,
            rat = rat,
            overrideType = o.optString("override"),
            nrState = o.optString("nrState"),
            mcc = o.optString("mcc"),
            mnc = o.optString("mnc"),
            operator = o.optString("operator"),
            cellId = o.optLong("cellId"),
            siteId = o.optLong("siteId"),
            sectorId = o.optInt("sectorId"),
            pci = o.optInt("pci"),
            tac = o.optInt("tac"),
            arfcn = o.optInt("arfcn"),
            band = o.optString("band")?.ifEmpty { "—" } ?: "—",
            dlMhz = o.optDouble("dlMhz")?.takeIf { it.isFinite() },
            bwKhz = o.optInt("bwKhz"),
            rsrp = o.optInt("rsrp"),
            rsrq = o.optInt("rsrq"),
            sinr = o.optInt("sinr"),
            cqi = o.optInt("cqi"),
            ta = o.optInt("ta"),
            level = o.optInt("level"),
            nrRsrp = o.optInt("nrRsrp"),
            nrRsrq = o.optInt("nrRsrq"),
            nrSinr = o.optInt("nrSinr"),
            nrPci = o.optInt("nrPci"),
            ccLte = ccLte,
            ccNr = ccNr,
            rxBps = o.optLong("rxBps"),
            txBps = o.optLong("txBps"),
            rttMs = o.optDouble("rttMs")?.takeIf { it.isFinite() },
            lat = o.optDouble("lat")?.takeIf { it.isFinite() },
            lon = o.optDouble("lon")?.takeIf { it.isFinite() },
            accM = o.optDouble("accM")?.takeIf { it.isFinite() }?.toFloat(),
            neighbours = neighbours,
        )
    }

    private fun parseNeighbours(elem: JsonElement?): List<NbSample> {
        if (elem == null || elem.isJsonNull) return emptyList()
        if (!elem.isJsonArray) error("Expected neighbours array")
        val arr = elem.asJsonArray
        val out = ArrayList<NbSample>(arr.size())
        for (i in 0 until arr.size()) {
            val item = arr[i]
            if (!item.isJsonObject) error("Expected neighbour object")
            val n = item.asJsonObject
            out.add(
                NbSample(
                    rat = parseRat(n.optString("rat")),
                    band = n.optString("band")?.ifEmpty { "—" } ?: "—",
                    pci = n.optInt("pci"),
                    arfcn = n.optInt("arfcn"),
                    rsrp = n.optInt("rsrp"),
                    rsrq = n.optInt("rsrq"),
                    sinr = n.optInt("sinr"),
                ),
            )
        }
        return out
    }

    private fun parseCsvRow(
        cols: List<String>,
        fmtMs: SimpleDateFormat,
        fmtSec: SimpleDateFormat,
    ): SampleRecord? {
        val rawTime = cols[0].trim()
        val parsedDate: Date = runCatching { fmtMs.parse(rawTime) }.getOrNull()
            ?: runCatching { fmtSec.parse(rawTime) }.getOrNull()
            ?: return null
        val t = parsedDate.time
        val rat = parseRat(cols[3].trim())
        val ccTotal = cols[22].trim().toIntOrNull()?.coerceAtLeast(0) ?: 1
        val ccLte = if (rat == Rat.NR) 0 else ccTotal
        val ccNr = if (rat == Rat.NR) ccTotal else 0
        return SampleRecord(
            t = t,
            lat = cols[1].trim().toDoubleOrNull()?.takeIf { it.isFinite() },
            lon = cols[2].trim().toDoubleOrNull()?.takeIf { it.isFinite() },
            rat = rat,
            overrideType = cols[4].trim().ifEmpty { null },
            mcc = cols[5].trim().ifEmpty { null },
            mnc = cols[6].trim().ifEmpty { null },
            cellId = cols[7].trim().toLongOrNull(),
            siteId = cols[8].trim().toLongOrNull(),
            sectorId = cols[9].trim().toIntOrNull(),
            pci = cols[10].trim().toIntOrNull(),
            tac = cols[11].trim().toIntOrNull(),
            arfcn = cols[12].trim().toIntOrNull(),
            band = cols[13].trim().ifEmpty { "—" },
            dlMhz = cols[14].trim().toDoubleOrNull()?.takeIf { it.isFinite() },
            bwKhz = cols[15].trim().toIntOrNull(),
            rsrp = cols[16].trim().toIntOrNull(),
            rsrq = cols[17].trim().toIntOrNull(),
            sinr = cols[18].trim().toIntOrNull(),
            cqi = cols[19].trim().toIntOrNull(),
            ta = cols[20].trim().toIntOrNull(),
            level = cols[21].trim().toIntOrNull(),
            ccLte = ccLte,
            ccNr = ccNr,
            nrState = cols.getOrNull(23)?.trim()?.ifEmpty { null },
            subId = cols.getOrNull(24)?.trim()?.toIntOrNull(),
            slot = cols.getOrNull(25)?.trim()?.toIntOrNull(),
            simLabel = cols.getOrNull(26)?.trim()?.ifEmpty { null },
        )
    }

    /** RFC-4180 single-line CSV parser; returns null when a quoted field is left unclosed. */
    internal fun splitCsvLine(line: String): List<String>? {
        val out = ArrayList<String>(27)
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cur.append(ch)
                }
            } else {
                when (ch) {
                    ',' -> {
                        out.add(cur.toString())
                        cur.setLength(0)
                    }

                    '"' -> {
                        if (cur.isEmpty()) inQuotes = true else cur.append(ch)
                    }

                    else -> cur.append(ch)
                }
            }
            i++
        }
        if (inQuotes) return null
        out.add(cur.toString())
        return out
    }

    private fun JsonObject.hasNonNull(key: String): Boolean {
        val el = get(key) ?: return false
        return !el.isJsonNull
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

    private fun JsonObject.optDouble(key: String): Double? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive) null else el.asDouble
    }

    private fun JsonObject.optBoolean(key: String): Boolean? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive) null else el.asBoolean
    }
}
