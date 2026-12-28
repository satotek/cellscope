package dev.satotek.cellscope

import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionRecord

/** All samples of a session at once, which the app itself never asks for. */
suspend fun MeasurementRepository.loadSessionSamples(sessionId: Long): Pair<SessionRecord, List<SampleRecord>> {
    val session = session(sessionId)
    val rows = ArrayList<SampleRecord>()
    forEachSessionPage(session, consumer = rows::addAll)
    return session to rows
}
