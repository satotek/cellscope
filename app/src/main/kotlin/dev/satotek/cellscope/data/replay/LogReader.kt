package dev.satotek.cellscope.data.replay

import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.engine.HistoryStore

data class ReplayData(
    val samples: List<SignalSample>,
    val events: List<CellEvent>,
)

object LogReader {
    /** Converts DB [SampleRecord] rows into replay data with reconstructed cell-change events. */
    fun fromRecords(records: List<SampleRecord>): ReplayData {
        val samples = records.map { it.toSignalSample() }
        return ReplayData(samples, HistoryStore.eventsFrom(samples))
    }

    /** Loads a stored session from the SQLite database for replay. */
    suspend fun loadSession(repository: MeasurementRepository, sessionId: Long): ReplayData {
        val (_, records) = repository.loadSessionSamples(sessionId)
        return fromRecords(records)
    }
}
