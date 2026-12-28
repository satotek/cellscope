package dev.satotek.cellscope.data.storage

import dev.satotek.cellscope.data.map.TrackThinner
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLabel
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite

/**
 * Storage contract behind [MeasurementRepository] and structured stores. Kept Android-free so
 * batching, retention, session management, migration, backup, and replay loading can be
 * unit-tested on the JVM without Robolectric.
 */
interface MeasurementDb {
    /** Inserts [samples] (including their neighbours) and [events] atomically in one transaction. */
    fun insertBatch(samples: List<SampleRecord>, events: List<EventRecord>)

    /**
     * Loads samples in [[fromT], [toT]] (inclusive), ordered by `(t ASC, id ASC)`.
     * When [subId] is non-null, restricts to that subscription; when [includePassive] is false,
     * omits standby-SIM passive rows.
     */
    fun querySamples(
        fromT: Long,
        toT: Long,
        subId: Int? = null,
        includePassive: Boolean = true,
    ): List<SampleRecord>

    /**
     * Up to [limit] rows of [querySamples] that follow [after], or the first ones without it. A week
     * of samples does not fit in memory, so whoever goes through all of them asks page by page.
     * Neighbours outnumber the samples several times over and are left out unless [withNeighbours].
     */
    fun querySamplePage(
        fromT: Long,
        toT: Long,
        subId: Int?,
        includePassive: Boolean,
        after: SampleRecord?,
        limit: Int,
        withNeighbours: Boolean,
    ): List<SampleRecord>

    /** Neighbours by sample id, for rows of [querySamplePage] that were read without them. */
    fun neighboursOf(sampleIds: List<Long>): Map<Long, List<NbSample>>

    /**
     * Samples of a range for drawing its track, in the order of [querySamples] but without
     * neighbours, which outnumber the samples several times over and are not drawn. Above
     * [thinAbove] rows they go through [TrackThinner].
     */
    fun queryTrackSamples(fromT: Long, toT: Long, subId: Int?, includePassive: Boolean, thinAbove: Int): TrackSamples

    /** First and last sample time of [subId] in [[fromT], [toT]], or null when it has none there. */
    fun sampleTimeSpan(fromT: Long, toT: Long, subId: Int): LongRange?

    /** [RangePreview.of] over the samples of [subId] in [[fromT], [toT]], without loading them. */
    fun rangePreview(fromT: Long, toT: Long, subId: Int, buckets: Int = RangePreview.BUCKETS): RangePreview

    /** Loads events in [[fromT], [toT]] (inclusive), optionally restricted to [subId]. */
    fun queryEvents(fromT: Long, toT: Long, subId: Int? = null): List<EventRecord>

    /** Inserts a new session row and returns its generated id. */
    fun insertSession(startT: Long, endT: Long?, kind: SessionKind, name: String, subId: Int?): Long

    /** Closes an open session by setting its `end_t`. */
    fun closeSession(id: Long, endT: Long)

    /**
     * Closes any sessions left open (`end_t IS NULL`) by an earlier process termination,
     * snapping each `end_t` to the latest sample in that session (or `start_t` if none).
     */
    fun closeOrphanedSessions(): Int

    /** Lists all sessions ordered newest-first (`start_t DESC, id DESC`), with sample counts. */
    fun listSessions(): List<SessionRecord>

    /** The newest sample that carried a GPS fix, from any SIM; null when none ever did. */
    fun latestFix(): LastFix?

    /** Returns a single session by [id] with its sample count, or null if absent. */
    fun getSession(id: Long): SessionRecord?

    /** Finds an existing session matching the exact identity tuple `(startT, endT, kind, subId)`. */
    fun findSession(startT: Long, endT: Long?, kind: SessionKind, subId: Int?): SessionRecord?

    /** Deletes session rows without touching underlying samples (retention prunes them later). */
    fun deleteSessions(ids: Collection<Long>)

    /**
     * Deletes samples (cascading to neighbours) and events older than [cutoffT] that do not fall
     * inside any session's range. Returns the number of deleted sample rows.
     */
    fun pruneOlderThan(cutoffT: Long): Int

    /** Deletes all samples and events not covered by any session. Returns deleted sample count. */
    fun clearUnprotected(): Int

    /** Total on-disk bytes occupied by the database including WAL and SHM companion files. */
    fun databaseSizeBytes(): Long

    /**
     * Bytes currently holding live data (excluding free pages awaiting vacuum), used while
     * iteratively pruning oldest unprotected rows toward a size cap before compacting once.
     */
    fun activeDataBytes(): Long

    /** Timestamp of the oldest row in `samples`, or null when the table is empty. */
    fun oldestSampleTime(): Long?

    /** Whether any sample in [[fromT], [toT]] carries a GPS fix. */
    fun hasFix(fromT: Long, toT: Long): Boolean

    /** Time of the oldest sample outside every session, or null when all are kept by one. */
    fun oldestUnprotectedTime(): Long?

    /** Whether any sample row is outside every session. */
    fun hasUnprotectedSamples(): Boolean

    /**
     * Deletes up to [limit] oldest samples outside any session (and unprotected events up to the
     * newest deleted sample timestamp). Returns the number of deleted sample rows.
     */
    fun deleteOldestUnprotected(limit: Int): Int

    /** Compacts free pages and truncates the WAL so on-disk file size reflects earlier deletes. */
    fun reclaimSpace()

    /** Like [querySamplePage], over the samples outside every session, with neighbours. */
    fun queryUnprotectedPage(after: SampleRecord?, limit: Int): List<SampleRecord>

    // ---- speed_tests ----------------------------------------------------------------------

    /** Inserts one speed-test result unless a row with the same timestamp [SpeedResult.t] exists. */
    fun insertSpeedTest(result: SpeedResult): Boolean

    /** Inserts multiple speed-test results atomically, ignoring duplicate timestamps. Returns inserted count. */
    fun insertSpeedTests(results: List<SpeedResult>): Int

    /** Lists all stored speed-test results ordered newest-first (`t DESC`). */
    fun listSpeedTests(): List<SpeedResult>

    /** Deletes the speed-test row at timestamp [t]. Returns true when a row was removed. */
    fun deleteSpeedTest(t: Long): Boolean

    // ---- visited_cells & visited_sites ----------------------------------------------------

    /** Lists all visited cells ordered newest-first (`last_seen DESC`). */
    fun listVisitedCells(): List<VisitedCell>

    /** Returns a single visited cell by primary key, or null if absent. */
    fun getVisitedCell(key: String): VisitedCell?

    /** Lists all visited sites ordered newest-first (`last_observed_at DESC`). */
    fun listVisitedSites(): List<VisitedSite>

    /** Returns a single visited site by primary key, or null if absent. */
    fun getVisitedSite(key: String): VisitedSite?

    /**
     * Atomically upserts one changed [cell] row and (when non-null) one changed [site] row
     * without rewriting unaffected rows, and widens the cell's [day].
     */
    fun upsertVisitObservation(cell: VisitedCell, site: VisitedSite?, day: CellDay? = null)

    /** Updates only the note and modification timestamp on a single visited cell row. */
    fun updateVisitedCellNote(key: String, note: String, modifiedAt: Long): Boolean

    /**
     * Atomically merges incoming [cells] and [sites] into SQLite using [VisitedCell.merge] and
     * [VisitedSite.merge], skipping rows that are already identical to the stored copy.
     */
    fun mergeVisitedData(cells: List<VisitedCell>, sites: List<VisitedSite>): VisitMergeResult

    /** Deletes the cells with their days and, when [siteKey] is given, that site and its label. */
    fun deleteVisited(cellKeys: Collection<String>, siteKey: String?)

    /** Deletes only the location aggregate of a site. */
    fun deleteVisitedSite(siteKey: String)

    fun hasCellDaysBefore(day: Long): Boolean

    /** The recorded days of [cellKeys], or of every cell when null. */
    fun listCellDays(cellKeys: Collection<String>? = null): List<CellDay>

    /** Days of already visited cells found in the samples of [[fromT], [toT]], all counted as [day]. */
    fun cellDaysFromSamples(day: Long, fromT: Long, toT: Long): List<CellDay>

    /** Merges [days] with the stored ones through [CellDay.merge]. */
    fun mergeCellDays(days: List<CellDay>)

    fun listSiteLabels(): List<SiteLabel>

    /** Stores [label], or removes it when it is blank. */
    fun putSiteLabel(label: SiteLabel)

    // ---- snapshots ------------------------------------------------------------------------

    /** Inserts one snapshot catalogue entry unless [SnapshotRecord.filePath] already exists. */
    fun insertSnapshotIfAbsent(snapshot: SnapshotRecord): Boolean

    /** Lists all snapshot catalogue rows ordered newest-first (`t DESC, id DESC`). */
    fun listSnapshots(): List<SnapshotRecord>

    /** Returns a snapshot catalogue entry by its relative [filePath], or null if absent. */
    fun getSnapshotByPath(filePath: String): SnapshotRecord?

    /** Deletes snapshot catalogue entries matching [filePaths]. Returns removed row count. */
    fun deleteSnapshotsByPaths(filePaths: Collection<String>): Int
}

/**
 * Result of [MeasurementDb.queryTrackSamples]. The counts and [meanRsrp] are taken before thinning,
 * and [cells] names every serving cell of the range as "plmn:rat:cellId", the key of a visited cell.
 */
data class TrackSamples(
    val samples: List<SignalSample>,
    val locatedCount: Int,
    val totalCount: Int,
    val meanRsrp: Double?,
    val cells: Set<String>,
)
