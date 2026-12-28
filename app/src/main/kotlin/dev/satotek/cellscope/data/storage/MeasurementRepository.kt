package dev.satotek.cellscope.data.storage

import dev.satotek.cellscope.data.map.TrackDownsampler
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.replay.Track
import dev.satotek.cellscope.data.replay.TrackPoint
import dev.satotek.cellscope.engine.HistoryStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates batched SQLite writes, 7-day retention pruning, history hydration, and session
 * lifecycle on [ioDispatcher]. Callers on the main thread only append to the in-memory queue.
 */
class MeasurementRepository(
    private val db: MeasurementDb,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    private val flushIntervalMs: Long = DEFAULT_FLUSH_INTERVAL_MS,
    retentionMs: Long = RetentionPolicy.DEFAULT_RETENTION_MS,
    private val pruneIntervalMs: Long = RetentionPolicy.PRUNE_INTERVAL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    maxSizeBytes: Long = RetentionPolicy.DEFAULT_SIZE_CAP_BYTES,
    private val sizePruneBatch: Int = DEFAULT_SIZE_PRUNE_BATCH,
    alwaysRecord: Boolean = true,
    private val snapshotImagesBytes: () -> Long = { 0L },
) {
    private val queueLock = Any()
    private val pendingSamples = ArrayList<SampleRecord>()
    private val pendingEvents = ArrayList<EventRecord>()
    private val dbMutex = Mutex()

    @Volatile private var retentionHorizonMs: Long = retentionMs

    @Volatile private var sizeCapBytes: Long = maxSizeBytes

    @Volatile private var alwaysRecordEnabled: Boolean = alwaysRecord

    @Volatile private var recordingOpen: Boolean = false
    private var lastPruneSessionsExceedCap = false

    private val _lastWriteMs = MutableStateFlow(0L)

    /** Epoch ms of the most recent committed batch; readers observe this to reload ranges. */
    val lastWriteMs: StateFlow<Long> = _lastWriteMs

    private val _sessions = MutableStateFlow<List<SessionRecord>>(emptyList())
    val sessions: StateFlow<List<SessionRecord>> = _sessions

    private val _activeSession = MutableStateFlow<SessionRecord?>(null)
    val activeSession: StateFlow<SessionRecord?> = _activeSession

    private val _snapshots = MutableStateFlow<List<SnapshotRecord>>(emptyList())
    val snapshots: StateFlow<List<SnapshotRecord>> = _snapshots

    private val _storageUsage = MutableStateFlow(StorageUsage(sizeCapBytes = maxSizeBytes))
    val storageUsage: StateFlow<StorageUsage> = _storageUsage

    private var flushJob: Job? = null
    private var pruneJob: Job? = null

    @Volatile private var started = false

    /**
     * Starts periodic batch flushing and retention pruning. Runs startup cleanup (closing any
     * session orphaned by an earlier process kill, pruning expired rows, loading session list)
     * asynchronously on [ioDispatcher].
     */
    fun start(onStartupReady: (suspend () -> Unit)? = null) {
        if (started) return
        started = true
        scope.launch(ioDispatcher) {
            val _ = runCatching {
                dbMutex.withLock {
                    db.closeOrphanedSessions()
                    pruneLocked()
                    _snapshots.value = db.listSnapshots()
                }
            }
            onStartupReady?.invoke()
        }
        flushJob = scope.launch(ioDispatcher) {
            while (isActive) {
                delay(flushIntervalMs)
                flushNow()
            }
        }
        pruneJob = scope.launch(ioDispatcher) {
            while (isActive) {
                delay(pruneIntervalMs)
                pruneNow()
            }
        }
    }

    /**
     * Controls whether samples outside an open recording session are persisted to SQLite.
     * When off, [enqueue] drops ticks unless a recording session is active; charts continue to
     * read from [HistoryStore] in memory.
     */
    fun setAlwaysRecord(on: Boolean) {
        alwaysRecordEnabled = on
        if (!on && !recordingOpen) flush()
    }

    /**
     * Synchronously flips the recording gate on the caller thread before launching [startRecording]
     * or [stopRecording], preventing live ticks from racing against the coroutine switch to IO.
     */
    fun setRecordingPending(active: Boolean) {
        recordingOpen = active
    }

    /**
     * Appends one sample (and optional event) to the write buffer without touching disk.
     * Returns true when queued for persistence, false when skipped because always-record is off
     * and no recording session is open.
     */
    fun enqueue(sample: SampleRecord, event: EventRecord? = null): Boolean {
        if (!alwaysRecordEnabled && !recordingOpen) return false
        val shouldFlush: Boolean
        synchronized(queueLock) {
            pendingSamples.add(sample)
            if (event != null) pendingEvents.add(event)
            shouldFlush = pendingSamples.size >= MAX_BUFFERED_SAMPLES
        }
        if (shouldFlush) flush()
        return true
    }

    /** Schedules an asynchronous flush on [ioDispatcher] (safe to call from the main thread). */
    fun flush() {
        scope.launch(ioDispatcher) { flushNow() }
    }

    /** Commits all buffered samples and events in a single transaction on [ioDispatcher]. */
    suspend fun flushNow(): Boolean = withContext(ioDispatcher) {
        dbMutex.withLock { flushLocked() }
    }

    /** Runs age- and size-cap retention pruning for rows outside all sessions. */
    suspend fun pruneNow(): Int = withContext(ioDispatcher) {
        dbMutex.withLock { pruneLocked() }
    }

    /** Updates retention horizon and size cap, then prunes immediately under the new limits. */
    suspend fun updateRetentionPolicy(retentionMs: Long, maxSizeBytes: Long): Int {
        retentionHorizonMs = retentionMs.coerceAtLeast(60_000L)
        sizeCapBytes = maxSizeBytes.coerceAtLeast(1L)
        return pruneNow()
    }

    /** Refreshes on-disk database size, oldest sample time, and cap-overflow status on [ioDispatcher]. */
    suspend fun refreshStorageUsage(): StorageUsage = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            refreshUsageLocked()
        }
    }

    /** Flushes first so a fix taken seconds ago is not missed. */
    suspend fun latestFix(): LastFix? = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            db.latestFix()
        }
    }

    /** Loads the recent window of samples (grouped by subscription) for hydrating [HistoryStore]. */
    suspend fun loadRecentSamples(windowMs: Long): Map<Int, List<SampleRecord>> = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            val now = clock()
            val rows = db.querySamples(now - windowMs, now, subId = null, includePassive = true)
            rows.filter { it.subId != null }.groupBy { it.subId!! }
        }
    }

    /** Starts a new manual recording session, optionally including [retroactiveMinutes] of history. */
    suspend fun startRecording(
        retroactiveMinutes: Int = 0,
        startAtMs: Long = clock() - retroactiveMinutes.coerceAtLeast(0) * 60_000L,
        name: String = SessionRecord.defaultName(startAtMs),
        subId: Int? = null,
        backfillSamples: List<SampleRecord> = emptyList(),
        backfillEvents: List<EventRecord> = emptyList(),
    ): SessionRecord = withContext(ioDispatcher) {
        dbMutex.withLock {
            val existing = _activeSession.value
            if (existing != null) return@withLock existing
            recordingOpen = true
            if (backfillSamples.isNotEmpty() || backfillEvents.isNotEmpty()) {
                db.insertBatch(backfillSamples, backfillEvents)
                _lastWriteMs.value = clock()
            }
            flushLocked()
            val id = db.insertSession(
                startT = startAtMs,
                endT = null,
                kind = SessionKind.RECORD,
                name = name,
                subId = subId,
            )
            val created = db.getSession(id) ?: SessionRecord(id, startAtMs, null, SessionKind.RECORD, name, subId)
            _activeSession.value = created
            _sessions.value = db.listSessions()
            refreshUsageLocked()
            created
        }
    }

    /** Closes the active recording session after flushing buffered samples. */
    suspend fun stopRecording(endAtMs: Long = clock()): SessionRecord? = withContext(ioDispatcher) {
        dbMutex.withLock {
            recordingOpen = false
            flushLocked()
            val current = _activeSession.value ?: return@withLock null
            val closedAt = endAtMs.coerceAtLeast(current.startT)
            db.closeSession(current.id, closedAt)
            _activeSession.value = null
            _sessions.value = db.listSessions()
            refreshUsageLocked()
            db.getSession(current.id)
        }
    }

    /** Marks the last [minutes] as a `saved` session. */
    suspend fun saveRecent(
        minutes: Int,
        nowMs: Long = clock(),
        subId: Int? = null,
        backfillSamples: List<SampleRecord> = emptyList(),
        backfillEvents: List<EventRecord> = emptyList(),
    ): SessionRecord = saveRange(nowMs - minutes.coerceAtLeast(1) * 60_000L, nowMs, subId, backfillSamples, backfillEvents)

    /** Marks [[startT], [nowMs]] as a `saved` session. */
    suspend fun saveRange(
        startT: Long,
        nowMs: Long = clock(),
        subId: Int? = null,
        backfillSamples: List<SampleRecord> = emptyList(),
        backfillEvents: List<EventRecord> = emptyList(),
    ): SessionRecord = withContext(ioDispatcher) {
        val name = SessionRecord.defaultName(startT)
        dbMutex.withLock {
            if (backfillSamples.isNotEmpty() || backfillEvents.isNotEmpty()) {
                db.insertBatch(backfillSamples, backfillEvents)
                _lastWriteMs.value = clock()
            }
            flushLocked()
            val id = db.insertSession(
                startT = startT,
                endT = nowMs,
                kind = SessionKind.SAVED,
                name = name,
                subId = subId,
            )
            val list = db.listSessions()
            _sessions.value = list
            refreshUsageLocked()
            list.firstOrNull { it.id == id }
                ?: SessionRecord(id, startT, nowMs, SessionKind.SAVED, name, subId)
        }
    }

    suspend fun refreshSnapshots(): List<SnapshotRecord> = withContext(ioDispatcher) {
        dbMutex.withLock {
            val list = db.listSnapshots()
            _snapshots.value = list
            refreshUsageLocked()
            list
        }
    }

    suspend fun insertSnapshot(record: SnapshotRecord): Boolean = withContext(ioDispatcher) {
        dbMutex.withLock {
            val inserted = db.insertSnapshotIfAbsent(record)
            _snapshots.value = db.listSnapshots()
            refreshUsageLocked()
            inserted
        }
    }

    suspend fun deleteSnapshots(filePaths: Collection<String>): Int = withContext(ioDispatcher) {
        if (filePaths.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val removed = db.deleteSnapshotsByPaths(filePaths)
            _snapshots.value = db.listSnapshots()
            refreshUsageLocked()
            removed
        }
    }

    suspend fun refreshSessions(): List<SessionRecord> = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            val list = db.listSessions()
            _sessions.value = list
            list
        }
    }

    suspend fun deleteSessions(ids: Collection<Long>): Boolean = withContext(ioDispatcher) {
        if (ids.isEmpty()) return@withContext false
        dbMutex.withLock {
            val activeId = _activeSession.value?.id
            val stoppedActive = activeId != null && activeId in ids
            if (stoppedActive) {
                recordingOpen = false
                _activeSession.value = null
            }
            db.deleteSessions(ids)
            _sessions.value = db.listSessions()
            if (lastPruneSessionsExceedCap) pruneLocked() else refreshUsageLocked()
            stoppedActive
        }
    }

    suspend fun session(sessionId: Long): SessionRecord = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            db.getSession(sessionId) ?: throw IllegalArgumentException("Session $sessionId not found")
        }
    }

    /**
     * Hands the samples of [session], or only those inside [within], to [consumer] page by page: a
     * week with its neighbours is several times the app's heap. The database is free between pages,
     * so recording and the screens go on during a long export.
     *
     * A session of every SIM leaves out standby ones unless [includeStandby] or nothing else is there.
     */
    suspend fun forEachSessionPage(
        session: SessionRecord,
        within: LongRange? = null,
        includeStandby: Boolean = session.subId != null,
        withNeighbours: Boolean = true,
        consumer: (List<SampleRecord>) -> Unit,
    ) = withContext(ioDispatcher) {
        val from = maxOf(session.startT, within?.first ?: Long.MIN_VALUE)
        val to = minOf(session.endT ?: Long.MAX_VALUE, within?.last ?: Long.MAX_VALUE)
        dbMutex.withLock { flushLocked() }
        val found = forEachPage(consumer) { after ->
            db.querySamplePage(from, to, session.subId, includeStandby, after, PAGE_ROWS, withNeighbours)
        }
        if (!found && !includeStandby) {
            forEachPage(consumer) { after -> db.querySamplePage(from, to, session.subId, true, after, PAGE_ROWS, withNeighbours) }
        }
    }

    /** Returns whether there was anything to hand to [consumer]. */
    private suspend fun forEachPage(consumer: (List<SampleRecord>) -> Unit, query: (SampleRecord?) -> List<SampleRecord>): Boolean {
        var last: SampleRecord? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = dbMutex.withLock { query(last) }
            if (page.isNotEmpty()) consumer(page)
            last = page.lastOrNull() ?: last
            if (page.size < PAGE_ROWS) return last != null
        }
    }

    suspend fun neighboursOf(sampleIds: List<Long>): Map<Long, List<NbSample>> = withContext(ioDispatcher) {
        dbMutex.withLock { db.neighboursOf(sampleIds) }
    }

    /**
     * Loads located samples, track points, and cell-change events for [[fromT], [toT]] and [subId]
     * on [ioDispatcher], downsampling tracks larger than [maxPoints] while preserving cell changes.
     */
    suspend fun loadTrackRange(
        fromT: Long,
        toT: Long,
        subId: Int? = null,
        maxPoints: Int = TrackDownsampler.DEFAULT_MAX_POINTS,
    ): TrackRangeResult = withContext(ioDispatcher) {
        val rows = dbMutex.withLock {
            flushLocked()
            trackSamplesLocked(fromT, toT, subId, maxPoints)
        }
        buildTrackRange(rows, maxPoints)
    }

    /**
     * Preview of [subId] in [[fromT], [toT]], starting at its first measurement there. The end is
     * trimmed to the last one only with [trimEnd].
     */
    suspend fun loadRangePreview(fromT: Long, toT: Long, subId: Int, trimEnd: Boolean): RangePreview = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            val span = db.sampleTimeSpan(fromT, toT, subId)
            db.rangePreview(span?.first ?: fromT, if (trimEnd) span?.last ?: toT else toT, subId)
        }
    }

    /**
     * Every sample within [marginMs] of [t], with neighbours, for looking closely at one moment of a
     * track that was thinned to be drawn. Without a [subId], standby SIMs only when nothing else is there.
     */
    suspend fun loadSamplesAround(t: Long, marginMs: Long, subId: Int?): List<SignalSample> = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            val rows = db.querySamples(t - marginMs, t + marginMs, subId, includePassive = subId != null)
            if (subId != null || rows.isNotEmpty()) rows else db.querySamples(t - marginMs, t + marginMs)
        }.map { it.toSignalSample() }
    }

    /** Local midnights of the days with something to draw on a map. */
    suspend fun recordedDays(): Set<Long> = withContext(ioDispatcher) {
        dbMutex.withLock {
            val out = LinkedHashSet<Long>()
            val now = clock()
            var day = TrackDownsampler.startOfDayMs(db.oldestSampleTime() ?: return@withLock out)
            while (day <= now) {
                // A day and a half on is always the next day, whatever daylight saving does.
                val next = TrackDownsampler.startOfDayMs(day + 36 * 3_600_000L)
                if (db.hasFix(day, next - 1)) out.add(day)
                day = next
            }
            out
        }
    }

    /** Start of what automatic deletion would take first, or null when sessions keep everything. */
    suspend fun oldestUnsavedTime(): Long? = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            db.oldestUnprotectedTime()
        }
    }

    /**
     * Loads a saved or active session's track on [ioDispatcher], or only its part inside [within],
     * downsampling if above [maxPoints].
     */
    suspend fun loadSessionTrack(
        sessionId: Long,
        maxPoints: Int = TrackDownsampler.DEFAULT_MAX_POINTS,
        within: LongRange? = null,
    ): Pair<SessionRecord, TrackRangeResult> = withContext(ioDispatcher) {
        val (session, rows) = dbMutex.withLock {
            flushLocked()
            val sess = db.getSession(sessionId)
                ?: throw IllegalArgumentException("Session $sessionId not found")
            val from = maxOf(sess.startT, within?.first ?: Long.MIN_VALUE)
            val to = minOf(sess.endT ?: Long.MAX_VALUE, within?.last ?: Long.MAX_VALUE)
            sess to trackSamplesLocked(from, to, sess.subId, maxPoints)
        }
        session to buildTrackRange(rows, maxPoints)
    }

    /** The rows of [forEachSessionPage]: without a [subId], standby SIMs only when nothing else is there. */
    private fun trackSamplesLocked(fromT: Long, toT: Long, subId: Int?, maxPoints: Int): TrackSamples {
        val active = db.queryTrackSamples(fromT, toT, subId, includePassive = subId != null, thinAbove = maxPoints)
        if (subId != null || active.samples.isNotEmpty()) return active
        return db.queryTrackSamples(fromT, toT, subId = null, includePassive = true, thinAbove = maxPoints)
    }

    private fun buildTrackRange(rows: TrackSamples, maxPoints: Int): TrackRangeResult {
        val allSamples = rows.samples
        val events = HistoryStore.eventsFrom(allSamples)
        val located = allSamples.filter { it.lat?.isFinite() == true && it.lon?.isFinite() == true }
        val eventTs = events.mapTo(HashSet(events.size)) { it.t }
        val kept = TrackDownsampler.downsample(located, eventTs, maxPoints)
        return TrackRangeResult(
            samples = kept,
            points = Track.points(kept),
            events = events,
            totalLocatedCount = rows.locatedCount,
            sampleCount = rows.totalCount,
            meanRsrp = rows.meanRsrp,
            cells = rows.cells,
        )
    }

    /**
     * Imports [samples] as a single session and verifies that the session reads back every
     * expected sample before returning. Returns `alreadyPresent = true` without inserting if a
     * session with the same `(startT, endT, kind, subId)` is already stored.
     */
    suspend fun importVerifiedSession(
        samples: List<SampleRecord>,
        expectedCount: Int,
        name: String,
        kind: SessionKind = SessionKind.RECORD,
        startT: Long = samples.minOf { it.t },
        endT: Long = samples.maxOf { it.t },
        subId: Int? = samples.mapNotNull { it.subId }.distinct().singleOrNull(),
    ): SessionImportResult = withContext(ioDispatcher) {
        require(expectedCount > 0 && samples.size == expectedCount) {
            "Expected $expectedCount samples, got ${samples.size}"
        }
        dbMutex.withLock {
            flushLocked()
            val existing = db.findSession(startT, endT, kind, subId)
            if (existing != null && existing.sampleCount >= expectedCount) {
                return@withLock SessionImportResult(existing, insertedSamples = 0, alreadyPresent = true)
            }
            val beforeCount = db.querySamples(
                fromT = startT,
                toT = endT,
                subId = subId,
                includePassive = subId != null,
            ).size
            db.insertBatch(samples, emptyList())
            val id = db.insertSession(
                startT = startT,
                endT = endT,
                kind = kind,
                name = name,
                subId = subId,
            )
            val created = db.getSession(id)
            val insertedDelta = (created?.sampleCount ?: 0) - beforeCount
            if (created == null || insertedDelta != expectedCount) {
                db.deleteSessions(listOf(id))
                _sessions.value = db.listSessions()
                throw IllegalStateException("Session verification failed: expected $expectedCount, inserted $insertedDelta")
            }
            _sessions.value = db.listSessions()
            _lastWriteMs.value = clock()
            refreshUsageLocked()
            SessionImportResult(created, insertedSamples = insertedDelta, alreadyPresent = false)
        }
    }

    /**
     * Streams what a backup holds, page by page. Samples outside every session go first: one that
     * gets saved into a session meanwhile is then written twice, which a restore undoes, where the
     * other order would miss it.
     */
    suspend fun exportForBackup(
        includeUnprotected: Boolean,
        onUnprotected: (List<SampleRecord>) -> Unit,
        onSessionStart: () -> Unit,
        onSessionPage: (List<SampleRecord>) -> Unit,
        onSessionEnd: (SessionRecord) -> Unit,
    ) = withContext(ioDispatcher) {
        dbMutex.withLock { flushLocked() }
        if (includeUnprotected) forEachPage(onUnprotected) { after -> db.queryUnprotectedPage(after, PAGE_ROWS) }
        val sessions = dbMutex.withLock { db.listSessions() }.sortedWith(compareBy<SessionRecord> { it.startT }.thenBy { it.id })
        for (s in sessions) {
            onSessionStart()
            var count = 0
            var lastT = s.startT
            forEachSessionPage(s, includeStandby = true) { page ->
                count += page.size
                lastT = page.last().t
                onSessionPage(page)
            }
            onSessionEnd(s.copy(endT = s.endT ?: lastT, sampleCount = count))
        }
    }

    /**
     * Restores one session from a backup archive unless an identical `(startT, endT, kind, subId)`
     * session is already present. Deduplicates samples by `(t, subId, passive)` so overlapping
     * sessions or partial pre-existing history do not create duplicate rows.
     *
     * The database stays locked for all [batches]: until the session exists, its older samples are
     * what retention would delete first.
     */
    suspend fun restoreSession(
        startT: Long,
        endT: Long?,
        kind: SessionKind,
        name: String,
        subId: Int?,
        batches: Sequence<List<SampleRecord>>,
    ): Boolean = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            if (db.findSession(startT, endT, kind, subId) != null) return@withLock false
            batches.forEach(::insertDeduplicatedSamplesLocked)
            db.insertSession(startT = startT, endT = endT, kind = kind, name = name, subId = subId)
            _sessions.value = db.listSessions()
            _lastWriteMs.value = clock()
            refreshUsageLocked()
            true
        }
    }

    /** Restores non-session samples from a full backup, skipping rows already present in the DB. */
    suspend fun restoreUnprotectedSamples(samples: List<SampleRecord>): Int = withContext(ioDispatcher) {
        if (samples.isEmpty()) return@withContext 0
        dbMutex.withLock {
            flushLocked()
            val inserted = insertDeduplicatedSamplesLocked(samples)
            if (inserted > 0) {
                _lastWriteMs.value = clock()
                refreshUsageLocked()
            }
            inserted
        }
    }

    private fun insertDeduplicatedSamplesLocked(samples: List<SampleRecord>): Int {
        if (samples.isEmpty()) return 0
        val minT = samples.minOf { it.t }
        val maxT = samples.maxOf { it.t }
        val existingKeys = HashSet<SampleKey>()
        for (row in db.querySamples(minT, maxT, subId = null, includePassive = true)) {
            existingKeys.add(SampleKey(row.t, row.subId, row.passive))
        }
        val fresh = ArrayList<SampleRecord>(samples.size)
        for (s in samples) {
            if (existingKeys.add(SampleKey(s.t, s.subId, s.passive))) {
                fresh.add(s)
            }
        }
        var idx = 0
        while (idx < fresh.size) {
            val end = (idx + BACKUP_BATCH_SIZE).coerceAtMost(fresh.size)
            db.insertBatch(fresh.subList(idx, end), emptyList())
            idx = end
        }
        return fresh.size
    }

    private data class SampleKey(val t: Long, val subId: Int?, val passive: Boolean)

    /** Clears unprotected samples from the DB while leaving all sessions intact. */
    suspend fun clearUnprotectedHistory() = withContext(ioDispatcher) {
        dbMutex.withLock {
            if (_activeSession.value != null) {
                flushLocked()
            } else {
                synchronized(queueLock) {
                    pendingSamples.clear()
                    pendingEvents.clear()
                }
            }
            val deleted = db.clearUnprotected()
            if (deleted > 0) db.reclaimSpace()
            _lastWriteMs.value = clock()
            _sessions.value = db.listSessions()
            refreshUsageLocked()
        }
    }

    /** Stops background loops, closes any open recording, and flushes pending writes asynchronously. */
    fun shutdownAsync() {
        scope.launch(ioDispatcher) { shutdown() }
    }

    /** Stops background loops, closes any open recording, and flushes pending writes. */
    suspend fun shutdown() {
        flushJob?.cancel()
        pruneJob?.cancel()
        flushJob = null
        pruneJob = null
        started = false
        withContext(ioDispatcher) {
            dbMutex.withLock {
                recordingOpen = false
                flushLocked()
                val current = _activeSession.value
                if (current != null) {
                    db.closeSession(current.id, clock().coerceAtLeast(current.startT))
                    _activeSession.value = null
                    _sessions.value = db.listSessions()
                }
            }
        }
    }

    private fun pruneLocked(): Int {
        flushLocked()
        var deleted = db.pruneOlderThan(clock() - retentionHorizonMs)
        val cap = sizeCapBytes
        var sizeDeleted = 0
        if (db.databaseSizeBytes() > cap) {
            // Check active data bytes while deleting so we only run the expensive VACUUM once.
            while (db.activeDataBytes() > cap) {
                val removed = db.deleteOldestUnprotected(sizePruneBatch)
                if (removed <= 0) break
                sizeDeleted += removed
            }
            if (sizeDeleted > 0 || (db.databaseSizeBytes() > cap && db.activeDataBytes() <= cap)) {
                db.reclaimSpace()
            }
        }
        deleted += sizeDeleted
        val dbBytes = db.databaseSizeBytes()
        val snapBytes = currentSnapshotImagesBytes()
        lastPruneSessionsExceedCap = dbBytes > cap && !db.hasUnprotectedSamples()
        _sessions.value = db.listSessions()
        _storageUsage.value = StorageUsage(
            totalBytes = dbBytes + snapBytes,
            oldestSampleT = db.oldestSampleTime(),
            sizeCapBytes = cap,
            sessionsExceedCap = lastPruneSessionsExceedCap,
            dbBytes = dbBytes,
            snapshotImagesBytes = snapBytes,
        )
        return deleted
    }

    private fun refreshUsageLocked(): StorageUsage {
        val dbBytes = db.databaseSizeBytes()
        val snapBytes = currentSnapshotImagesBytes()
        val cap = sizeCapBytes
        lastPruneSessionsExceedCap = when {
            dbBytes <= cap -> false
            !db.hasUnprotectedSamples() -> true
            else -> lastPruneSessionsExceedCap
        }
        val usage = StorageUsage(
            totalBytes = dbBytes + snapBytes,
            oldestSampleT = db.oldestSampleTime(),
            sizeCapBytes = cap,
            sessionsExceedCap = lastPruneSessionsExceedCap,
            dbBytes = dbBytes,
            snapshotImagesBytes = snapBytes,
        )
        _storageUsage.value = usage
        return usage
    }

    private fun currentSnapshotImagesBytes(): Long =
        runCatching { snapshotImagesBytes() }.getOrDefault(0L).coerceAtLeast(0L)

    private fun flushLocked(): Boolean {
        val samples: List<SampleRecord>
        val events: List<EventRecord>
        synchronized(queueLock) {
            if (pendingSamples.isEmpty() && pendingEvents.isEmpty()) return false
            samples = ArrayList(pendingSamples)
            events = ArrayList(pendingEvents)
            pendingSamples.clear()
            pendingEvents.clear()
        }
        db.insertBatch(samples, events)
        _lastWriteMs.value = clock()
        return true
    }

    companion object {
        const val DEFAULT_FLUSH_INTERVAL_MS = 3_000L
        private const val MAX_BUFFERED_SAMPLES = 200
        const val DEFAULT_SIZE_PRUNE_BATCH = 2_000
        private const val BACKUP_BATCH_SIZE = 500
        private const val PAGE_ROWS = 2_000
    }
}

/** Downsampled map track and cell-change events loaded from [MeasurementRepository]. */
data class TrackRangeResult(
    val samples: List<SignalSample>,
    val points: List<TrackPoint>,
    val events: List<CellEvent>,
    val totalLocatedCount: Int,
    val sampleCount: Int,
    val meanRsrp: Double?,
    /** Serving cells of the range as "plmn:rat:cellId". */
    val cells: Set<String>,
)

/** Result of importing a parsed log file into SQLite as a verified session. */
data class SessionImportResult(
    val session: SessionRecord,
    val insertedSamples: Int,
    val alreadyPresent: Boolean,
)
