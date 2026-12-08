package dev.satotek.cellscope.data.storage

/**
 * Pure retention and session-membership rules shared by SQLite queries, in-memory fakes, and tests.
 * Keeps the exact boundary semantics in one place so retention never deletes rows inside a session.
 */
object RetentionPolicy {
    const val BYTES_PER_MB = 1024L * 1024L

    val RETENTION_DAY_OPTIONS = listOf(1, 3, 7, 14, 30)
    const val DEFAULT_RETENTION_DAYS = 7

    val SIZE_CAP_MB_OPTIONS = listOf(100, 200, 500, 1024)
    const val DEFAULT_SIZE_CAP_MB = 500

    /** Default retention horizon: 7 days for samples and events outside any session. */
    const val DEFAULT_RETENTION_MS = DEFAULT_RETENTION_DAYS * 24L * 60 * 60_000L

    /** Default database size cap: 500 MB (samples inside sessions are never deleted to meet it). */
    const val DEFAULT_SIZE_CAP_BYTES = DEFAULT_SIZE_CAP_MB * BYTES_PER_MB

    /** Background pruning cadence. */
    const val PRUNE_INTERVAL_MS = 60 * 60_000L

    fun normalizeRetentionDays(days: Int): Int =
        if (days in RETENTION_DAY_OPTIONS) days else DEFAULT_RETENTION_DAYS

    fun normalizeSizeCapMb(mb: Int): Int =
        if (mb in SIZE_CAP_MB_OPTIONS) mb else DEFAULT_SIZE_CAP_MB

    fun retentionMsForDays(days: Int): Long =
        days.coerceAtLeast(1) * 24L * 60 * 60_000L

    fun sizeCapBytesForMb(mb: Int): Long =
        mb.coerceAtLeast(1) * BYTES_PER_MB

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
