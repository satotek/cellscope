package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.replay.TrackPoint
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.engine.HistoryStore
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

/**
 * Downsamples large database tracks to keep MapLibre GeoJSON feature counts and Compose state
 * fast on multi-hour drives, while preserving cell changes and logging gaps.
 */
object TrackDownsampler {
    const val DEFAULT_MAX_POINTS = 8_000

    /** While moving, a sample is kept at least this often; well under the pause that breaks the line. */
    private const val BRIDGE_MS = TrackGeoJson.GAP_MS / 2

    /** Less movement than this between two kept samples is fix noise, not travel. */
    private const val BRIDGE_MIN_M = 20.0

    /**
     * Reduces [samples] to at most [maxPoints] entries in chronological order.
     * Keeps, in this order of priority: both ends, every logging gap (> [TrackGeoJson.GAP_MS]) or
     * position jump, and enough of every movement that thinning itself opens no gap; then samples
     * adjacent to a cell change (from consecutive samples or [eventTimestamps]); then an even spread
     * over the rest. A week of train rides has more cell changes than [maxPoints], and keeping those
     * first left nothing of the line between them.
     */
    // Both ends of a jump are kept, or thinning could hide it and the track would join across.
    private fun jumps(a: SignalSample, b: SignalSample): Boolean {
        val aLat = a.lat ?: return false
        val aLon = a.lon ?: return false
        val bLat = b.lat ?: return false
        val bLon = b.lon ?: return false
        return TrackGeoJson.breaksBetween(TrackPoint(a.t, aLat, aLon, null), TrackPoint(b.t, bLat, bLon, null))
    }

    fun downsample(
        samples: List<SignalSample>,
        eventTimestamps: Set<Long> = emptySet(),
        maxPoints: Int = DEFAULT_MAX_POINTS,
    ): List<SignalSample> {
        if (maxPoints <= 0 || samples.isEmpty()) return emptyList()
        if (samples.size <= maxPoints) return samples
        if (maxPoints == 1) return listOf(samples.first())

        val n = samples.size
        val mandatory = BooleanArray(n)
        mandatory[0] = true
        mandatory[n - 1] = true
        val route = BooleanArray(n)
        route[0] = true
        route[n - 1] = true
        var bridge = 0

        for (i in 1 until n) {
            val prev = samples[i - 1]
            val cur = samples[i]
            if (cur.t - prev.t > TrackGeoJson.GAP_MS || jumps(prev, cur)) {
                route[i - 1] = true
                route[i] = true
                bridge = i
            } else if (cur.t - samples[bridge].t >= BRIDGE_MS && metres(samples[bridge], cur) >= BRIDGE_MIN_M) {
                // The sample before it too, or setting off after a stop would leave a gap.
                route[i - 1] = true
                route[i] = true
                bridge = i
            }
            if (route[i - 1] || HistoryStore.eventOrNull(prev, cur) != null) mandatory[i - 1] = true
            if (route[i] || HistoryStore.eventOrNull(prev, cur) != null) mandatory[i] = true
            if (cur.t in eventTimestamps) {
                mandatory[i] = true
            }
        }
        // Events may have fired on a sample without GPS coordinates; snap each to the nearest kept fix.
        for (t in eventTimestamps) {
            val idx = nearestIndex(samples, t)
            mandatory[idx] = true
        }

        val mandatoryIndices = ArrayList<Int>()
        val optionalIndices = ArrayList<Int>()
        for (i in 0 until n) {
            if (mandatory[i]) mandatoryIndices.add(i) else optionalIndices.add(i)
        }

        if (mandatoryIndices.size >= maxPoints) {
            val (routeIndices, eventIndices) = mandatoryIndices.partition { route[it] }
            if (routeIndices.size >= maxPoints) return stride(routeIndices, maxPoints).map { samples[it] }
            return (routeIndices + stride(eventIndices, maxPoints - routeIndices.size)).sorted().map { samples[it] }
        }

        val budget = maxPoints - mandatoryIndices.size
        val picked = mandatory.copyOf()
        val optSize = optionalIndices.size
        if (budget > 0 && optSize > 0) {
            val count = minOf(budget, optSize)
            for (k in 0 until count) {
                val pos = ((k.toLong() * optSize) / count).toInt()
                picked[optionalIndices[pos]] = true
            }
        }

        val out = ArrayList<SignalSample>(maxPoints)
        for (i in 0 until n) {
            if (picked[i]) out.add(samples[i])
        }
        return out
    }

    /** [count] of [indices], evenly spread and including both ends when there is room for them. */
    private fun stride(indices: List<Int>, count: Int): List<Int> = when {
        count <= 0 -> emptyList()
        indices.size <= count -> indices
        count == 1 -> listOf(indices.first())
        else -> List(count) { k -> indices[((k.toLong() * (indices.size - 1)) / (count - 1)).toInt()] }
    }

    private fun metres(a: SignalSample, b: SignalSample): Double {
        val aLat = a.lat ?: return 0.0
        val aLon = a.lon ?: return 0.0
        return SiteLocationEstimator.distanceMeters(aLat, aLon, b.lat ?: return 0.0, b.lon ?: return 0.0)
    }

    /** Epoch ms of local midnight (00:00:00.000) for the calendar day containing [nowMs]. */
    fun startOfDayMs(nowMs: Long, tz: TimeZone = TimeZone.getDefault()): Long {
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun nearestIndex(samples: List<SignalSample>, t: Long): Int {
        val i = samples.binarySearchBy(t) { it.t }
        if (i >= 0) return i
        val ins = -i - 1
        val prev = (ins - 1).coerceIn(0, samples.lastIndex)
        val next = ins.coerceIn(0, samples.lastIndex)
        return if (abs(samples[prev].t - t) <= abs(samples[next].t - t)) prev else next
    }
}
