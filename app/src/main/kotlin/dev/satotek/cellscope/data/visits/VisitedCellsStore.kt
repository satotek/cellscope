package dev.satotek.cellscope.data.visits

import android.os.SystemClock
import dev.satotek.cellscope.data.model.CellEntry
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
 * SQLite-backed store of visited serving cells (`visited_cells`), per-site location aggregates
 * (`visited_sites`), the days each cell was used (`cell_days`) and the user's names for sites
 * (`site_labels`). Live observations and edits upsert only the changed row(s) rather than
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
    private val _labels = MutableStateFlow<Map<String, SiteLabel>>(emptyMap())
    val labels: StateFlow<Map<String, SiteLabel>> = _labels
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed
    private var loaded = false

    // By key, since the lists are looked up on every sample and hold thousands of rows.
    private val cellsByKey = HashMap<String, VisitedCell>()
    private val sitesByKey = HashMap<String, VisitedSite>()

    /** The cell each SIM was last recorded on; staying on it is one visit. */
    private val lastKeys = HashMap<Int, String>()
    private val lastSamples = HashMap<Int, Pair<String, Long>>()
    private val lastStandbyWrites = HashMap<Int, Long>()

    override suspend fun reload(): Unit = withContext(ioDispatcher) {
        mutex.withLock {
            loaded = false
            runCatching { loadLocked() }.onFailure { _failed.value = true }
        }
    }

    private fun loadLocked() {
        if (loaded) return
        val cells = db.listVisitedCells()
        val sites = db.listVisitedSites()
        cellsByKey.clear()
        cells.associateByTo(cellsByKey) { it.key }
        sitesByKey.clear()
        sites.associateByTo(sitesByKey) { it.key }
        _entries.value = cells
        _sites.value = sites
        _labels.value = db.listSiteLabels().associateBy { it.siteKey }
        loaded = true
        _failed.value = false
    }

    /**
     * Records the registered cell of the selected SIM and of each standby SIM. Neighbours are not
     * visits. The standby cells are what the engine reads for its samples anyway, so they cost no
     * scan of their own.
     */
    override suspend fun observe(s: Snapshot, elapsedNanos: Long?, wallMs: Long?): Unit = withContext(ioDispatcher) {
        mutex.withLock {
            runCatching {
                loadLocked()
                val now = wallMs ?: clock()
                observeSelected(s, elapsedNanos ?: elapsedRealtimeNanos(), now)
                observeStandby(s, now)
                _failed.value = false
            }.onFailure { _failed.value = true }
        }
    }

    private fun observeSelected(s: Snapshot, elapsedNanos: Long, now: Long) {
        val sim = s.sim
        if (sim == null) {
            lastKeys.clear()
            return
        }
        val c = s.serving
        val key = c?.let(::keyOf)
        if (c == null || key == null || s.network.serviceState != "IN_SERVICE" ||
            c.timestampNanos <= 0 || elapsedNanos - c.timestampNanos !in 0L until 30_000_000_000L
        ) {
            lastKeys.remove(sim.subId)
            return
        }
        val token = key to c.timestampNanos
        if (lastSamples[sim.subId] == token && lastKeys[sim.subId] == key) return
        record(s, sim.subId, sim.label, key, c, c.rsrp, now)
        lastSamples[sim.subId] = token
    }

    private fun observeStandby(s: Snapshot, now: Long) {
        for (sim in s.sims) {
            if (sim.subId == s.sim?.subId) continue
            val sum = s.simSummaries[sim.subId]
            val c = sum?.cell
            val key = c?.let(::keyOf)
            if (sum == null || c == null || key == null || sum.service != "IN_SERVICE") {
                lastKeys.remove(sim.subId)
                continue
            }
            // A registration carries no time of its own, so an unchanged cell cannot be told from a
            // repeated reading; it is written now and then instead of on every tick.
            val sinceWrite = now - (lastStandbyWrites[sim.subId] ?: Long.MIN_VALUE / 2)
            if (lastKeys[sim.subId] == key && sinceWrite in 0L until STANDBY_WRITE_MS) continue
            record(s, sim.subId, sim.label, key, c, sum.rsrp, now)
            lastStandbyWrites[sim.subId] = now
        }
    }

    private fun keyOf(c: CellEntry): String? =
        if (c.cellId == null || c.mcc == null || c.mnc == null) null else "${c.mcc}-${c.mnc}:${c.rat.name}:${c.cellId}"

    private fun record(s: Snapshot, subId: Int, simLabel: String, key: String, c: CellEntry, rsrp: Int?, now: Long) {
        val plmn = "${c.mcc}-${c.mnc}"
        val old = cellsByKey[key]
        val next = VisitedCell(
            key = key,
            plmn = plmn,
            rat = c.rat.name,
            cellId = c.cellId!!,
            // A standby SIM's registration may name the cell without its band or PCI.
            band = if (c.bandLabel == "—") old?.band ?: c.bandLabel else c.bandLabel,
            pci = c.pci ?: old?.pci,
            arfcn = c.arfcn ?: old?.arfcn,
            firstSeen = old?.firstSeen ?: now,
            lastSeen = maxOf(now, old?.lastSeen ?: now),
            bestRsrp = listOfNotNull(old?.bestRsrp, rsrp).maxOrNull(),
            visits = (old?.visits ?: 0) + if (lastKeys[subId] != key) 1 else 0,
            simLabels = old?.simLabels.orEmpty() + simLabel,
            note = old?.note.orEmpty(),
            modifiedAt = now,
            gnbOrEnb = c.gnbOrEnb ?: old?.gnbOrEnb,
            sectorId = c.sectorId ?: old?.sectorId,
        )
        val changedSite = computeUpdatedSite(
            plmn = plmn,
            rat = c.rat.name,
            siteId = c.gnbOrEnb,
            location = s.location,
            accuracyM = s.locationAccuracyM,
            rsrp = rsrp,
            taDistanceM = c.taDistanceMeters,
            nowMs = now,
        )
        db.upsertVisitObservation(next, changedSite, CellDay(key, CellDay.dayOf(now), now, now, rsrp))
        cellsByKey[key] = next
        _entries.value = _entries.value.withNewest(next, VisitedCell::key, VisitedCell::lastSeen)
        if (changedSite != null) {
            sitesByKey[changedSite.key] = changedSite
            _sites.value = _sites.value.withNewest(changedSite, VisitedSite::key, VisitedSite::lastObservedAt)
        }
        lastKeys[subId] = key
    }

    /** The list, newest first, with [item] in place of its older self; it is nearly always the newest. */
    private fun <T> List<T>.withNewest(item: T, keyOf: (T) -> String, timeOf: (T) -> Long): List<T> {
        val key = keyOf(item)
        val out = ArrayList<T>(size + 1)
        out.add(item)
        filterTo(out) { keyOf(it) != key }
        if (out.size > 1 && timeOf(item) < timeOf(out[1])) out.sortByDescending(timeOf)
        return out
    }

    private fun computeUpdatedSite(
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
        val existing = sitesByKey[VisitedSite.keyOf(plmn, rat, siteId)]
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

    suspend fun setNote(key: String, note: String) = edit {
        val trimmed = note.trim()
        val now = clock()
        if (db.updateVisitedCellNote(key, trimmed, now)) {
            cellsByKey[key]?.let { cellsByKey[key] = it.copy(note = trimmed, modifiedAt = now) }
            _entries.value = _entries.value.map { if (it.key == key) it.copy(note = trimmed, modifiedAt = now) else it }
        }
    }

    suspend fun setSiteLabel(siteKey: String, name: String, note: String) = edit {
        val label = SiteLabel(siteKey, name.trim(), note.trim(), clock())
        db.putSiteLabel(label)
        _labels.value = if (label.isBlank) _labels.value - siteKey else _labels.value + (siteKey to label)
    }

    /** Forgets [cellKeys] and, for a whole site, its estimate and name. Measurements are untouched. */
    suspend fun delete(cellKeys: Set<String>, siteKey: String? = null) = edit {
        db.deleteVisited(cellKeys, siteKey)
        cellsByKey.keys.removeAll(cellKeys)
        _entries.value = _entries.value.filterNot { it.key in cellKeys }
        // A cell still in use comes back as a first visit, not as a continued one.
        lastKeys.values.removeAll(cellKeys)
        if (siteKey != null) {
            forgetSite(siteKey)
            _labels.value -= siteKey
        }
    }

    /** Drops what a site's location was estimated from, so it starts over from new observations. */
    suspend fun resetEstimate(siteKey: String) = edit {
        db.deleteVisitedSite(siteKey)
        forgetSite(siteKey)
    }

    private fun forgetSite(siteKey: String) {
        sitesByKey.remove(siteKey)
        _sites.value = _sites.value.filterNot { it.key == siteKey }
    }

    suspend fun days(cellKeys: Collection<String>): List<CellDay> = withContext(ioDispatcher) {
        runCatching { db.listCellDays(cellKeys) }.getOrDefault(emptyList())
    }

    /**
     * Works out the days of the stored samples, for a ledger older than `cell_days` and for restored
     * recordings. Unless [force]d, only while none before today are known: today's may come from
     * the live feed, which can start first.
     */
    suspend fun fillDays(force: Boolean = false): Unit = withContext(ioDispatcher) {
        val _ = runCatching {
            if (force || !db.hasCellDaysBefore(CellDay.dayOf(clock()))) db.mergeCellDays(daysOfSamples())
        }
        edit { widenCells() }
    }

    private fun daysOfSamples(): List<CellDay> {
        var t = db.oldestSampleTime() ?: return emptyList()
        val now = clock()
        // Stored in one go by the caller: dying halfway would leave some days, and those would pass
        // for all of them the next time.
        val found = ArrayList<CellDay>()
        while (t <= now) {
            val day = CellDay.dayOf(t)
            val next = nextDay(t, day)
            found += db.cellDaysFromSamples(day, t, next - 1)
            t = next
        }
        return found
    }

    /**
     * Brings cells in line with their days. The ledger used to leave out standby SIMs, whose samples
     * can hold an earlier or stronger reading than the cell's own record.
     */
    private fun widenCells() {
        val changed = db.listCellDays().groupBy { it.cellKey }.mapNotNull { (key, days) ->
            val cell = cellsByKey[key] ?: return@mapNotNull null
            cell.copy(
                firstSeen = minOf(cell.firstSeen, days.minOf { it.firstT }),
                lastSeen = maxOf(cell.lastSeen, days.maxOf { it.lastT }),
                bestRsrp = (days.mapNotNull { it.bestRsrp } + listOfNotNull(cell.bestRsrp)).maxOrNull(),
            ).takeIf { it != cell }
        }
        if (changed.isEmpty()) return
        db.mergeVisitedData(changed, emptyList())
        changed.associateByTo(cellsByKey) { it.key }
        _entries.value = _entries.value.map { cellsByKey[it.key] ?: it }.sortedByDescending { it.lastSeen }
    }

    /** First millisecond of the local day after [day], found from [t] within it. */
    private fun nextDay(t: Long, day: Long): Long {
        var lo = t
        // 26 hours is past midnight even on the day the clocks go back.
        var hi = t + 26 * 3_600_000L
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (CellDay.dayOf(mid) > day) hi = mid else lo = mid + 1
        }
        return lo
    }

    private suspend fun edit(block: () -> Unit): Unit = withContext(ioDispatcher) {
        mutex.withLock {
            runCatching {
                loadLocked()
                block()
                _failed.value = false
            }.onFailure { _failed.value = true }
        }
    }

    private companion object {
        const val STANDBY_WRITE_MS = 10_000L
    }
}
