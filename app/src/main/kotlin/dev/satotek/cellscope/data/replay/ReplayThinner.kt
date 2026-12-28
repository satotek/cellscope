package dev.satotek.cellscope.data.replay

import dev.satotek.cellscope.data.model.PingStats
import dev.satotek.cellscope.data.storage.SampleRecord
import kotlin.math.abs

/** Samples further apart than this were not recorded in one go; a chart shows the time between as a pause. */
const val RECORDING_GAP_MS = 60_000L

/**
 * Keeps what a chart of a long session shows while its samples stream in, since a week of them does
 * not fit in memory. Up to [thinAbove] all stay. Beyond that the time between [from] and [to] is cut
 * into slots about as wide as a line, and each keeps its first and last sample and those holding
 * the extremes of every charted metric, so peaks and drops do not disappear. Both ends of a pause
 * stay as well.
 */
class ReplayThinner(private val from: Long, to: Long, private val thinAbove: Int = THIN_ABOVE) {
    private val span = (to - from).coerceAtLeast(1L)
    private val kept = ArrayList<SampleRecord>()
    private val pauses = ArrayList<LongRange>()
    private val ping = PingCounter()
    private var count = 0
    private var last: SampleRecord? = null
    private var thinning = false

    private var slot = -1L
    private val slotRows = ArrayList<SampleRecord>()

    fun add(r: SampleRecord) {
        count++
        ping.add(r.rttMs)
        last?.let { if (r.t - it.t > RECORDING_GAP_MS) pauses.add(it.t..r.t) }
        last = r
        if (!thinning) {
            kept.add(r)
            if (kept.size <= thinAbove) return
            thinning = true
            val all = kept.toList()
            kept.clear()
            all.forEach(::addToSlot)
        } else {
            addToSlot(r)
        }
    }

    fun finish(): List<SampleRecord> {
        closeSlot()
        return kept
    }

    /** Null while every sample was kept. */
    fun thinned(): ReplayData.Thinned? = if (thinning) ReplayData.Thinned(count, pauses, ping.stats()) else null

    private fun addToSlot(r: SampleRecord) {
        val s = (r.t - from) * SLOTS / span
        // A pause also ends the slot: its first and last sample are then the ends of the pause.
        val afterPause = slotRows.isNotEmpty() && r.t - slotRows.last().t > RECORDING_GAP_MS
        if (s != slot || afterPause) closeSlot()
        slot = s
        slotRows.add(r)
    }

    private fun closeSlot() {
        if (slotRows.size <= 2) {
            kept.addAll(slotRows)
        } else {
            val picks = HashSet<Long>()
            picks.add(slotRows.first().id)
            picks.add(slotRows.last().id)
            for (metric in EXTREMES) {
                slotRows.filter { metric(it) != null }.minByOrNull { metric(it)!! }?.let { picks.add(it.id) }
                slotRows.filter { metric(it) != null }.maxByOrNull { metric(it)!! }?.let { picks.add(it.id) }
            }
            slotRows.filterTo(kept) { it.id in picks }
        }
        slotRows.clear()
    }

    companion object {
        /** A little over two hours at one sample a second. */
        const val THIN_ABOVE = 8_000

        private const val SLOTS = 600L

        private val EXTREMES: List<(SampleRecord) -> Double?> = listOf(
            { it.rsrp?.toDouble() },
            { it.rsrq?.toDouble() },
            { it.sinr?.toDouble() },
            { it.nrRsrp?.toDouble() },
            { it.rxBps?.toDouble() },
            { it.txBps?.toDouble() },
            { it.rttMs?.takeIf { ms -> ms.isFinite() } },
        )
    }
}

/** [PingStats] over round trips given one by one: null is no probe, a negative one was lost. */
class PingCounter {
    private var sent = 0
    private var lost = 0
    private var min = Double.MAX_VALUE
    private var max = 0.0
    private var sum = 0.0
    private var change = 0.0
    private var prev: Double? = null

    fun add(rttMs: Double?) {
        if (rttMs == null || rttMs.isNaN()) return
        sent++
        if (rttMs < 0) {
            lost++
            return
        }
        min = minOf(min, rttMs)
        max = maxOf(max, rttMs)
        sum += rttMs
        prev?.let { change += abs(rttMs - it) }
        prev = rttMs
    }

    fun stats(): PingStats {
        val ok = sent - lost
        return PingStats(
            sent,
            lost,
            min.takeIf { ok > 0 },
            if (ok > 0) sum / ok else null,
            max.takeIf { ok > 0 },
            if (ok > 1) change / (ok - 1) else null,
        )
    }
}
