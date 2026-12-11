package dev.satotek.cellscope.data.location

import dev.satotek.cellscope.data.visits.SiteLocationEstimator

/** How long GPS may go without a usable fix before the request drops to low power. */
const val POOR_FIX_WINDOW_MS = 3 * 60_000L

/** How often low power is interrupted to try for a usable fix again. */
const val POOR_FIX_PROBE_EVERY_MS = 5 * 60_000L

/** How long such a try lasts. It outlasts one location batch, so fixes taken late in it still arrive. */
const val POOR_FIX_PROBE_MS = 90_000L

/**
 * Decides when high-accuracy GPS has stopped producing fixes worth keeping. Under a hall roof or
 * underground the receiver keeps searching at full power while the fused provider hands back
 * 100 m fixes that the track and site estimation drop anyway. Such a spot is not necessarily a
 * still one, so this runs alongside [StillnessGate] rather than inside it.
 *
 * Only a probe ends low power. A Wi-Fi fix there can look accurate, and leaving on it would flip
 * back to searching every few seconds in exactly the places this is meant for.
 */
class PoorFixGate(
    private val windowMs: Long = POOR_FIX_WINDOW_MS,
    private val probeEveryMs: Long = POOR_FIX_PROBE_EVERY_MS,
    private val probeMs: Long = POOR_FIX_PROBE_MS,
    private val maxAccuracyM: Float = SiteLocationEstimator.MAX_ACCURACY_M,
) {
    var lowPower = false
        private set
    private var probing = false
    private var since = 0L
    private var lastGood = 0L

    /** GPS was (re)started for a reason of its own, such as motion, so it gets a full window. */
    fun reset(now: Long) {
        lowPower = false
        probing = false
        since = now
        lastGood = now
    }

    fun onFix(accuracyM: Float?, at: Long) {
        if (accuracyM == null || !accuracyM.isFinite() || accuracyM > maxAccuracyM) return
        // A batched fix can arrive after the switch it should have prevented.
        if (lowPower && at < since) {
            lowPower = false
            probing = false
            since = at
        }
        if (!lowPower) {
            lastGood = maxOf(lastGood, at)
            probing = false
        }
    }

    /** Advances the schedule; true when [lowPower] changed and the request has to be redone. */
    fun update(now: Long): Boolean {
        if (lowPower) {
            if (now - since < probeEveryMs) return false
            lowPower = false
            probing = true
            since = now
            return true
        }
        val wait = if (probing) probeMs else windowMs
        if (now - maxOf(since, lastGood) < wait) return false
        lowPower = true
        probing = false
        since = now
        return true
    }
}
