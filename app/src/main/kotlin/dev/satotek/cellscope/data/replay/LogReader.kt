package dev.satotek.cellscope.data.replay

import dev.satotek.cellscope.data.map.TrackDownsampler
import dev.satotek.cellscope.data.map.TrackThinner
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.PingStats
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.engine.HistoryStore

data class ReplayData(
    val samples: List<SignalSample>,
    val events: List<CellEvent>,
    val track: List<TrackPoint> = Track.points(samples),
    /** What was thinned away to get [samples]; null when they are complete. */
    val thinned: Thinned? = null,
) {
    /** What can no longer be told from thinned samples. */
    data class Thinned(val sampleCount: Int, val pauses: List<LongRange>, val ping: PingStats)

    val sampleCount get() = thinned?.sampleCount ?: samples.size

    /** These samples with [closer]'s in place of the ones it covers. */
    fun samplesWith(closer: ReplayData?): List<SignalSample> {
        val from = closer?.samples?.firstOrNull()?.t ?: return samples
        val to = closer.samples.last().t
        return samples.filter { it.t < from } + closer.samples + samples.filter { it.t > to }
    }
}

object LogReader {
    /** Loads a stored session for replay, or only its part inside [within], thinned as [ReplayThinner] does. */
    suspend fun loadSession(
        repository: MeasurementRepository,
        sessionId: Long,
        within: LongRange? = null,
        thinAbove: Int = ReplayThinner.THIN_ABOVE,
        now: Long = System.currentTimeMillis(),
    ): ReplayData {
        val session = repository.session(sessionId)
        val from = maxOf(session.startT, within?.first ?: Long.MIN_VALUE)
        val to = minOf(session.endT ?: now, within?.last ?: Long.MAX_VALUE)
        val thinner = ReplayThinner(from, to, thinAbove)
        val track = TrackThinner(enabled = true)
        val events = ArrayList<CellEvent>()
        var prev: SignalSample? = null
        repository.forEachSessionPage(session, within, withNeighbours = false) { page ->
            for (row in page) {
                val s = row.toSignalSample()
                prev?.let { HistoryStore.eventOrNull(it, s) }?.let(events::add)
                prev = s
                if (s.lat != null && s.lon != null) track.add(s)
                thinner.add(row)
            }
        }
        val kept = thinner.finish()
        val neighbours = repository.neighboursOf(kept.map { it.id })
        val samples = kept.map { r -> (neighbours[r.id]?.let { r.copy(neighbours = it) } ?: r).toSignalSample() }
        val thinned = thinner.thinned() ?: return ReplayData(samples, events)
        val route = TrackDownsampler.downsample(track.finish(), events.mapTo(HashSet()) { it.t })
        return ReplayData(samples, events, Track.points(route), thinned)
    }
}
