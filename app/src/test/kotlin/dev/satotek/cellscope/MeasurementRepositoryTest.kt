package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.storage.EventRecord
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementRepositoryTest {

    private fun sample(t: Long, subId: Int = 1, passive: Boolean = false, rsrp: Int = -90) =
        SampleRecord(t = t, subId = subId, passive = passive, rat = Rat.LTE, band = "B3", pci = 10, rsrp = rsrp)

    @Test fun enqueueBuffersAndFlushesInSingleBatchUpdatingLastWriteMs() = runBlocking {
        val db = FakeMeasurementDb()
        var now = 10_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(
            db = db,
            ioDispatcher = Dispatchers.Unconfined,
            scope = scope,
            clock = { now },
        )

        repo.enqueue(sample(1_000L))
        repo.enqueue(sample(2_000L), EventRecord(t = 2_000L, subId = 1, kind = EventRecord.KIND_CELL_CHANGE))
        // Not written until flush.
        assertEquals(0, db.samples.size)
        assertEquals(0L, repo.lastWriteMs.value)

        assertTrue(repo.flushNow())
        assertEquals(1, db.batchInsertCount)
        assertEquals(2, db.samples.size)
        assertEquals(1, db.events.size)
        assertEquals(10_000L, repo.lastWriteMs.value)

        // Second flush with empty queue is a no-op.
        now = 20_000L
        assertFalse(repo.flushNow())
        assertEquals(1, db.batchInsertCount)
        assertEquals(10_000L, repo.lastWriteMs.value)
        scope.cancel()
    }

    @Test fun recordingSessionSupportsRetroactiveStartStopAndSaveRecent() = runBlocking {
        val db = FakeMeasurementDb()
        var now = 30 * 60_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { now })

        // Pre-existing history at 20m, 25m, 29m.
        repo.enqueue(sample(20 * 60_000L))
        repo.enqueue(sample(25 * 60_000L))
        repo.enqueue(sample(29 * 60_000L))

        // Start recording with 15 min retroactive lookback -> starts at 15m.
        val started = repo.startRecording(retroactiveMinutes = 15)
        assertTrue(started.active)
        assertEquals(15 * 60_000L, started.startT)
        assertEquals(SessionKind.RECORD, started.kind)
        assertEquals(3, started.sampleCount)

        // Live sample during recording.
        now = 31 * 60_000L
        repo.enqueue(sample(31 * 60_000L))
        val stopped = repo.stopRecording()
        assertNotNull(stopped)
        assertFalse(stopped!!.active)
        assertEquals(31 * 60_000L, stopped.endT)
        assertEquals(4, stopped.sampleCount)
        assertNull(repo.activeSession.value)

        // Save recent 5 minutes (26m..31m) -> picks 29m and 31m samples.
        val saved = repo.saveRecent(minutes = 5)
        assertEquals(SessionKind.SAVED, saved.kind)
        assertEquals(26 * 60_000L, saved.startT)
        assertEquals(31 * 60_000L, saved.endT)
        assertEquals(2, saved.sampleCount)

        val (_, loaded) = repo.loadSessionSamples(saved.id)
        assertEquals(listOf(29 * 60_000L, 31 * 60_000L), loaded.map { it.t })
        scope.cancel()
    }

    @Test fun retentionPrunesSevenDayOldUnprotectedSamplesAndKeepsSessions() = runBlocking {
        val db = FakeMeasurementDb()
        val day = 24 * 60 * 60_000L
        val now = 10 * day
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(
            db = db,
            ioDispatcher = Dispatchers.Unconfined,
            scope = scope,
            retentionMs = RetentionPolicy.DEFAULT_RETENTION_MS,
            clock = { now },
        )

        // Old sample outside sessions (day 1), old sample inside a session (day 2), recent sample (day 8).
        db.insertBatch(
            listOf(sample(1 * day), sample(2 * day), sample(8 * day)),
            emptyList(),
        )
        val sessionId = db.insertSession(2 * day - 1000L, 2 * day + 1000L, SessionKind.SAVED, "old", null)

        val deleted = repo.pruneNow()
        assertEquals(1, deleted)
        assertEquals(listOf(2 * day, 8 * day), db.samples.map { it.t })

        // Deleting the session leaves samples intact until the next retention pass.
        repo.deleteSessions(listOf(sessionId))
        assertEquals(2, db.samples.size)
        assertEquals(1, repo.pruneNow())
        assertEquals(listOf(8 * day), db.samples.map { it.t })
        scope.cancel()
    }

    @Test fun orphanedOpenSessionsAreClosedAtLatestSampleTimestamp() {
        val db = FakeMeasurementDb()
        db.insertBatch(listOf(sample(1_000L), sample(5_000L)), emptyList())
        val openId = db.insertSession(1_000L, null, SessionKind.RECORD, "crashed", null)

        assertEquals(1, db.closeOrphanedSessions())
        val closed = db.getSession(openId)!!
        assertEquals(5_000L, closed.endT)
    }

    @Test fun clearUnprotectedHistoryPreservesSessionSamples() = runBlocking {
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope, clock = { 5_000L })

        db.insertBatch(listOf(sample(1_000L), sample(3_000L)), emptyList())
        db.insertSession(900L, 1_500L, SessionKind.SAVED, "keep", null)
        repo.enqueue(sample(4_000L))

        repo.clearUnprotectedHistory()
        assertEquals(listOf(1_000L), db.samples.map { it.t })
        scope.cancel()
    }
}
