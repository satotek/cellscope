package dev.satotek.cellscope.data.storage

/**
 * Pure retention and session-membership rules shared by SQLite queries, in-memory fakes, and tests.
 * Keeps the exact boundary semantics in one place so retention never deletes rows inside a session.
 */
object RetentionPolicy {
    /** Default retention horizon: 7 days for samples and events outside any session. */
    const val DEFAULT_RETENTION_MS = 7L * 24 * 60 * 60_000L

    /** Background pruning cadence. */
    const val PRUNE_INTERVAL_MS = 60 * 60_000L

    /** Returns true when a row at [t] (for [subId]) falls within [session]'s protected range. */
    fun matchesSession(t: Long, subId: Int?, session: SessionRecord): Boolean {
        if (t < session.startT) return false
        if (session.endT != null && t > session.endT) return false
        if (session.subId != null && subId != session.subId) return false
        return true
    }

    /** Returns true when a row is covered by at least one session and must survive pruning. */
    fun isProtected(t: Long, subId: Int?, sessions: List<SessionRecord>): Boolean =
        sessions.any { matchesSession(t, subId, it) }

    /** Returns true when a row is older than [cutoffT] and not covered by any session. */
    fun shouldPrune(t: Long, subId: Int?, cutoffT: Long, sessions: List<SessionRecord>): Boolean =
        t < cutoffT && !isProtected(t, subId, sessions)

    /**
     * Selects samples belonging to [session] for replay or export.
     * When [session.subId] is null (all SIMs), prefers active observations (`passive == false`) so
     * standby SIM rows do not interleave at identical timestamps; falls back to all rows if none.
     */
    fun selectSessionSamples(samples: List<SampleRecord>, session: SessionRecord): List<SampleRecord> {
        val inRange = samples.filter { matchesSession(it.t, it.subId, session) }
            .sortedWith(compareBy<SampleRecord> { it.t }.thenBy { it.id })
        if (session.subId != null) return inRange
        val active = inRange.filter { !it.passive }
        return active.ifEmpty { inRange }
    }
}
