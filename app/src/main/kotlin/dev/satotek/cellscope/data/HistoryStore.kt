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
class HistoryStore {
    private class BufferedSample(val record: SampleRecord, var persisted: Boolean)
    private class BufferedEvent(val event: EventRecord, var persisted: Boolean)

    private class Buffer {
        val samples = ArrayDeque<SignalSample>()
        val events = ArrayDeque<CellEvent>()
        // Full records retained alongside lightweight chart samples so Save recent / retroactive
        // recording can flush complete metadata into SQLite when always-record is off.
        val records = ArrayDeque<BufferedSample>()
        val eventRecords = ArrayDeque<BufferedEvent>()
    }

    private val buffers = HashMap<Int, Buffer>()
    private var writeSink: ((SampleRecord, EventRecord?) -> Boolean)? = null

    /** Connects the live cache to a batched DB sink (or null to detach in tests). */
    @Synchronized fun attach(sink: ((SampleRecord, EventRecord?) -> Boolean)?) {
        writeSink = sink
    }

    /** Adds a lightweight [SignalSample] (used by tests and callers without full serving metadata). */
    @Synchronized fun add(subId: Int, s: SignalSample): CellEvent? =
        addRecord(subId, SampleRecord.fromSignalSample(subId, s), s)

    /** Adds a full [SampleRecord] to the live cache and queues both sample and detected event for DB write. */
    @Synchronized fun addRecord(
        subId: Int,
        record: SampleRecord,
        sample: SignalSample = record.toSignalSample(),
    ): CellEvent? {
        val event = appendToBuffer(subId, sample)
        val eventRecord = event?.let { EventRecord.fromCellEvent(subId, it) }
        val persisted = writeSink?.invoke(record, eventRecord) ?: false
        appendRecords(subId, record, eventRecord, persisted)
        return event
    }

    /**
     * Extracts and marks as persisted all in-memory records in [[fromT], [toT]] that were skipped
     * while always-record was off, so session creation can flush them to SQLite without duplicates.
     */
    @Synchronized fun takeUnpersistedInRange(
        fromT: Long,
        toT: Long,
        subId: Int? = null,
    ): Pair<List<SampleRecord>, List<EventRecord>> {
        val outSamples = ArrayList<SampleRecord>()
        val outEvents = ArrayList<EventRecord>()
        val targetBuffers = if (subId != null) listOfNotNull(buffers[subId]) else buffers.values.toList()
        for (b in targetBuffers) {
            for (entry in b.records) {
                if (!entry.persisted && entry.record.t in fromT..toT) {
                    entry.persisted = true
                    outSamples.add(entry.record)
                }
            }
            for (entry in b.eventRecords) {
                if (!entry.persisted && entry.event.t in fromT..toT) {
                    entry.persisted = true
                    outEvents.add(entry.event)
                }
            }
        }
        outSamples.sortBy { it.t }
        outEvents.sortBy { it.t }
        return outSamples to outEvents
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
            while (b.records.isNotEmpty() && b.records.first().record.t < cutoff) b.records.removeFirst()
            while (b.eventRecords.isNotEmpty() && b.eventRecords.first().event.t < cutoff) b.eventRecords.removeFirst()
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

    private fun appendRecords(
        subId: Int,
        record: SampleRecord,
        eventRecord: EventRecord?,
        persisted: Boolean,
    ) {
        val b = buffers.getOrPut(subId) { Buffer() }
        b.records.addLast(BufferedSample(record, persisted))
        if (eventRecord != null) {
            b.eventRecords.addLast(BufferedEvent(eventRecord, persisted))
            while (b.eventRecords.size > MAX_EVENTS) b.eventRecords.removeFirst()
        }
        val cutoff = record.t - RETENTION_MS
        while (b.records.size > MAX || b.records.first().record.t < cutoff) b.records.removeFirst()
        while (b.eventRecords.isNotEmpty() && b.eventRecords.first().event.t < cutoff) b.eventRecords.removeFirst()
    }

    @Synchronized fun samples(subId: Int): List<SignalSample> = buffers[subId]?.samples?.toList().orEmpty()
    @Synchronized fun events(subId: Int): List<CellEvent> = buffers[subId]?.events?.toList().orEmpty()
    /** Drops the in-memory cache of SIMs that are no longer active. */
    @Synchronized fun retain(subIds: Set<Int>) { buffers.keys.retainAll(subIds) }
    @Synchronized fun clear() { buffers.clear() }

    companion object {
        /** Kept by time, not count, so the longest chart range stays full at any poll interval. */
        const val RETENTION_MS = 60 * 60_000L
        // Backstop if timestamps stop advancing; the fastest poll (500 ms) needs 7200 for an hour.
        private const val MAX = 10_000
        private const val MAX_EVENTS = 200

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
    }
}
