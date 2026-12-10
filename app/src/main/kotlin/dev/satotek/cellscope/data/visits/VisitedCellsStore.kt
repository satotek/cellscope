package dev.satotek.cellscope.data.visits

import android.os.SystemClock
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.storage.MeasurementDb
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The live-visit feed the engine writes into; fakes keep the engine tests off SQLite. */
interface VisitedCellsSink {
    suspend fun reload()

    /**
     * Records [s] as seen at [elapsedNanos] and [wallMs]. A sample held back for its location
     * passes the time it was taken, so its cell does not look stale for having waited.
     */
    suspend fun observe(s: Snapshot, elapsedNanos: Long? = null, wallMs: Long? = null)
}

/**
 * SQLite-backed store of visited serving cells (`visited_cells`) and per-site location aggregates
 * (`visited_sites`). Live observations and note edits upsert only the changed row(s) rather than
 * rewriting the full ledger.
 */
class VisitedCellsStore(
    private val db: MeasurementDb,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsedRealtimeNanos: () -> Long = SystemClock::elapsedRealtimeNanos,
) : VisitedCellsSink {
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

    override suspend fun reload(): Unit = withContext(ioDispatcher) {
        mutex.withLock {
            loaded = false
            runCatching { loadLocked() }.onFailure { _failed.value = true }
        }
    }

    private fun loadLocked() {
        if (loaded) return
        _entries.value = db.listVisitedCells()
        _sites.value = db.listVisitedSites()
        loaded = true
        _failed.value = false
    }

    /** Only the selected SIM's fresh, registered cell is recorded; neighbours are not visits. */
    override suspend fun observe(s: Snapshot, elapsedNanos: Long?, wallMs: Long?): Unit = withContext(ioDispatcher) {
        mutex.withLock {
            runCatching {
                loadLocked()
                val c = s.serving
                val age = c?.let { (elapsedNanos ?: elapsedRealtimeNanos()) - it.timestampNanos }
                if (c?.cellId == null || s.sim == null || s.network.serviceState != "IN_SERVICE" ||
                    age == null || age !in 0L until 30_000_000_000L || c.timestampNanos <= 0 || c.mcc == null || c.mnc == null
                ) {
                    lastKey = null
                    return@runCatching
                }
                val plmn = "${c.mcc}-${c.mnc}"
                val key = "$plmn:${c.rat.name}:${c.cellId}"
                val token = key to c.timestampNanos
                if (lastSample == token && lastKey == key) return@runCatching
                val now = wallMs ?: clock()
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
                val changedSite = computeUpdatedSite(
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
                db.upsertVisitObservation(next, changedSite)
                _entries.value = (listOf(next) + _entries.value.filterNot { it.key == key })
                    .sortedByDescending { it.lastSeen }
                if (changedSite != null) {
                    _sites.value = (listOf(changedSite) + _sites.value.filterNot { it.key == changedSite.key })
                        .sortedByDescending { it.lastObservedAt }
                }
                lastKey = key
                lastSample = token
                _failed.value = false
            }.onFailure { _failed.value = true }
        }
    }

    private fun computeUpdatedSite(
        current: List<VisitedSite>,
        plmn: String,
        rat: String,
        siteId: Long?,
        location: Pair<Double, Double>?,
        accuracyM: Float?,
        rsrp: Int?,
        taDistanceM: Double?,
        nowMs: Long,
    ): VisitedSite? {
        if (siteId == null || location == null) return null
        val (lat, lon) = location
        if (!SiteLocationEstimator.isUsableFix(lat, lon, accuracyM, rsrp)) return null
        val siteKey = VisitedSite.keyOf(plmn, rat, siteId)
        val existing = current.firstOrNull { it.key == siteKey }
        val updated = when {
            SiteLocationEstimator.shouldRecordObservation(existing, nowMs, lat, lon) ->
                SiteLocationEstimator.recordObservation(existing, plmn, rat, siteId, lat, lon, rsrp!!, taDistanceM, nowMs)

            existing != null && taDistanceM != null &&
                (existing.taSamples.isEmpty() || nowMs - existing.lastObservedAt >= SiteLocationEstimator.MIN_OBS_INTERVAL_MS) ->
                SiteLocationEstimator.addTaOnly(existing, lat, lon, taDistanceM)

            else -> return null
        }
        return if (updated == existing) null else updated
    }

    suspend fun setNote(key: String, note: String) = withContext(ioDispatcher) {
        mutex.withLock {
            runCatching {
                loadLocked()
                val trimmed = note.trim()
                val now = clock()
                if (db.updateVisitedCellNote(key, trimmed, now)) {
                    _entries.value = _entries.value.map {
                        if (it.key == key) it.copy(note = trimmed, modifiedAt = now) else it
                    }
                }
                _failed.value = false
            }.onFailure { _failed.value = true }
        }
    }
}
