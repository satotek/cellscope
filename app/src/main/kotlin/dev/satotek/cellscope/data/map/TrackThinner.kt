package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.SignalSample

/**
 * Drops samples of a long track while they stream in, so a week need not fit in memory before
 * [TrackDownsampler] picks what to draw. A phone lies still most of the day: a sample goes when both
 * samples around it have its cell and position. The first and last of every [SLOT_MS] stay, so no
 * pause appears that was not logged, and so do both ends of every cell change and movement.
 */
class TrackThinner(private val enabled: Boolean) {
    private val kept = ArrayList<SignalSample>()
    private var last: SignalSample? = null
    private var lastRepeats = false

    fun add(s: SignalSample) {
        if (!enabled) {
            kept.add(s)
            return
        }
        val prev = last
        val repeats = prev != null && repeats(prev, s)
        if (prev != null && !(lastRepeats && repeats)) kept.add(prev)
        last = s
        lastRepeats = repeats
    }

    fun finish(): List<SignalSample> {
        last?.let { kept.add(it) }
        last = null
        return kept
    }

    private fun repeats(a: SignalSample, b: SignalSample) =
        a.pci == b.pci && a.band == b.band && a.rat == b.rat && a.lat == b.lat && a.lon == b.lon && a.t / SLOT_MS == b.t / SLOT_MS

    companion object {
        /** Half of the pause at which a track is broken, so thinning cannot open one. */
        const val SLOT_MS = TrackGeoJson.GAP_MS / 2
    }
}
