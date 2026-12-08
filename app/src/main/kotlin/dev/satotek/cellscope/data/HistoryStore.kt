package dev.satotek.cellscope.data

import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord

/**
 * In-memory 60-minute cache per SIM backed by the SQLite measurement store.
 * Live additions appear immediately and are queued for batched DB writes; on startup the cache is
 * hydrated from the DB so charts, stats, tracks, and HUDs survive process death.
 */
object HistoryStore {
    /** Kept by time, not count, so the longest chart range stays full at any poll interval. */
    const val RETENTION_MS = 60 * 60_000L
    // Backstop if timestamps stop advancing; the fastest poll (500 ms) needs 7200 for an hour.
    private const val MAX = 10_000
    private const val MAX_EVENTS = 200

    private class Buffer {
        val samples = ArrayDeque<SignalSample>()
        val events = ArrayDeque<CellEvent>()
    }

    private val buffers = HashMap<Int, Buffer>()
    private var writeSink: ((SampleRecord, EventRecord?) -> Unit)? = null

    /** Connects the live cache to a batched DB sink (or null to detach in tests). */
    @Synchronized fun attach(sink: ((SampleRecord, EventRecord?) -> Unit)?) {
        writeSink = sink
    }

    /** PCI / band / RAT change between two consecutive samples. Pure; used by live add and log replay. */
    fun eventOrNull(prev: SignalSample, next: SignalSample): CellEvent? {
        if (prev.pci != null && next.pci != null && (prev.pci != next.pci || prev.band != next.band || prev.rat != next.rat)) {
            return CellEvent(next.t, prev, next)
        }
        return null
    }

    fun eventsFrom(samples: List<SignalSample>): List<CellEvent> = buildList {
        samples.zipWithNext { a, b -> eventOrNull(a, b)?.let { add(it) } }
    }

    /** Adds a lightweight [SignalSample] (used by tests and callers without full serving metadata). */
    @Synchronized fun add(subId: Int, s: SignalSample): CellEvent? {
        val event = appendToBuffer(subId, s)
        writeSink?.let { sink ->
            sink(SampleRecord.fromSignalSample(subId, s), event?.let { EventRecord.fromCellEvent(subId, it) })
        }
        return event
    }

    /** Adds a full [SampleRecord] to the live cache and queues both sample and detected event for DB write. */
    @Synchronized fun addRecord(
        subId: Int,
        record: SampleRecord,
        sample: SignalSample = record.toSignalSample(),
    ): CellEvent? {
        val event = appendToBuffer(subId, sample)
        writeSink?.invoke(record, event?.let { EventRecord.fromCellEvent(subId, it) })
        return event
    }

    /** Loads the last [RETENTION_MS] from [repository] and merges it ahead of any live samples. */
    suspend fun hydrate(repository: MeasurementRepository, nowMs: Long = System.currentTimeMillis()) {
        val loaded = repository.loadRecentSamples(RETENTION_MS)
            .mapValues { (_, records) -> records.map { it.toSignalSample() } }
        hydrateFrom(loaded, nowMs)
    }

    /**
     * Merges pre-loaded per-SIM samples into the cache without clobbering live ticks that arrived
     * while the DB read was in flight.
     */
    @Synchronized fun hydrateFrom(samplesBySubId: Map<Int, List<SignalSample>>, nowMs: Long) {
        val minT = nowMs - RETENTION_MS
        for ((subId, loaded) in samplesBySubId) {
            if (loaded.isEmpty()) continue
            val b = buffers.getOrPut(subId) { Buffer() }
            val live = b.samples.toList()
            val earliestLiveT = live.firstOrNull()?.t
            val merged = ArrayList<SignalSample>(loaded.size + live.size)
            for (s in loaded) {
                if (s.t >= minT && (earliestLiveT == null || s.t < earliestLiveT)) {
                    merged.add(s)
                }
            }
            merged.addAll(live)
            if (merged.isEmpty()) continue

            b.samples.clear()
            b.events.clear()
            val cutoff = maxOf(minT, merged.last().t - RETENTION_MS)
            val startIdx = (merged.size - MAX).coerceAtLeast(0)
            for (i in startIdx until merged.size) {
                val s = merged[i]
                if (s.t >= cutoff) b.samples.addLast(s)
            }
            val rebuilt = eventsFrom(b.samples.toList())
            val evStart = (rebuilt.size - MAX_EVENTS).coerceAtLeast(0)
            for (i in evStart until rebuilt.size) {
                val e = rebuilt[i]
                if (e.t >= cutoff) b.events.addLast(e)
            }
        }
    }

    private fun appendToBuffer(subId: Int, s: SignalSample): CellEvent? {
        val b = buffers.getOrPut(subId) { Buffer() }
        val prev = b.samples.lastOrNull()
        val event = if (prev != null) eventOrNull(prev, s) else null
        if (event != null) {
            b.events.addLast(event)
            while (b.events.size > MAX_EVENTS) b.events.removeFirst()
        }
        b.samples.addLast(s)
        val cutoff = s.t - RETENTION_MS
        while (b.samples.size > MAX || b.samples.first().t < cutoff) b.samples.removeFirst()
        while (b.events.isNotEmpty() && b.events.first().t < cutoff) b.events.removeFirst()
        return event
    }

    @Synchronized fun samples(subId: Int): List<SignalSample> = buffers[subId]?.samples?.toList().orEmpty()
    @Synchronized fun events(subId: Int): List<CellEvent> = buffers[subId]?.events?.toList().orEmpty()
    /** Drops the in-memory cache of SIMs that are no longer active. */
    @Synchronized fun retain(subIds: Set<Int>) { buffers.keys.retainAll(subIds) }
    @Synchronized fun clear() { buffers.clear() }
}
