package dev.satotek.cellscope.data.storage

import dev.satotek.cellscope.data.HistoryStore
import dev.satotek.cellscope.data.map.TrackDownsampler
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.replay.Track
import dev.satotek.cellscope.data.replay.TrackPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    private val retentionMs: Long = RetentionPolicy.DEFAULT_RETENTION_MS,
    private val pruneIntervalMs: Long = RetentionPolicy.PRUNE_INTERVAL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val queueLock = Any()
    private val pendingSamples = ArrayList<SampleRecord>()
    private val pendingEvents = ArrayList<EventRecord>()
    private val dbMutex = Mutex()

    private val _lastWriteMs = MutableStateFlow(0L)
    /** Epoch ms of the most recent committed batch; readers observe this to reload ranges. */
    val lastWriteMs: StateFlow<Long> = _lastWriteMs

    private val _sessions = MutableStateFlow<List<SessionRecord>>(emptyList())
    val sessions: StateFlow<List<SessionRecord>> = _sessions

    private val _activeSession = MutableStateFlow<SessionRecord?>(null)
    val activeSession: StateFlow<SessionRecord?> = _activeSession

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
            runCatching {
                dbMutex.withLock {
                    db.closeOrphanedSessions()
                    db.pruneOlderThan(clock() - retentionMs)
                    _sessions.value = db.listSessions()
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

    /** Appends one sample (and optional event) to the write buffer without touching disk. */
    fun enqueue(sample: SampleRecord, event: EventRecord? = null) {
        val shouldFlush: Boolean
        synchronized(queueLock) {
            pendingSamples.add(sample)
            if (event != null) pendingEvents.add(event)
            shouldFlush = pendingSamples.size >= MAX_BUFFERED_SAMPLES
        }
        if (shouldFlush) flush()
    }

    /** Schedules an asynchronous flush on [ioDispatcher] (safe to call from the main thread). */
    fun flush() {
        scope.launch(ioDispatcher) { flushNow() }
    }

    /** Commits all buffered samples and events in a single transaction on [ioDispatcher]. */
    suspend fun flushNow(): Boolean = withContext(ioDispatcher) {
        dbMutex.withLock { flushLocked() }
    }

    /** Runs 7-day retention pruning for rows outside all sessions. */
    suspend fun pruneNow(): Int = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            val deleted = db.pruneOlderThan(clock() - retentionMs)
            _sessions.value = db.listSessions()
            deleted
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
    ): SessionRecord = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            val existing = _activeSession.value
            if (existing != null) return@withLock existing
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
            created
        }
    }

    /** Closes the active recording session after flushing buffered samples. */
    suspend fun stopRecording(endAtMs: Long = clock()): SessionRecord? = withContext(ioDispatcher) {
        dbMutex.withLock {
            flushLocked()
            val current = _activeSession.value ?: return@withLock null
            val closedAt = endAtMs.coerceAtLeast(current.startT)
            db.closeSession(current.id, closedAt)
            _activeSession.value = null
            _sessions.value = db.listSessions()
            db.getSession(current.id)
        }
    }

    /** Marks the last [minutes] as a `saved` session. */
    suspend fun saveRecent(
        minutes: Int,
        nowMs: Long = clock(),
        subId: Int? = null,
    ): SessionRecord = withContext(ioDispatcher) {
        val safeMinutes = minutes.coerceAtLeast(1)
        val startT = nowMs - safeMinutes * 60_000L
        val name = SessionRecord.defaultName(startT)
        dbMutex.withLock {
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
            list.firstOrNull { it.id == id }
                ?: SessionRecord(id, startT, nowMs, SessionKind.SAVED, name, subId)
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
            if (stoppedActive) _activeSession.value = null
            db.deleteSessions(ids)
            _sessions.value = db.listSessions()
            stoppedActive
        }
    }

    /** Flushes buffered samples and loads the full sample rows belonging to [sessionId]. */
    suspend fun loadSessionSamples(sessionId: Long): Pair<SessionRecord, List<SampleRecord>> =
        withContext(ioDispatcher) {
            dbMutex.withLock {
                flushLocked()
                val session = db.getSession(sessionId)
                    ?: throw IllegalArgumentException("Session $sessionId not found")
                session to db.querySessionSamples(session)
            }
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
            if (subId != null) {
                db.querySamples(fromT, toT, subId = subId, includePassive = true)
            } else {
                val active = db.querySamples(fromT, toT, subId = null, includePassive = false)
                active.ifEmpty { db.querySamples(fromT, toT, subId = null, includePassive = true) }
            }
        }
        buildTrackRange(rows, maxPoints)
    }

    /** Loads a saved or active session's track on [ioDispatcher], downsampling if above [maxPoints]. */
    suspend fun loadSessionTrack(
        sessionId: Long,
        maxPoints: Int = TrackDownsampler.DEFAULT_MAX_POINTS,
    ): Pair<SessionRecord, TrackRangeResult> = withContext(ioDispatcher) {
        val (session, rows) = dbMutex.withLock {
            flushLocked()
            val sess = db.getSession(sessionId)
                ?: throw IllegalArgumentException("Session $sessionId not found")
            sess to db.querySessionSamples(sess)
        }
        session to buildTrackRange(rows, maxPoints)
    }

    private fun buildTrackRange(rows: List<SampleRecord>, maxPoints: Int): TrackRangeResult {
        val allSamples = rows.map { it.toSignalSample() }
        val events = HistoryStore.eventsFrom(allSamples)
        val located = allSamples.filter { it.lat?.isFinite() == true && it.lon?.isFinite() == true }
        val eventTs = events.mapTo(HashSet(events.size)) { it.t }
        val kept = TrackDownsampler.downsample(located, eventTs, maxPoints)
        return TrackRangeResult(
            samples = kept,
            points = Track.points(kept),
            events = events,
            totalLocatedCount = located.size,
        )
    }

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
            db.clearUnprotected()
            _lastWriteMs.value = clock()
            _sessions.value = db.listSessions()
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
    }
}

/** Downsampled map track and cell-change events loaded from [MeasurementRepository]. */
data class TrackRangeResult(
    val samples: List<SignalSample>,
    val points: List<TrackPoint>,
    val events: List<CellEvent>,
    val totalLocatedCount: Int,
)
