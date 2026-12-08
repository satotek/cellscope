package dev.satotek.cellscope

import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord

/** In-memory [MeasurementDb] matching [CellScopeDatabase] semantics for pure-JVM tests. */
class FakeMeasurementDb : MeasurementDb {
    private var nextSampleId = 1L
    private var nextEventId = 1L
    private var nextSessionId = 1L

    val samples = ArrayList<SampleRecord>()
    val events = ArrayList<EventRecord>()
    val sessions = ArrayList<SessionRecord>()
    var batchInsertCount = 0; private set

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

    private fun withCount(s: SessionRecord): SessionRecord {
        val count = samples.count { m ->
            RetentionPolicy.matchesSession(m.t, m.subId, s) && (s.subId != null || !m.passive)
        }
        return s.copy(sampleCount = count)
    }
}
