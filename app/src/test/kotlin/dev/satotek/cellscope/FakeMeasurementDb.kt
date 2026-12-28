package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.LastFix
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.RangePreview
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.storage.SnapshotRecord
import dev.satotek.cellscope.data.storage.TrackSamples
import dev.satotek.cellscope.data.storage.VisitMergeResult
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLabel
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite

/** In-memory [MeasurementDb] matching [CellScopeDatabase] semantics for pure-JVM tests. */
class FakeMeasurementDb(
    var bytesPerSample: Long = 256L,
    var bytesPerStructuredRow: Long = 128L,
) : MeasurementDb {
    private var nextSampleId = 1L
    private var nextEventId = 1L
    private var nextSessionId = 1L
    private var nextSnapshotId = 1L

    val samples = ArrayList<SampleRecord>()
    val events = ArrayList<EventRecord>()
    val sessions = ArrayList<SessionRecord>()
    val speedTests = LinkedHashMap<Long, SpeedResult>()
    val visitedCells = LinkedHashMap<String, VisitedCell>()
    val visitedSites = LinkedHashMap<String, VisitedSite>()
    val cellDays = LinkedHashMap<Pair<String, Long>, CellDay>()
    val siteLabels = LinkedHashMap<String, SiteLabel>()
    val snapshots = LinkedHashMap<String, SnapshotRecord>()

    var batchInsertCount = 0
        private set
    var reclaimSpaceCount = 0
        private set
    var visitUpsertCount = 0
        private set
    var noteUpdateCount = 0
        private set
    var walOverheadBytes = 0L

    override fun insertBatch(samples: List<SampleRecord>, events: List<EventRecord>) {
        if (samples.isEmpty() && events.isEmpty()) return
        batchInsertCount++
        for (s in samples) {
            this.samples.add(s.copy(id = nextSampleId++))
        }
        for (e in events) {
            this.events.add(e.copy(id = nextEventId++))
        }
    }

    override fun querySamples(
        fromT: Long,
        toT: Long,
        subId: Int?,
        includePassive: Boolean,
    ): List<SampleRecord> = samples
        .filter { s ->
            s.t in fromT..toT &&
                (subId == null || s.subId == subId) &&
                (includePassive || !s.passive)
        }
        .sortedWith(compareBy<SampleRecord> { it.t }.thenBy { it.id })

    /** Leaves out the thinning, which only saves work. */
    override fun queryTrackSamples(fromT: Long, toT: Long, subId: Int?, includePassive: Boolean, thinAbove: Int): TrackSamples {
        val rows = querySamples(fromT, toT, subId, includePassive).map { it.copy(neighbours = emptyList()).toSignalSample() }
        return TrackSamples(
            samples = rows,
            locatedCount = rows.count { it.lat != null && it.lon != null },
            totalCount = rows.size,
            meanRsrp = rows.mapNotNull { it.rsrp ?: it.nrRsrp }.takeIf { it.isNotEmpty() }?.average(),
            cells = querySamples(fromT, toT, subId, includePassive).filter { it.cellId != null }
                .mapTo(HashSet()) { "${it.mcc}-${it.mnc}:${it.rat.name}:${it.cellId}" },
        )
    }

    override fun sampleTimeSpan(fromT: Long, toT: Long, subId: Int): LongRange? =
        querySamples(fromT, toT, subId).takeIf { it.isNotEmpty() }?.let { it.first().t..it.last().t }

    override fun rangePreview(fromT: Long, toT: Long, subId: Int, buckets: Int): RangePreview =
        RangePreview.of(fromT, toT, querySamples(fromT, toT, subId).map { it.toSignalSample() }, buckets)

    override fun querySamplePage(
        fromT: Long,
        toT: Long,
        subId: Int?,
        includePassive: Boolean,
        after: SampleRecord?,
        limit: Int,
        withNeighbours: Boolean,
    ): List<SampleRecord> = page(querySamples(fromT, toT, subId, includePassive), after, limit)
        .map { if (withNeighbours) it else it.copy(neighbours = emptyList()) }

    override fun queryUnprotectedPage(after: SampleRecord?, limit: Int): List<SampleRecord> = page(
        samples.filter { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }
            .sortedWith(compareBy<SampleRecord> { it.t }.thenBy { it.id }),
        after,
        limit,
    )

    private fun page(rows: List<SampleRecord>, after: SampleRecord?, limit: Int): List<SampleRecord> = rows
        .filter { after == null || it.t > after.t || (it.t == after.t && it.id > after.id) }
        .take(limit)
        .also { largestPage = maxOf(largestPage, it.size) }

    /** The most samples handed out at once by a paged query. */
    var largestPage = 0

    override fun neighboursOf(sampleIds: List<Long>): Map<Long, List<NbSample>> {
        val ids = sampleIds.toSet()
        return samples.filter { it.id in ids && it.neighbours.isNotEmpty() }.associate { it.id to it.neighbours }
    }

    override fun queryEvents(fromT: Long, toT: Long, subId: Int?): List<EventRecord> = events
        .filter { e -> e.t in fromT..toT && (subId == null || e.subId == subId) }
        .sortedWith(compareBy<EventRecord> { it.t }.thenBy { it.id })

    override fun insertSession(
        startT: Long,
        endT: Long?,
        kind: SessionKind,
        name: String,
        subId: Int?,
    ): Long {
        val id = nextSessionId++
        sessions.add(SessionRecord(id = id, startT = startT, endT = endT, kind = kind, name = name, subId = subId))
        return id
    }

    override fun closeSession(id: Long, endT: Long) {
        val idx = sessions.indexOfFirst { it.id == id }
        if (idx >= 0) sessions[idx] = sessions[idx].copy(endT = endT)
    }

    override fun closeOrphanedSessions(): Int {
        var closed = 0
        for (i in sessions.indices) {
            val sess = sessions[i]
            if (sess.endT == null) {
                val maxT = samples
                    .filter { it.t >= sess.startT && (sess.subId == null || it.subId == sess.subId) }
                    .maxOfOrNull { it.t }
                    ?: sess.startT
                sessions[i] = sess.copy(endT = maxT)
                closed++
            }
        }
        return closed
    }

    override fun listSessions(): List<SessionRecord> = sessions
        .map { withCount(it) }
        .sortedWith(compareByDescending<SessionRecord> { it.startT }.thenByDescending { it.id })

    override fun latestFix(): LastFix? = samples.filter { it.lat != null && it.lon != null }.maxByOrNull { it.t }?.let { LastFix(it.t, it.lat!!, it.lon!!) }

    override fun getSession(id: Long): SessionRecord? =
        sessions.firstOrNull { it.id == id }?.let(::withCount)

    override fun findSession(startT: Long, endT: Long?, kind: SessionKind, subId: Int?): SessionRecord? =
        sessions.firstOrNull {
            it.startT == startT && it.endT == endT && it.kind == kind && it.subId == subId
        }?.let(::withCount)

    override fun deleteSessions(ids: Collection<Long>) {
        val set = ids.toSet()
        sessions.removeAll { it.id in set }
        for ((path, snap) in snapshots.entries.toList()) {
            if (snap.sessionId != null && snap.sessionId in set) {
                snapshots[path] = snap.copy(sessionId = null)
            }
        }
    }

    override fun pruneOlderThan(cutoffT: Long): Int {
        val before = samples.size
        samples.removeAll { RetentionPolicy.shouldPrune(it.t, it.subId, cutoffT, sessions) }
        events.removeAll { RetentionPolicy.shouldPrune(it.t, it.subId, cutoffT, sessions) }
        return before - samples.size
    }

    override fun clearUnprotected(): Int {
        val before = samples.size
        samples.removeAll { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }
        events.removeAll { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }
        return before - samples.size
    }

    override fun databaseSizeBytes(): Long = activeDataBytes() + walOverheadBytes

    override fun activeDataBytes(): Long {
        val structuredCount = speedTests.size + visitedCells.size + visitedSites.size + snapshots.size
        return samples.size * bytesPerSample + structuredCount * bytesPerStructuredRow
    }

    override fun oldestSampleTime(): Long? = samples.minOfOrNull { it.t }

    override fun hasFix(fromT: Long, toT: Long): Boolean =
        samples.any { it.t in fromT..toT && it.lat != null && it.lon != null }

    override fun oldestUnprotectedTime(): Long? =
        samples.filter { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }.minOfOrNull { it.t }

    override fun hasUnprotectedSamples(): Boolean =
        samples.any { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }

    override fun deleteOldestUnprotected(limit: Int): Int {
        if (limit <= 0) return 0
        val victims = samples
            .filter { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }
            .sortedWith(compareBy<SampleRecord> { it.t }.thenBy { it.id })
            .take(limit)
        if (victims.isEmpty()) return 0
        val victimIds = victims.map { it.id }.toSet()
        val maxT = victims.maxOf { it.t }
        samples.removeAll { it.id in victimIds }
        events.removeAll { it.t <= maxT && !RetentionPolicy.isProtected(it.t, it.subId, sessions) }
        return victims.size
    }

    override fun reclaimSpace() {
        reclaimSpaceCount++
        walOverheadBytes = 0L
    }

    // ---- speed_tests ----------------------------------------------------------------------

    override fun insertSpeedTest(result: SpeedResult): Boolean = insertSpeedTests(listOf(result)) > 0

    override fun insertSpeedTests(results: List<SpeedResult>): Int {
        var inserted = 0
        for (r in results) {
            if (!speedTests.containsKey(r.t)) {
                speedTests[r.t] = r
                inserted++
            }
        }
        return inserted
    }

    override fun listSpeedTests(): List<SpeedResult> = speedTests.values.sortedByDescending { it.t }

    override fun deleteSpeedTest(t: Long): Boolean = speedTests.remove(t) != null

    // ---- visited_cells & visited_sites ----------------------------------------------------

    override fun listVisitedCells(): List<VisitedCell> =
        visitedCells.values.sortedByDescending { it.lastSeen }

    override fun getVisitedCell(key: String): VisitedCell? = visitedCells[key]

    override fun listVisitedSites(): List<VisitedSite> =
        visitedSites.values.sortedByDescending { it.lastObservedAt }

    override fun getVisitedSite(key: String): VisitedSite? = visitedSites[key]

    override fun upsertVisitObservation(cell: VisitedCell, site: VisitedSite?, day: CellDay?) {
        visitUpsertCount++
        visitedCells[cell.key] = cell
        if (site != null) visitedSites[site.key] = site
        if (day != null) mergeCellDays(listOf(day))
    }

    override fun deleteVisited(cellKeys: Collection<String>, siteKey: String?) {
        visitedCells.keys.removeAll(cellKeys.toSet())
        cellDays.keys.removeAll { it.first in cellKeys }
        if (siteKey != null) {
            visitedSites.remove(siteKey)
            siteLabels.remove(siteKey)
        }
    }

    override fun deleteVisitedSite(siteKey: String) {
        visitedSites.remove(siteKey)
    }

    override fun hasCellDaysBefore(day: Long): Boolean = cellDays.keys.any { it.second < day }

    override fun listCellDays(cellKeys: Collection<String>?): List<CellDay> =
        cellDays.values.filter { cellKeys == null || it.cellKey in cellKeys }

    override fun cellDaysFromSamples(day: Long, fromT: Long, toT: Long): List<CellDay> =
        samples.filter { it.t in fromT..toT && it.cellId != null && it.mcc != null && it.mnc != null }
            .groupBy { "${it.mcc}-${it.mnc}:${it.rat.name}:${it.cellId}" }
            .filterKeys { it in visitedCells }
            .map { (key, rows) -> CellDay(key, day, rows.minOf { it.t }, rows.maxOf { it.t }, rows.mapNotNull { it.rsrp }.maxOrNull()) }

    override fun mergeCellDays(days: List<CellDay>) {
        for (d in days) cellDays.merge(d.cellKey to d.day, d, CellDay::merge)
    }

    override fun listSiteLabels(): List<SiteLabel> = siteLabels.values.toList()

    override fun putSiteLabel(label: SiteLabel) {
        if (label.isBlank) siteLabels.remove(label.siteKey) else siteLabels[label.siteKey] = label
    }

    override fun updateVisitedCellNote(key: String, note: String, modifiedAt: Long): Boolean {
        val existing = visitedCells[key] ?: return false
        noteUpdateCount++
        visitedCells[key] = existing.copy(note = note, modifiedAt = modifiedAt)
        return true
    }

    override fun mergeVisitedData(cells: List<VisitedCell>, sites: List<VisitedSite>): VisitMergeResult {
        var cellsImported = 0
        var cellsSkipped = 0
        var sitesImported = 0
        var sitesSkipped = 0
        for (incoming in cells) {
            val existing = visitedCells[incoming.key]
            if (existing == null) {
                visitedCells[incoming.key] = incoming
                cellsImported++
            } else {
                val merged = existing.merge(incoming)
                if (merged == existing) {
                    cellsSkipped++
                } else {
                    visitedCells[incoming.key] = merged
                    cellsImported++
                }
            }
        }
        for (incoming in sites) {
            val existing = visitedSites[incoming.key]
            if (existing == null) {
                visitedSites[incoming.key] = incoming
                sitesImported++
            } else {
                val merged = existing.merge(incoming)
                if (merged == existing) {
                    sitesSkipped++
                } else {
                    visitedSites[incoming.key] = merged
                    sitesImported++
                }
            }
        }
        return VisitMergeResult(cellsImported, cellsSkipped, sitesImported, sitesSkipped)
    }

    // ---- snapshots ------------------------------------------------------------------------

    override fun insertSnapshotIfAbsent(snapshot: SnapshotRecord): Boolean {
        if (snapshots.containsKey(snapshot.filePath)) return false
        snapshots[snapshot.filePath] = snapshot.copy(id = nextSnapshotId++)
        return true
    }

    override fun listSnapshots(): List<SnapshotRecord> =
        snapshots.values.sortedWith(compareByDescending<SnapshotRecord> { it.t }.thenByDescending { it.id })

    override fun getSnapshotByPath(filePath: String): SnapshotRecord? = snapshots[filePath]

    override fun deleteSnapshotsByPaths(filePaths: Collection<String>): Int {
        var removed = 0
        for (path in filePaths) {
            if (snapshots.remove(path) != null) removed++
        }
        return removed
    }

    private fun withCount(s: SessionRecord): SessionRecord {
        val count = samples.count { m ->
            RetentionPolicy.matchesSession(m.t, m.subId, s) && (s.subId != null || !m.passive)
        }
        return s.copy(sampleCount = count)
    }
}
