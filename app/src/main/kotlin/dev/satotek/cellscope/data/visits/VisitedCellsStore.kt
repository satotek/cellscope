package dev.satotek.cellscope.data.visits

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import dev.satotek.cellscope.data.model.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class VisitedCellsStore(context: Context) {
    private val dir = File(context.getExternalFilesDir(null), "visits")
    private val file get() = AtomicFile(File(dir, "visited-cells.json"))
    private val mutex = Mutex()
    private val _entries = MutableStateFlow<List<VisitedCell>>(emptyList())
    val entries: StateFlow<List<VisitedCell>> = _entries
    private val _sites = MutableStateFlow<List<VisitedSite>>(emptyList())
    val sites: StateFlow<List<VisitedSite>> = _sites
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed
    private var loaded = false
    private var lastKey: String? = null
    private var lastSample: Pair<String, Long>? = null

    suspend fun reload() = withContext(Dispatchers.IO) { mutex.withLock {
        loaded = false
        runCatching { loadLocked() }.onFailure { _failed.value = true }
    } }

    private fun loadLocked() {
        if (loaded) return
        val merged = linkedMapOf<String, VisitedCell>()
        val mergedSites = linkedMapOf<String, VisitedSite>()
        // Restore may add a second archive file. Merge identities rather than duplicating cells.
        dir.listFiles()?.filter { it.name.endsWith(".json") }?.forEach { input ->
            val root = JSONObject(AtomicFile(input).openRead().bufferedReader().use { it.readText() })
            val rows = root.optJSONArray("cells")
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val o = rows.getJSONObject(i)
                    val labels = o.getJSONArray("simLabels")
                    val entry = VisitedCell(
                        key = o.getString("key"),
                        plmn = o.getString("plmn"),
                        rat = o.getString("rat"),
                        cellId = o.getLong("cellId"),
                        band = o.getString("band"),
                        pci = o.optIntOrNull("pci"),
                        arfcn = o.optIntOrNull("arfcn"),
                        firstSeen = o.getLong("firstSeen"),
                        lastSeen = o.getLong("lastSeen"),
                        bestRsrp = o.optIntOrNull("bestRsrp"),
                        visits = o.getInt("visits"),
                        simLabels = (0 until labels.length()).map { labels.getString(it) }.toSet(),
                        note = o.optString("note", ""),
                        modifiedAt = o.optLong("modifiedAt", o.getLong("lastSeen")),
                        gnbOrEnb = o.optLongOrNull("gnbOrEnb"),
                        sectorId = o.optIntOrNull("sectorId"),
                    )
                    merged[entry.key] = merged[entry.key]?.merge(entry) ?: entry
                }
            }
            val siteRows = root.optJSONArray("sites")
            if (siteRows != null) {
                for (i in 0 until siteRows.length()) {
                    val parsed = parseSite(siteRows.optJSONObject(i) ?: continue) ?: continue
                    mergedSites[parsed.key] = mergedSites[parsed.key]?.merge(parsed) ?: parsed
                }
            }
        }
        _entries.value = merged.values.sortedByDescending { it.lastSeen }
        _sites.value = mergedSites.values.sortedByDescending { it.lastObservedAt }
        loaded = true
        _failed.value = false
    }

    /** Only the selected SIM's fresh, registered cell is recorded; neighbours are not visits. */
    suspend fun observe(s: Snapshot) = withContext(Dispatchers.IO) { mutex.withLock {
        runCatching {
            loadLocked()
            val c = s.serving
            val age = c?.let { SystemClock.elapsedRealtimeNanos() - it.timestampNanos }
            if (c?.cellId == null || s.sim == null || s.network.serviceState != "IN_SERVICE" ||
                age == null || age !in 0L until 30_000_000_000L || c.timestampNanos <= 0 || c.mcc == null || c.mnc == null) {
                lastKey = null
                return@runCatching
            }
            val plmn = "${c.mcc}-${c.mnc}"
            val key = "$plmn:${c.rat.name}:${c.cellId}"
            val token = key to c.timestampNanos
            if (lastSample == token && lastKey == key) return@runCatching
            val now = System.currentTimeMillis()
            val old = _entries.value.firstOrNull { it.key == key }
            val next = VisitedCell(
                key = key,
                plmn = plmn,
                rat = c.rat.name,
                cellId = c.cellId,
                band = c.bandLabel,
                pci = c.pci,
                arfcn = c.arfcn,
                firstSeen = old?.firstSeen ?: now,
                lastSeen = now,
                bestRsrp = listOfNotNull(old?.bestRsrp, c.rsrp).maxOrNull(),
                visits = (old?.visits ?: 0) + if (lastKey != key) 1 else 0,
                simLabels = old?.simLabels.orEmpty() + s.sim.label,
                note = old?.note.orEmpty(),
                modifiedAt = now,
                gnbOrEnb = c.gnbOrEnb ?: old?.gnbOrEnb,
                sectorId = c.sectorId ?: old?.sectorId,
            )
            val rows = (listOf(next) + _entries.value.filterNot { it.key == key }).sortedByDescending { it.lastSeen }
            val nextSites = updateSites(
                current = _sites.value,
                plmn = plmn,
                rat = c.rat.name,
                siteId = c.gnbOrEnb,
                location = s.location,
                accuracyM = s.locationAccuracyM,
                rsrp = c.rsrp,
                taDistanceM = c.taDistanceMeters,
                nowMs = now,
            )
            saveLocked(rows, nextSites)
            _entries.value = rows
            _sites.value = nextSites
            lastKey = key; lastSample = token
            _failed.value = false
        }.onFailure { _failed.value = true }
    } }

    private fun updateSites(
        current: List<VisitedSite>,
        plmn: String,
        rat: String,
        siteId: Long?,
        location: Pair<Double, Double>?,
        accuracyM: Float?,
        rsrp: Int?,
        taDistanceM: Double?,
        nowMs: Long,
    ): List<VisitedSite> {
        if (siteId == null || location == null) return current
        val (lat, lon) = location
        if (!SiteLocationEstimator.isUsableFix(lat, lon, accuracyM, rsrp)) return current
        val siteKey = VisitedSite.keyOf(plmn, rat, siteId)
        val existing = current.firstOrNull { it.key == siteKey }
        val updated = when {
            SiteLocationEstimator.shouldRecordObservation(existing, nowMs, lat, lon) ->
                SiteLocationEstimator.recordObservation(existing, plmn, rat, siteId, lat, lon, rsrp!!, taDistanceM, nowMs)
            existing != null && taDistanceM != null &&
                (existing.taSamples.isEmpty() || nowMs - existing.lastObservedAt >= SiteLocationEstimator.MIN_OBS_INTERVAL_MS) ->
                SiteLocationEstimator.addTaOnly(existing, lat, lon, taDistanceM)
            else -> return current
        }
        if (updated == existing) return current
        return (listOf(updated) + current.filterNot { it.key == siteKey }).sortedByDescending { it.lastObservedAt }
    }

    suspend fun setNote(key: String, note: String) = withContext(Dispatchers.IO) { mutex.withLock {
        runCatching {
            loadLocked()
            val rows = _entries.value.map { if (it.key == key) it.copy(note = note.trim(), modifiedAt = System.currentTimeMillis()) else it }
            saveLocked(rows, _sites.value)
            _entries.value = rows
            _failed.value = false
        }.onFailure { _failed.value = true }
    } }

    private fun saveLocked(rows: List<VisitedCell>, sites: List<VisitedSite>) {
        dir.mkdirs()
        val json = JSONObject()
            .put("format", 1)
            .put("cells", JSONArray().apply {
                rows.forEach { e -> put(JSONObject().apply {
                    put("key", e.key); put("plmn", e.plmn); put("rat", e.rat); put("cellId", e.cellId)
                    put("band", e.band); put("pci", e.pci); put("arfcn", e.arfcn)
                    put("firstSeen", e.firstSeen); put("lastSeen", e.lastSeen); put("bestRsrp", e.bestRsrp)
                    put("visits", e.visits); put("simLabels", JSONArray(e.simLabels.toList())); put("note", e.note)
                    put("modifiedAt", e.modifiedAt)
                    if (e.gnbOrEnb != null) put("gnbOrEnb", e.gnbOrEnb)
                    if (e.sectorId != null) put("sectorId", e.sectorId)
                }) }
            })
            .put("sites", JSONArray().apply {
                sites.forEach { s -> put(siteToJson(s)) }
            })
        val out = file.startWrite()
        try { out.write(json.toString().toByteArray()); file.finishWrite(out) }
        catch (e: Exception) { file.failWrite(out); throw e }
    }

    private fun siteToJson(s: VisitedSite): JSONObject = JSONObject().apply {
        put("key", s.key)
        put("plmn", s.plmn)
        put("rat", s.rat)
        put("siteId", s.siteId)
        put("count", s.count)
        put("sumW", s.sumW)
        put("sumWLat", s.sumWLat)
        put("sumWLon", s.sumWLon)
        put("m2Lat", s.m2Lat)
        put("m2Lon", s.m2Lon)
        put("minLat", s.minLat)
        put("maxLat", s.maxLat)
        put("minLon", s.minLon)
        put("maxLon", s.maxLon)
        put("bestRsrp", s.bestRsrp)
        put("bestRsrpLat", s.bestRsrpLat)
        put("bestRsrpLon", s.bestRsrpLon)
        put("firstObservedAt", s.firstObservedAt)
        put("lastObservedAt", s.lastObservedAt)
        put("lastObsLat", s.lastObsLat)
        put("lastObsLon", s.lastObsLon)
        put("taSamples", JSONArray().apply {
            s.taSamples.forEach { t ->
                put(JSONArray().put(t.lat).put(t.lon).put(t.distanceM))
            }
        })
    }

    private fun parseSite(o: JSONObject): VisitedSite? = runCatching {
        val count = o.getInt("count")
        val sumW = o.getDouble("sumW")
        val sumWLat = o.getDouble("sumWLat")
        val sumWLon = o.getDouble("sumWLon")
        val m2Lat = o.optDouble("m2Lat", 0.0)
        val m2Lon = o.optDouble("m2Lon", 0.0)
        val minLat = o.getDouble("minLat")
        val maxLat = o.getDouble("maxLat")
        val minLon = o.getDouble("minLon")
        val maxLon = o.getDouble("maxLon")
        val bestRsrpLat = o.getDouble("bestRsrpLat")
        val bestRsrpLon = o.getDouble("bestRsrpLon")
        val lastObsLat = o.optDouble("lastObsLat", bestRsrpLat)
        val lastObsLon = o.optDouble("lastObsLon", bestRsrpLon)
        val doubles = doubleArrayOf(
            sumW, sumWLat, sumWLon, m2Lat, m2Lon,
            minLat, maxLat, minLon, maxLon,
            bestRsrpLat, bestRsrpLon, lastObsLat, lastObsLon,
        )
        if (count <= 0 || sumW <= 0.0 || doubles.any { !it.isFinite() }) return null
        val taArray = o.optJSONArray("taSamples")
        val taSamples = buildList {
            if (taArray != null) {
                for (j in 0 until taArray.length()) {
                    val row = taArray.optJSONArray(j) ?: continue
                    if (row.length() < 3) continue
                    val lat = row.optDouble(0, Double.NaN)
                    val lon = row.optDouble(1, Double.NaN)
                    val dist = row.optDouble(2, Double.NaN)
                    if (lat.isFinite() && lon.isFinite() && dist.isFinite() &&
                        dist in 0.0..SiteLocationEstimator.MAX_TA_DISTANCE_M
                    ) {
                        add(TaSample(lat, lon, dist))
                    }
                }
            }
        }
        VisitedSite(
            key = o.getString("key"),
            plmn = o.getString("plmn"),
            rat = o.getString("rat"),
            siteId = o.getLong("siteId"),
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
            bestRsrp = o.getInt("bestRsrp"),
            bestRsrpLat = bestRsrpLat,
            bestRsrpLon = bestRsrpLon,
            firstObservedAt = o.getLong("firstObservedAt"),
            lastObservedAt = o.getLong("lastObservedAt"),
            lastObsLat = lastObsLat,
            lastObsLon = lastObsLon,
            taSamples = taSamples.take(SiteLocationEstimator.MAX_TA_SAMPLES),
        )
    }.getOrNull()

    private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) getInt(key) else null
    private fun JSONObject.optLongOrNull(key: String): Long? = if (has(key) && !isNull(key)) getLong(key) else null
}
