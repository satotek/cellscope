package dev.satotek.cellscope.data.visits

import java.util.TimeZone

/**
 * That a cell was used on a local day, and between which times. Kept apart from the samples, which
 * retention deletes, so the ledger still knows when a place was visited years later.
 */
data class CellDay(
    val cellKey: String,
    /** Days since 1970-01-01 on the phone's own calendar at the time. */
    val day: Long,
    val firstT: Long,
    val lastT: Long,
    val bestRsrp: Int?,
) {
    fun merge(other: CellDay): CellDay {
        require(cellKey == other.cellKey && day == other.day)
        return copy(
            firstT = minOf(firstT, other.firstT),
            lastT = maxOf(lastT, other.lastT),
            bestRsrp = listOfNotNull(bestRsrp, other.bestRsrp).maxOrNull(),
        )
    }

    companion object {
        fun dayOf(t: Long, tz: TimeZone = TimeZone.getDefault()): Long = Math.floorDiv(t + tz.getOffset(t), 86_400_000L)
    }
}

/**
 * The user's own name and note for a site. Its own record because a site seen without GPS has no
 * [VisitedSite], and because forgetting a bad location estimate must not take the name with it.
 */
data class SiteLabel(val siteKey: String, val name: String, val note: String, val modifiedAt: Long) {
    val isBlank: Boolean get() = name.isBlank() && note.isBlank()
}

/** One day of [CellDay]s of a site's cells, as the site's page lists them. */
data class SiteDay(val day: Long, val firstT: Long, val lastT: Long, val cells: Int, val bestRsrp: Int?) {
    companion object {
        /** Newest day first. */
        fun of(days: List<CellDay>): List<SiteDay> = days.groupBy { it.day }.map { (day, rows) ->
            SiteDay(
                day = day,
                firstT = rows.minOf { it.firstT },
                lastT = rows.maxOf { it.lastT },
                cells = rows.distinctBy { it.cellKey }.size,
                bestRsrp = rows.mapNotNull { it.bestRsrp }.maxOrNull(),
            )
        }.sortedByDescending { it.day }
    }
}
