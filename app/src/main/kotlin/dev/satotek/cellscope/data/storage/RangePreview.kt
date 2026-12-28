package dev.satotek.cellscope.data.storage

import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.engine.HistoryStore

/**
 * What a "save recent" range would contain, reduced to what fits in a dialog: a bucketed RSRP line,
 * where cells changed, and the totals. A day can hold tens of thousands of samples, so the line is
 * averaged into a fixed number of buckets instead of handing every point to the canvas.
 */
data class RangePreview(
    val fromT: Long,
    val toT: Long,
    val sampleCount: Int,
    val cellChanges: Int,
    /** Mean RSRP per bucket across the range; null where a bucket has no reading. */
    val rsrp: List<Float?>,
    /** Cell-change positions as fractions of the range, 0 at [fromT] and 1 at [toT]. */
    val changeAt: List<Float>,
) {
    companion object {
        const val BUCKETS = 120

        /** As a start time: from the oldest measurement no session keeps yet. */
        const val FROM_OLDEST_UNSAVED = Long.MIN_VALUE

        fun of(fromT: Long, toT: Long, samples: List<SignalSample>, buckets: Int = BUCKETS): RangePreview {
            val span = (toT - fromT).coerceAtLeast(1L)
            val sums = DoubleArray(buckets)
            val counts = IntArray(buckets)
            for (s in samples) {
                val v = s.rsrp ?: s.nrRsrp ?: continue
                val i = (((s.t - fromT).toDouble() / span) * buckets).toInt().coerceIn(0, buckets - 1)
                sums[i] += v
                counts[i]++
            }
            val events = HistoryStore.eventsFrom(samples)
            return RangePreview(
                fromT = fromT,
                toT = toT,
                sampleCount = samples.size,
                cellChanges = events.size,
                rsrp = List(buckets) { i -> if (counts[i] == 0) null else (sums[i] / counts[i]).toFloat() },
                changeAt = events.map { ((it.t - fromT).toFloat() / span).coerceIn(0f, 1f) },
            )
        }
    }
}
