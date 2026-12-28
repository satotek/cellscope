package dev.satotek.cellscope.ui.map

import dev.satotek.cellscope.data.map.TrackDownsampler

/** Which stretch of time the map draws. Kept in settings as [encode]d text, so it opens where it was left. */
sealed interface MapPeriod {
    /** The last minutes, from the hour held in memory. */
    data class Live(val minutes: Int) : MapPeriod

    /** The last hours, from the database. */
    data class Recent(val hours: Int) : MapPeriod
    data object Today : MapPeriod

    /** Whole local days, from midnight to the last millisecond, saved as a session or not. */
    data class Range(val from: Long, val to: Long) : MapPeriod
    data class Session(val id: Long, val name: String) : MapPeriod

    /**
     * Looked back on rather than watched: the map shows totals instead of the current reading, and
     * new fixes are not added.
     */
    val past: Boolean
        get() = this is Range || this is Session || (this is Recent && hours > 24)

    /** From the database, with new fixes appended as they come. */
    val growing: Boolean
        get() = this == Today || (this is Recent && !past)

    /** The time it covers at [now]; null for a session, which knows its own. */
    fun bounds(now: Long): LongRange? = when (this) {
        is Live -> now - minutes * 60_000L..now
        is Recent -> now - hours * 3_600_000L..now
        Today -> TrackDownsampler.startOfDayMs(now)..now
        is Range -> from..minOf(to, now)
        is Session -> null
    }

    fun encode(): String = when (this) {
        is Live -> "live:$minutes"
        is Recent -> "recent:$hours"
        Today -> "today"
        is Range -> "range:$from:$to"
        is Session -> "session:$id:$name"
    }

    companion object {
        val DEFAULT = Live(60)

        /** Anything unreadable, such as a value from a newer version, is the default. */
        fun decode(raw: String): MapPeriod {
            // The name comes last and may hold colons itself.
            val p = raw.split(":", limit = 3)
            fun long(i: Int) = p.getOrNull(i)?.toLongOrNull()?.takeIf { it > 0 }
            fun int(i: Int) = p.getOrNull(i)?.toIntOrNull()?.takeIf { it > 0 }
            return when (p[0]) {
                // More than the hour in memory would silently show less than it says.
                "live" -> int(1)?.takeIf { it <= 60 }?.let(::Live)

                "recent" -> int(1)?.let(::Recent)

                "today" -> Today

                "range" -> long(1)?.let { from -> long(2)?.takeIf { it > from }?.let { Range(from, it) } }

                "session" -> long(1)?.let { Session(it, p.getOrElse(2) { "" }) }

                else -> null
            } ?: DEFAULT
        }
    }
}
