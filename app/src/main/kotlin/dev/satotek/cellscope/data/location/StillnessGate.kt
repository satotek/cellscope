package dev.satotek.cellscope.data.location

import dev.satotek.cellscope.data.visits.SiteLocationEstimator

/** Fixes have to leave this radius to count as movement. */
const val STILL_RADIUS_M = 25.0

/** How long the phone has to stay put, or stay without a fix, before GPS is paused. */
const val STILL_WINDOW_MS = 3 * 60_000L

/**
 * Decides when GPS has stopped earning its power. Site estimation only uses observations at least
 * 20 m apart, so fixes from a phone lying still add nothing, and a receiver searching indoors
 * without a fix is the most expensive state GNSS has.
 *
 * It also remembers the serving cells seen at the current spot, per SIM. A pause is lifted by a
 * serving cell outside that set, so a phone that flips between two cells at home learns both and
 * stays paused instead of waking GPS on every reselection. Every SIM counts: the one on screen can
 * sit out of service for hours (it did overnight, and the phone left home unnoticed) while the
 * other still follows the phone from cell to cell.
 */
class StillnessGate(
    private val radiusM: Double = STILL_RADIUS_M,
    private val windowMs: Long = STILL_WINDOW_MS,
) {
    private var anchor: LocationReading? = null
    private var since = 0L
    private val cells = HashMap<Int, HashSet<Long>>()

    /** Forgets the spot entirely: GPS was off by setting, so nothing about the old place still holds. */
    fun clear(now: Long) {
        anchor = null
        cells.clear()
        since = now
    }

    /**
     * Restarts the window after a pause but keeps the spot, so a false wake-up at the same place
     * pauses again after one window instead of relearning the cells from scratch.
     */
    fun restart(now: Long) {
        since = now
    }

    fun onFix(fix: LocationReading, now: Long) {
        val a = anchor
        // Indoor fixes wander by their own error; only movement beyond it counts.
        val limit = maxOf(radiusM, (fix.accuracyM ?: 0f).toDouble())
        if (a == null || distance(a, fix) > limit) {
            anchor = fix
            since = now
            cells.clear()
        }
    }

    /** Serving cell id per subscription; a null id (no service, or withheld) teaches nothing. */
    fun onServingCells(serving: Map<Int, Long?>) {
        for ((sub, id) in serving) if (id != null) cells.getOrPut(sub) { HashSet() } += id
    }

    /** A SIM with no cell learned here yet, such as one that just came into service, proves nothing. */
    fun isNewCell(serving: Map<Int, Long?>): Boolean = serving.any { (sub, id) ->
        val known = cells[sub]
        id != null && !known.isNullOrEmpty() && id !in known
    }

    /** Some SIM is on a cell already seen at this spot: the best evidence a paused phone is still there. */
    fun isHere(serving: Map<Int, Long?>): Boolean = serving.any { (sub, id) -> id != null && cells[sub]?.contains(id) == true }

    fun isStill(now: Long): Boolean = now - since >= windowMs

    private fun distance(a: LocationReading, b: LocationReading) = SiteLocationEstimator.distanceMeters(
        a.coordinates.first,
        a.coordinates.second,
        b.coordinates.first,
        b.coordinates.second,
    )
}
