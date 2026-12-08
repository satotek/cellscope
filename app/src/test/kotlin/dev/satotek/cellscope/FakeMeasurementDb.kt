package dev.satotek.cellscope

import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord

/** In-memory [MeasurementDb] matching [CellScopeDatabase] semantics for pure-JVM tests. */
class FakeMeasurementDb(
    var bytesPerSample: Long = 256L,
) : MeasurementDb {
    private var nextSampleId = 1L
    private var nextEventId = 1L
    private var nextSessionId = 1L

    val samples = ArrayList<SampleRecord>()
    val events = ArrayList<EventRecord>()
    val sessions = ArrayList<SessionRecord>()
    var batchInsertCount = 0; private set
    var reclaimSpaceCount = 0; private set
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

    override fun querySessionSamples(session: SessionRecord): List<SampleRecord> =
        RetentionPolicy.selectSessionSamples(samples, session)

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

    override fun getSession(id: Long): SessionRecord? =
        sessions.firstOrNull { it.id == id }?.let(::withCount)

    override fun findSession(startT: Long, endT: Long?, kind: SessionKind, subId: Int?): SessionRecord? =
        sessions.firstOrNull {
            it.startT == startT && it.endT == endT && it.kind == kind && it.subId == subId
        }?.let(::withCount)

    override fun deleteSessions(ids: Collection<Long>) {
        val set = ids.toSet()
        sessions.removeAll { it.id in set }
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

    override fun activeDataBytes(): Long = samples.size * bytesPerSample

    override fun oldestSampleTime(): Long? = samples.minOfOrNull { it.t }

    override fun unprotectedSampleCount(): Int =
        samples.count { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }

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

    override fun forEachUnprotectedSampleBatch(
        batchSize: Int,
        consumer: (List<SampleRecord>) -> Unit,
    ) {
        val step = batchSize.coerceAtLeast(1)
        val unprotected = samples
            .filter { !RetentionPolicy.isProtected(it.t, it.subId, sessions) }
            .sortedWith(compareBy<SampleRecord> { it.t }.thenBy { it.id })
        var idx = 0
        while (idx < unprotected.size) {
            val end = (idx + step).coerceAtMost(unprotected.size)
            consumer(unprotected.subList(idx, end))
            idx = end
        }
    }

    private fun withCount(s: SessionRecord): SessionRecord {
        val count = samples.count { m ->
            RetentionPolicy.matchesSession(m.t, m.subId, s) && (s.subId != null || !m.passive)
        }
        return s.copy(sampleCount = count)
    }
}
