package dev.satotek.cellscope.data.storage

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.satotek.cellscope.data.speed.SpeedDetail
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLabel
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.TaSample
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import java.io.BufferedReader
import java.io.Reader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Parsed legacy visits JSON file (`visits/visited-cells.json` or backup format 1/2 visits JSON). */
data class ParsedVisitsFile(
    val cells: List<VisitedCell>,
    val sites: List<VisitedSite>,
)

/** Parsed speed-test CSV or JSON array with strict line/entry accounting. */
data class ParsedSpeedResults(
    val results: List<SpeedResult>,
    val totalEntries: Int,
    val failedEntries: Int,
) {
    /** True when every entry parsed cleanly; empty arrays / header-only CSVs are also valid. */
    val verified: Boolean get() = failedEntries == 0 && results.size == totalEntries
}

/** Portable backup representation of a snapshot row, carrying its optional session identity tuple. */
data class PortableSnapshotRecord(
    val record: SnapshotRecord,
    val sessionStartT: Long? = null,
    val sessionEndT: Long? = null,
    val sessionKind: SessionKind? = null,
    val sessionSubId: Int? = null,
)

/**
 * Pure-JVM JSON/JSONL/CSV serialization and strict parsing for speed tests, visited cells/sites,
 * and snapshot metadata. Kept free of `org.json` so database serialization, migration, and backup
 * round-trips can be tested directly on the JVM.
 */
object StructuredDataCodecs {
    private val SNAPSHOT_STAMP_RE = Regex("""(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})""")

    const val SPEED_CSV_HEADER =
        "time,dl_mbps,ul_mbps,min_rtt_ms,server,rat,band,pci,rsrp,via_cellular,sub,sim_label,cell_id,sinr,lat,lon"

    // ---- speed_tests ----------------------------------------------------------------------

    fun encodeSpeedJson(r: SpeedResult): String = buildString(256) {
        append('{')
        append("\"t\":").append(r.t)
        append(",\"dlMbps\":").append(r.dlMbps)
        append(",\"ulMbps\":").append(r.ulMbps)
        r.minRttMs?.takeIf { it.isFinite() }?.let { append(",\"minRttMs\":").append(it) }
        append(",\"server\":\"").append(escapeJson(r.server)).append('"')
        append(",\"rat\":\"").append(escapeJson(r.rat)).append('"')
        append(",\"band\":\"").append(escapeJson(r.band)).append('"')
        r.pci?.let { append(",\"pci\":").append(it) }
        r.rsrp?.let { append(",\"rsrp\":").append(it) }
        append(",\"viaCellular\":").append(r.viaCellular)
        r.subId?.let { append(",\"subId\":").append(it) }
        r.simLabel?.let { append(",\"simLabel\":\"").append(escapeJson(it)).append('"') }
        r.cellId?.let { append(",\"cellId\":").append(it) }
        r.sinr?.let { append(",\"sinr\":").append(it) }
        val lat = r.lat?.takeIf { it.isFinite() }
        val lon = r.lon?.takeIf { it.isFinite() }
        if (lat != null && lon != null) {
            append(",\"lat\":").append(lat).append(",\"lon\":").append(lon)
        }
        r.detail?.let { append(",\"detail\":").append(it.encode()) }
        append('}')
    }

    fun parseSpeedJsonObject(o: JsonObject): SpeedResult {
        val t = o.reqLong("t")
        val dlMbps = o.reqDouble("dlMbps")
        val ulMbps = o.reqDouble("ulMbps")
        require(dlMbps.isFinite() && ulMbps.isFinite()) { "Non-finite speed values" }
        return SpeedResult(
            t = t,
            dlMbps = dlMbps,
            ulMbps = ulMbps,
            minRttMs = o.optDouble("minRttMs")?.takeIf { it.isFinite() },
            server = o.optString("server") ?: "",
            rat = o.optString("rat")?.ifEmpty { "—" } ?: "—",
            band = o.optString("band")?.ifEmpty { "—" } ?: "—",
            pci = o.optInt("pci"),
            rsrp = o.optInt("rsrp"),
            viaCellular = o.optBoolean("viaCellular") ?: true,
            subId = o.optInt("subId"),
            simLabel = o.optString("simLabel")?.takeIf { it.isNotEmpty() },
            cellId = o.optLong("cellId"),
            sinr = o.optInt("sinr"),
            lat = o.optDouble("lat")?.takeIf { it.isFinite() },
            lon = o.optDouble("lon")?.takeIf { it.isFinite() },
            detail = o.get("detail")?.takeIf { it.isJsonObject }?.let { SpeedDetail.decode(it.toString()) },
        )
    }

    /** Parses the legacy SharedPreferences `"speed_results"` JSON array strictly. */
    fun parseSpeedJsonArray(raw: String): ParsedSpeedResults {
        val elem = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?: return ParsedSpeedResults(emptyList(), totalEntries = 0, failedEntries = 1)
        if (!elem.isJsonArray) return ParsedSpeedResults(emptyList(), totalEntries = 0, failedEntries = 1)
        val arr = elem.asJsonArray
        val out = ArrayList<SpeedResult>(arr.size())
        var failed = 0
        for (i in 0 until arr.size()) {
            val item = arr[i]
            val parsed = runCatching {
                require(item.isJsonObject)
                parseSpeedJsonObject(item.asJsonObject)
            }.getOrNull()
            if (parsed != null) out.add(parsed) else failed++
        }
        return ParsedSpeedResults(out, totalEntries = arr.size(), failedEntries = failed)
    }

    /** Parses `speed_tests.jsonl` (format 3 backup). */
    fun parseSpeedJsonl(reader: Reader): ParsedSpeedResults {
        val br = if (reader is BufferedReader) reader else BufferedReader(reader)
        val out = ArrayList<SpeedResult>()
        var total = 0
        var failed = 0
        while (true) {
            val raw = br.readLine() ?: break
            val line = raw.trim()
            if (line.isEmpty()) continue
            total++
            val parsed = runCatching {
                val elem = JsonParser.parseString(line)
                require(elem.isJsonObject)
                parseSpeedJsonObject(elem.asJsonObject)
            }.getOrNull()
            if (parsed != null) out.add(parsed) else failed++
        }
        return ParsedSpeedResults(out, totalEntries = total, failedEntries = failed)
    }

    /** Parses legacy `speed.csv` (12-column or 16-column) strictly. */
    fun parseSpeedCsv(reader: Reader, tz: TimeZone = TimeZone.getDefault()): ParsedSpeedResults {
        val br = if (reader is BufferedReader) reader else BufferedReader(reader)
        val fmtMs = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).apply {
            timeZone = tz
            isLenient = false
        }
        val fmtSec = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = tz
            isLenient = false
        }
        var header: String? = null
        while (true) {
            val raw = br.readLine() ?: break
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                header = trimmed
                break
            }
        }
        if (header == null || !header.startsWith("time,dl_mbps,ul_mbps")) {
            return ParsedSpeedResults(emptyList(), totalEntries = 0, failedEntries = 1)
        }
        val out = ArrayList<SpeedResult>()
        var total = 0
        var failed = 0
        while (true) {
            val raw = br.readLine() ?: break
            if (raw.isBlank()) continue
            total++
            val cols = LogFileParser.splitCsvLine(raw)
            if (cols == null || cols.size < 10) {
                failed++
                continue
            }
            val parsed = runCatching {
                val rawTime = cols[0].trim()
                val date = runCatching { fmtMs.parse(rawTime) }.getOrNull()
                    ?: runCatching { fmtSec.parse(rawTime) }.getOrNull()
                    ?: error("Bad time")
                val dl = cols[1].trim().toDouble()
                val ul = cols[2].trim().toDouble()
                require(dl.isFinite() && ul.isFinite()) { "Non-finite speed" }
                SpeedResult(
                    t = date.time,
                    dlMbps = dl,
                    ulMbps = ul,
                    minRttMs = cols[3].trim().toDoubleOrNull()?.takeIf { it.isFinite() },
                    server = cols[4].trim(),
                    rat = cols[5].trim().ifEmpty { "—" },
                    band = cols[6].trim().ifEmpty { "—" },
                    pci = cols[7].trim().toIntOrNull(),
                    rsrp = cols[8].trim().toIntOrNull(),
                    viaCellular = cols[9].trim().ifEmpty { "true" }.toBooleanStrictOrNull()
                        ?: error("Bad via_cellular"),
                    subId = cols.getOrNull(10)?.trim()?.toIntOrNull(),
                    simLabel = cols.getOrNull(11)?.trim()?.ifEmpty { null },
                    cellId = cols.getOrNull(12)?.trim()?.toLongOrNull(),
                    sinr = cols.getOrNull(13)?.trim()?.toIntOrNull(),
                    lat = cols.getOrNull(14)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() },
                    lon = cols.getOrNull(15)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() },
                )
            }.getOrNull()
            if (parsed != null) out.add(parsed) else failed++
        }
        return ParsedSpeedResults(out, totalEntries = total, failedEntries = failed)
    }

    fun formatSpeedCsv(rows: List<SpeedResult>, tz: TimeZone = TimeZone.getDefault()): String {
        val sb = StringBuilder(SPEED_CSV_HEADER).append('\n')
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = tz }
        rows.sortedBy { it.t }.forEach { r ->
            sb.append(fmt.format(Date(r.t))).append(',')
            // A direction the test skipped is blank, not a 0 Mbps reading.
            sb.append(if (r.measuredDownload) r.dlMbps else "").append(',').append(if (r.measuredUpload) r.ulMbps else "").append(',')
            sb.append(r.minRttMs?.takeIf { it.isFinite() } ?: "").append(',')
            sb.append('"').append(r.server.replace("\"", "'")).append('"').append(',')
            sb.append(r.rat).append(',').append(r.band).append(',')
            sb.append(r.pci ?: "").append(',').append(r.rsrp ?: "").append(',')
            sb.append(r.viaCellular).append(',')
            sb.append(r.subId ?: "").append(',')
            sb.append(SessionExporter.csvField(r.simLabel ?: "")).append(',')
            sb.append(r.cellId ?: "").append(',')
            sb.append(r.sinr ?: "").append(',')
            sb.append(r.lat?.takeIf { it.isFinite() } ?: "").append(',')
            sb.append(r.lon?.takeIf { it.isFinite() } ?: "").append('\n')
        }
        return sb.toString()
    }

    // ---- visited_cells & visited_sites ----------------------------------------------------

    fun encodeStringSetJson(values: Set<String>): String = buildString {
        append('[')
        var first = true
        for (v in values.sorted()) {
            if (!first) append(',')
            first = false
            append('"').append(escapeJson(v)).append('"')
        }
        append(']')
    }

    fun decodeStringSetJson(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        val arr = runCatching { JsonParser.parseString(raw).asJsonArray }.getOrNull() ?: return emptySet()
        val out = LinkedHashSet<String>(arr.size())
        for (i in 0 until arr.size()) {
            val el = arr[i]
            if (!el.isJsonNull && el.isJsonPrimitive) out.add(el.asString)
        }
        return out
    }

    fun encodeTaSamplesJson(samples: List<TaSample>): String = buildString {
        append('[')
        samples.forEachIndexed { i, t ->
            if (i > 0) append(',')
            append('[').append(t.lat).append(',').append(t.lon).append(',').append(t.distanceM).append(']')
        }
        append(']')
    }

    fun decodeTaSamplesJson(raw: String?): List<TaSample> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JsonParser.parseString(raw).asJsonArray }.getOrNull() ?: return emptyList()
        return parseTaSamplesArray(arr)
    }

    private fun parseTaSamplesArray(arr: JsonArray): List<TaSample> {
        val out = ArrayList<TaSample>(arr.size())
        for (i in 0 until arr.size()) {
            val row = arr[i].takeIf { it.isJsonArray }?.asJsonArray ?: continue
            if (row.size() < 3) continue
            val lat = row[0].optDouble() ?: continue
            val lon = row[1].optDouble() ?: continue
            val dist = row[2].optDouble() ?: continue
            if (lat.isFinite() && lon.isFinite() && dist.isFinite() &&
                dist in 0.0..SiteLocationEstimator.MAX_TA_DISTANCE_M
            ) {
                out.add(TaSample(lat, lon, dist))
            }
        }
        return out.take(SiteLocationEstimator.MAX_TA_SAMPLES)
    }

    fun encodeVisitedCellJson(e: VisitedCell): String = buildString(256) {
        append('{')
        append("\"key\":\"").append(escapeJson(e.key)).append('"')
        append(",\"plmn\":\"").append(escapeJson(e.plmn)).append('"')
        append(",\"rat\":\"").append(escapeJson(e.rat)).append('"')
        append(",\"cellId\":").append(e.cellId)
        append(",\"band\":\"").append(escapeJson(e.band)).append('"')
        e.pci?.let { append(",\"pci\":").append(it) }
        e.arfcn?.let { append(",\"arfcn\":").append(it) }
        append(",\"firstSeen\":").append(e.firstSeen)
        append(",\"lastSeen\":").append(e.lastSeen)
        e.bestRsrp?.let { append(",\"bestRsrp\":").append(it) }
        append(",\"visits\":").append(e.visits)
        append(",\"simLabels\":").append(encodeStringSetJson(e.simLabels))
        append(",\"note\":\"").append(escapeJson(e.note)).append('"')
        append(",\"modifiedAt\":").append(e.modifiedAt)
        e.gnbOrEnb?.let { append(",\"gnbOrEnb\":").append(it) }
        e.sectorId?.let { append(",\"sectorId\":").append(it) }
        append('}')
    }

    fun parseVisitedCellJson(o: JsonObject): VisitedCell {
        val key = o.reqString("key")
        val plmn = o.reqString("plmn")
        val rat = o.reqString("rat")
        val cellId = o.reqLong("cellId")
        val band = o.reqString("band")
        val firstSeen = o.reqLong("firstSeen")
        val lastSeen = o.reqLong("lastSeen")
        val visits = o.reqInt("visits")
        val labelsEl = o.get("simLabels") ?: error("Missing simLabels")
        require(labelsEl.isJsonArray) { "simLabels must be array" }
        val labelsArr = labelsEl.asJsonArray
        val simLabels = LinkedHashSet<String>(labelsArr.size())
        for (i in 0 until labelsArr.size()) {
            val el = labelsArr[i]
            require(!el.isJsonNull && el.isJsonPrimitive) { "Bad simLabel" }
            simLabels.add(el.asString)
        }
        return VisitedCell(
            key = key,
            plmn = plmn,
            rat = rat,
            cellId = cellId,
            band = band,
            pci = o.optInt("pci"),
            arfcn = o.optInt("arfcn"),
            firstSeen = firstSeen,
            lastSeen = lastSeen,
            bestRsrp = o.optInt("bestRsrp"),
            visits = visits,
            simLabels = simLabels,
            note = o.optString("note") ?: "",
            modifiedAt = o.optLong("modifiedAt") ?: lastSeen,
            gnbOrEnb = o.optLong("gnbOrEnb"),
            sectorId = o.optInt("sectorId"),
        )
    }

    fun encodeCellDayJson(d: CellDay): String = buildString(96) {
        append("{\"cell\":\"").append(escapeJson(d.cellKey)).append('"')
        append(",\"day\":").append(d.day)
        append(",\"firstT\":").append(d.firstT)
        append(",\"lastT\":").append(d.lastT)
        d.bestRsrp?.let { append(",\"bestRsrp\":").append(it) }
        append('}')
    }

    fun parseCellDayJson(o: JsonObject): CellDay =
        CellDay(o.reqString("cell"), o.reqLong("day"), o.reqLong("firstT"), o.reqLong("lastT"), o.optInt("bestRsrp"))

    fun encodeSiteLabelJson(l: SiteLabel): String = buildString(96) {
        append("{\"site\":\"").append(escapeJson(l.siteKey)).append('"')
        append(",\"name\":\"").append(escapeJson(l.name)).append('"')
        append(",\"note\":\"").append(escapeJson(l.note)).append('"')
        append(",\"modifiedAt\":").append(l.modifiedAt).append('}')
    }

    fun parseSiteLabelJson(o: JsonObject): SiteLabel =
        SiteLabel(o.reqString("site"), o.optString("name").orEmpty(), o.optString("note").orEmpty(), o.reqLong("modifiedAt"))

    fun encodeVisitedSiteJson(s: VisitedSite): String = buildString(384) {
        append('{')
        append("\"key\":\"").append(escapeJson(s.key)).append('"')
        append(",\"plmn\":\"").append(escapeJson(s.plmn)).append('"')
        append(",\"rat\":\"").append(escapeJson(s.rat)).append('"')
        append(",\"siteId\":").append(s.siteId)
        append(",\"count\":").append(s.count)
        append(",\"sumW\":").append(s.sumW)
        append(",\"sumWLat\":").append(s.sumWLat)
        append(",\"sumWLon\":").append(s.sumWLon)
        append(",\"m2Lat\":").append(s.m2Lat)
        append(",\"m2Lon\":").append(s.m2Lon)
        append(",\"minLat\":").append(s.minLat)
        append(",\"maxLat\":").append(s.maxLat)
        append(",\"minLon\":").append(s.minLon)
        append(",\"maxLon\":").append(s.maxLon)
        append(",\"bestRsrp\":").append(s.bestRsrp)
        append(",\"bestRsrpLat\":").append(s.bestRsrpLat)
        append(",\"bestRsrpLon\":").append(s.bestRsrpLon)
        append(",\"firstObservedAt\":").append(s.firstObservedAt)
        append(",\"lastObservedAt\":").append(s.lastObservedAt)
        append(",\"lastObsLat\":").append(s.lastObsLat)
        append(",\"lastObsLon\":").append(s.lastObsLon)
        append(",\"taSamples\":").append(encodeTaSamplesJson(s.taSamples))
        append('}')
    }

    fun parseVisitedSiteJson(o: JsonObject): VisitedSite {
        val count = o.reqInt("count")
        val sumW = o.reqDouble("sumW")
        val sumWLat = o.reqDouble("sumWLat")
        val sumWLon = o.reqDouble("sumWLon")
        val m2Lat = o.optDouble("m2Lat") ?: 0.0
        val m2Lon = o.optDouble("m2Lon") ?: 0.0
        val minLat = o.reqDouble("minLat")
        val maxLat = o.reqDouble("maxLat")
        val minLon = o.reqDouble("minLon")
        val maxLon = o.reqDouble("maxLon")
        val bestRsrpLat = o.reqDouble("bestRsrpLat")
        val bestRsrpLon = o.reqDouble("bestRsrpLon")
        val lastObsLat = o.optDouble("lastObsLat") ?: bestRsrpLat
        val lastObsLon = o.optDouble("lastObsLon") ?: bestRsrpLon
        val doubles = doubleArrayOf(
            sumW, sumWLat, sumWLon, m2Lat, m2Lon,
            minLat, maxLat, minLon, maxLon,
            bestRsrpLat, bestRsrpLon, lastObsLat, lastObsLon,
        )
        require(count > 0 && sumW > 0.0 && doubles.all { it.isFinite() }) { "Invalid site accumulators" }
        val taEl = o.get("taSamples")
        val taSamples = when {
            taEl == null || taEl.isJsonNull -> emptyList()
            taEl.isJsonArray -> parseTaSamplesArray(taEl.asJsonArray)
            else -> error("taSamples must be array")
        }
        return VisitedSite(
            key = o.reqString("key"),
            plmn = o.reqString("plmn"),
            rat = o.reqString("rat"),
            siteId = o.reqLong("siteId"),
            count = count,
            sumW = sumW,
            sumWLat = sumWLat,
            sumWLon = sumWLon,
            m2Lat = m2Lat.coerceAtLeast(0.0),
            m2Lon = m2Lon.coerceAtLeast(0.0),
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            bestRsrp = o.reqInt("bestRsrp"),
            bestRsrpLat = bestRsrpLat,
            bestRsrpLon = bestRsrpLon,
            firstObservedAt = o.reqLong("firstObservedAt"),
            lastObservedAt = o.reqLong("lastObservedAt"),
            lastObsLat = lastObsLat,
            lastObsLon = lastObsLon,
            taSamples = taSamples,
        )
    }

    /**
     * Parses a legacy visits JSON file strictly; throws if the JSON is malformed or any
     * entry in `"cells"` / `"sites"` cannot be decoded. Duplicate keys within the same file are
     * merged via [VisitedCell.merge] / [VisitedSite.merge].
     */
    fun parseLegacyVisitsJson(raw: String): ParsedVisitsFile {
        val elem = JsonParser.parseString(raw)
        require(elem.isJsonObject) { "Expected JSON object" }
        val root = elem.asJsonObject
        val cells = LinkedHashMap<String, VisitedCell>()
        val cellsEl = root.get("cells")
        if (cellsEl != null && !cellsEl.isJsonNull) {
            require(cellsEl.isJsonArray) { "cells must be array" }
            val arr = cellsEl.asJsonArray
            for (i in 0 until arr.size()) {
                val item = arr[i]
                require(item.isJsonObject) { "cell entry must be object" }
                val cell = parseVisitedCellJson(item.asJsonObject)
                cells[cell.key] = cells[cell.key]?.merge(cell) ?: cell
            }
        }
        val sites = LinkedHashMap<String, VisitedSite>()
        val sitesEl = root.get("sites")
        if (sitesEl != null && !sitesEl.isJsonNull) {
            require(sitesEl.isJsonArray) { "sites must be array" }
            val arr = sitesEl.asJsonArray
            for (i in 0 until arr.size()) {
                val item = arr[i]
                require(item.isJsonObject) { "site entry must be object" }
                val site = parseVisitedSiteJson(item.asJsonObject)
                sites[site.key] = sites[site.key]?.merge(site) ?: site
            }
        }
        return ParsedVisitsFile(cells.values.toList(), sites.values.toList())
    }

    // ---- snapshots ------------------------------------------------------------------------

    fun encodePortableSnapshotJson(p: PortableSnapshotRecord): String = buildString(384) {
        val r = p.record
        append('{')
        append("\"t\":").append(r.t)
        append(",\"filePath\":\"").append(escapeJson(r.filePath)).append('"')
        val lat = r.lat?.takeIf { it.isFinite() }
        val lon = r.lon?.takeIf { it.isFinite() }
        if (lat != null && lon != null) {
            append(",\"lat\":").append(lat).append(",\"lon\":").append(lon)
        }
        r.subId?.let { append(",\"subId\":").append(it) }
        r.simLabel?.let { append(",\"simLabel\":\"").append(escapeJson(it)).append('"') }
        r.rat?.let { append(",\"rat\":\"").append(escapeJson(it)).append('"') }
        r.band?.let { append(",\"band\":\"").append(escapeJson(it)).append('"') }
        r.pci?.let { append(",\"pci\":").append(it) }
        r.cellId?.let { append(",\"cellId\":").append(it) }
        r.rsrp?.let { append(",\"rsrp\":").append(it) }
        r.sinr?.let { append(",\"sinr\":").append(it) }
        append(",\"servingSummary\":\"").append(escapeJson(r.servingSummary)).append('"')
        p.sessionStartT?.let { append(",\"sessionStartT\":").append(it) }
        p.sessionEndT?.let { append(",\"sessionEndT\":").append(it) }
        p.sessionKind?.let { append(",\"sessionKind\":\"").append(escapeJson(it.dbValue)).append('"') }
        p.sessionSubId?.let { append(",\"sessionSubId\":").append(it) }
        r.detailJson?.let { append(",\"detailJson\":\"").append(escapeJson(it)).append('"') }
        append('}')
    }

    fun parsePortableSnapshotJson(o: JsonObject): PortableSnapshotRecord {
        val t = o.reqLong("t")
        val filePath = o.reqString("filePath")
        require(filePath.isNotBlank()) { "Blank filePath" }
        val record = SnapshotRecord(
            t = t,
            filePath = filePath,
            lat = o.optDouble("lat")?.takeIf { it.isFinite() },
            lon = o.optDouble("lon")?.takeIf { it.isFinite() },
            subId = o.optInt("subId"),
            simLabel = o.optString("simLabel")?.takeIf { it.isNotEmpty() },
            rat = o.optString("rat")?.takeIf { it.isNotEmpty() },
            band = o.optString("band")?.takeIf { it.isNotEmpty() },
            pci = o.optInt("pci"),
            cellId = o.optLong("cellId"),
            rsrp = o.optInt("rsrp"),
            sinr = o.optInt("sinr"),
            servingSummary = o.optString("servingSummary") ?: "",
            sessionId = null,
            detailJson = o.optString("detailJson"),
        )
        return PortableSnapshotRecord(
            record = record,
            sessionStartT = o.optLong("sessionStartT"),
            sessionEndT = o.optLong("sessionEndT"),
            sessionKind = o.optString("sessionKind")?.let { SessionKind.fromDb(it) },
            sessionSubId = o.optInt("sessionSubId"),
        )
    }

    /**
     * Parses a legacy per-snapshot `.json` sidecar produced by `SnapshotWriter.toJson` into a
     * [SnapshotRecord] referencing [filePath]. Throws if the JSON is malformed or lacks a valid
     * positive `takenAt`.
     */
    fun parseLegacySnapshotSidecar(raw: String, filePath: String, fallbackName: String): SnapshotRecord {
        val elem = JsonParser.parseString(raw)
        require(elem.isJsonObject) { "Expected snapshot JSON object" }
        val root = elem.asJsonObject
        val takenAt = root.reqLong("takenAt")
        require(takenAt > 0L) { "Invalid takenAt" }

        val sim = root.get("sim")?.takeIf { it.isJsonObject }?.asJsonObject
        val loc = root.get("location")?.takeIf { it.isJsonObject }?.asJsonObject
        val serving = root.get("serving")?.takeIf { it.isJsonObject }?.asJsonObject

        val rat = serving?.optString("rat")?.takeIf { it.isNotEmpty() }
        val band = serving?.let { formatBandFromSidecar(rat ?: "—", it.get("bands")) }
        val pci = serving?.optInt("pci")
        val cellId = serving?.optLong("cellId")
        val rsrp = serving?.optInt("rsrp")
        val sinr = serving?.optInt("sinr")
        val summary = formatServingSummary(rat, band, pci, fallbackName)

        return SnapshotRecord(
            t = takenAt,
            filePath = filePath,
            lat = loc?.optDouble("lat")?.takeIf { it.isFinite() },
            lon = loc?.optDouble("lon")?.takeIf { it.isFinite() },
            subId = sim?.optInt("subId"),
            simLabel = sim?.optString("label")?.takeIf { it.isNotEmpty() },
            rat = rat,
            band = band,
            pci = pci,
            cellId = cellId,
            rsrp = rsrp,
            sinr = sinr,
            servingSummary = summary,
            sessionId = root.optLong("sessionId"),
            detailJson = raw.trim(),
        )
    }

    /** Formats a minimal JSON export payload when a snapshot row has no stored `detailJson`. */
    fun fallbackSnapshotJson(r: SnapshotRecord): String = buildString(256) {
        append("{\n")
        append("  \"takenAt\": ").append(r.t)
        if (r.subId != null || r.simLabel != null) {
            append(",\n  \"sim\": {")
            var first = true
            r.subId?.let {
                append("\"subId\": ").append(it)
                first = false
            }
            r.simLabel?.let {
                if (!first) append(", ")
                append("\"label\": \"").append(escapeJson(it)).append('"')
            }
            append('}')
        }
        if (r.rat != null || r.pci != null || r.cellId != null || r.rsrp != null || r.sinr != null) {
            append(",\n  \"serving\": {")
            var first = true
            fun field(k: String, v: String) {
                if (!first) append(", ")
                first = false
                append('"').append(k).append("\": ").append(v)
            }
            r.rat?.let { field("rat", "\"${escapeJson(it)}\"") }
            r.band?.let { field("band", "\"${escapeJson(it)}\"") }
            r.pci?.let { field("pci", it.toString()) }
            r.cellId?.let { field("cellId", it.toString()) }
            r.rsrp?.let { field("rsrp", it.toString()) }
            r.sinr?.let { field("sinr", it.toString()) }
            append('}')
        }
        val lat = r.lat?.takeIf { it.isFinite() }
        val lon = r.lon?.takeIf { it.isFinite() }
        if (lat != null && lon != null) {
            append(",\n  \"location\": {\"lat\": ").append(lat).append(", \"lon\": ").append(lon).append('}')
        }
        append("\n}\n")
    }

    fun formatServingSummary(rat: String?, band: String?, pci: Int?, fallbackName: String): String {
        if (rat == null && band == null && pci == null) return fallbackName
        val r = rat ?: "—"
        val b = band?.ifEmpty { "—" } ?: "—"
        val p = pci?.toString() ?: "—"
        return "$r $b · PCI $p"
    }

    /** Extracts a timestamp from a `cellscope-yyyyMMdd-HHmmss.png` filename, or returns [fallbackMs]. */
    fun timestampFromSnapshotName(
        fileName: String,
        fallbackMs: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): Long {
        val m = SNAPSHOT_STAMP_RE.find(fileName) ?: return fallbackMs
        val (y, mo, d, h, mi, s) = m.destructured
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
            timeZone = tz
            isLenient = false
        }
        return runCatching { fmt.parse("$y$mo$d-$h$mi$s")?.time }.getOrNull() ?: fallbackMs
    }

    private fun formatBandFromSidecar(rat: String, bandsEl: JsonElement?): String {
        if (bandsEl == null || !bandsEl.isJsonArray) return "—"
        val arr = bandsEl.asJsonArray
        if (arr.size() == 0) return "—"
        val nums = (0 until arr.size()).mapNotNull { arr[it].optInt() }
        if (nums.isEmpty()) return "—"
        return when (rat) {
            "NR" -> nums.joinToString("/") { "n$it" }
            "LTE" -> nums.joinToString("/") { "B$it" }
            else -> nums.joinToString("/")
        }
    }

    // ---- Gson helpers ---------------------------------------------------------------------

    private fun JsonObject.reqString(key: String): String {
        val el = get(key) ?: error("Missing $key")
        require(!el.isJsonNull && el.isJsonPrimitive) { "Invalid $key" }
        return el.asString
    }

    private fun JsonObject.reqInt(key: String): Int {
        val el = get(key) ?: error("Missing $key")
        require(!el.isJsonNull && el.isJsonPrimitive && el.asJsonPrimitive.isNumber) { "Invalid int $key" }
        return el.asInt
    }

    private fun JsonObject.reqLong(key: String): Long {
        val el = get(key) ?: error("Missing $key")
        require(!el.isJsonNull && el.isJsonPrimitive && el.asJsonPrimitive.isNumber) { "Invalid long $key" }
        return el.asLong
    }

    private fun JsonObject.reqDouble(key: String): Double {
        val el = get(key) ?: error("Missing $key")
        require(!el.isJsonNull && el.isJsonPrimitive && el.asJsonPrimitive.isNumber) { "Invalid double $key" }
        return el.asDouble
    }

    private fun JsonObject.optString(key: String): String? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive) null else el.asString
    }

    private fun JsonObject.optInt(key: String): Int? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive || !el.asJsonPrimitive.isNumber) null else el.asInt
    }

    private fun JsonObject.optLong(key: String): Long? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive || !el.asJsonPrimitive.isNumber) null else el.asLong
    }

    private fun JsonObject.optDouble(key: String): Double? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive || !el.asJsonPrimitive.isNumber) null else el.asDouble
    }

    private fun JsonObject.optBoolean(key: String): Boolean? {
        val el = get(key) ?: return null
        return if (el.isJsonNull || !el.isJsonPrimitive || !el.asJsonPrimitive.isBoolean) null else el.asBoolean
    }

    private fun JsonElement.optInt(): Int? =
        if (isJsonNull || !isJsonPrimitive || !asJsonPrimitive.isNumber) null else asInt

    private fun JsonElement.optDouble(): Double? =
        if (isJsonNull || !isJsonPrimitive || !asJsonPrimitive.isNumber) null else asDouble
}
