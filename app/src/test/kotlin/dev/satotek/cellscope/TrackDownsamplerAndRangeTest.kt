package dev.satotek.cellscope

import dev.satotek.cellscope.data.map.TrackDownsampler
import dev.satotek.cellscope.data.map.TrackGeoJson
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TrackDownsamplerAndRangeTest {

    private fun locatedSample(
        t: Long,
        lat: Double = 35.68 + t * 1e-7,
        lon: Double = 139.76 + t * 1e-7,
        pci: Int = 10,
        band: String = "B3",
        rat: Rat = Rat.LTE,
    ) = SignalSample(
        t = t,
        rat = rat,
        band = band,
        pci = pci,
        rsrp = -90,
        rsrq = -10,
        sinr = 12,
        lat = lat,
        lon = lon,
    )

    @Test fun downsampleLeavesTracksWithinCapUntouched() {
        val samples = (0 until 50).map { locatedSample(it * 1_000L) }
        val result = TrackDownsampler.downsample(samples, maxPoints = 50)
        assertEquals(samples, result)
    }

    @Test fun downsampleCapsLargeTracksWhilePreservingCellChangesGapsAndEndpoints() {
        // 1,000 samples with a PCI change at index 250, a band change at index 600, and a 2-min gap at index 800.
        var t = 1_000_000L
        val samples = ArrayList<SignalSample>(1_000)
        for (i in 0 until 1_000) {
            if (i == 800) {
                t += 120_000L
            } else if (i > 0) {
                t += 1_000L
            }
            val pci = if (i < 250) 10 else 20
            val band = if (i < 600) "B3" else "n78"
            val rat = if (i < 600) Rat.LTE else Rat.NR
            samples.add(locatedSample(t, pci = pci, band = band, rat = rat))
        }
        val pciChangeT = samples[250].t
        val bandChangeT = samples[600].t
        val gapBeforeT = samples[799].t
        val gapAfterT = samples[800].t

        val out = TrackDownsampler.downsample(samples, eventTimestamps = setOf(pciChangeT, bandChangeT), maxPoints = 100)
        assertEquals(100, out.size)
        assertEquals(samples.first().t, out.first().t)
        assertEquals(samples.last().t, out.last().t)
        // Strictly chronological.
        for (i in 1 until out.size) assertTrue(out[i].t > out[i - 1].t)

        val keptTs = out.map { it.t }.toSet()
        assertTrue("PCI change preserved", pciChangeT in keptTs)
        assertTrue("Band/RAT change preserved", bandChangeT in keptTs)
        assertTrue("Gap start preserved", gapBeforeT in keptTs)
        assertTrue("Gap end preserved", gapAfterT in keptTs)
    }

    @Test fun cellChangesDoNotCrowdOutTheRouteBetweenThem() {
        // A bus changes cell every few seconds in town, then runs 20 minutes on one cell.
        val town = (0 until 2_000).map { i -> locatedSample(i * 1_000L, pci = i / 2).copy(lat = 35.0 + i * 1e-4, lon = 139.0) }
        val road = (2_000 until 3_200).map { i -> locatedSample(i * 1_000L, pci = 5_000).copy(lat = 35.0 + i * 1e-4, lon = 139.0) }
        val out = TrackDownsampler.downsample(town + road, maxPoints = 400)
        assertTrue(out.size <= 400)
        assertTrue(out.zipWithNext().all { (a, b) -> b.t in (a.t + 1)..(a.t + TrackGeoJson.GAP_MS) })
    }

    @Test fun startOfDayMsZeroesTimeComponentsInTimezone() {
        val tz = TimeZone.getTimeZone("Asia/Tokyo")
        // 2026-12-08 15:30:45.123 JST = 2026-12-08 06:30:45.123 UTC
        val middayJst = 1796711445123L
        val midnight = TrackDownsampler.startOfDayMs(middayJst, tz)
        // Expected 2026-12-08 00:00:00.000 JST = 15h 30m 45.123s earlier.
        val expectedOffsetMs = ((15 * 60 + 30) * 60 + 45) * 1000L + 123L
        assertEquals(middayJst - expectedOffsetMs, midnight)
    }

    @Test fun closeUpKeepsWhatTheTrackDrops() = runBlocking {
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope)
        val nb = NbSample(Rat.LTE, "B1", 7, 100, -100, -12, 3)
        db.insertBatch(
            (0 until 100).map { SampleRecord(t = it * 1_000L, subId = 1, rat = Rat.LTE, band = "B3", pci = 11, neighbours = listOf(nb)) } +
                SampleRecord(t = 50_000L, subId = 2, rat = Rat.LTE, band = "B1", pci = 5, passive = true),
            emptyList(),
        )
        val around = repo.loadSamplesAround(50_000L, marginMs = 10_000L, subId = null)
        assertEquals((40..60).map { it * 1_000L }, around.map { it.t })
        assertTrue(around.all { it.neighbours == listOf(nb) })
        assertEquals(1, repo.loadSamplesAround(50_000L, marginMs = 10_000L, subId = 2).size)
        scope.cancel()
    }

    @Test fun repositoryLoadTrackRangeFiltersBySimDownsamplesAndKeepsEvents() = runBlocking {
        val db = FakeMeasurementDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = MeasurementRepository(db, Dispatchers.Unconfined, scope)

        // 200 located samples on SIM 1 with a handover at sample 100, plus unlocated and SIM 2 rows.
        val batch = ArrayList<SampleRecord>()
        for (i in 0 until 200) {
            batch.add(
                SampleRecord(
                    t = 10_000L + i * 1_000L,
                    subId = 1,
                    rat = Rat.LTE,
                    band = if (i < 100) "B3" else "B1",
                    pci = if (i < 100) 11 else 22,
                    rsrp = -90,
                    sinr = 15,
                    rsrq = -9,
                    rttMs = 35.0,
                    rxBps = 12_000_000L,
                    lat = 35.68 + i * 0.0001,
                    lon = 139.76 + i * 0.0001,
                ),
            )
        }
        // Unlocated sample on SIM 1 and located sample on SIM 2 should not leak into SIM 1's track points.
        batch.add(SampleRecord(t = 250_000L, subId = 1, rat = Rat.LTE, band = "B1", pci = 22, lat = null, lon = null))
        batch.add(SampleRecord(t = 50_000L, subId = 2, rat = Rat.NR, band = "n78", pci = 99, lat = 34.0, lon = 135.0))
        db.insertBatch(batch, emptyList())

        val result = repo.loadTrackRange(fromT = 0L, toT = 300_000L, subId = 1, maxPoints = 40)
        assertEquals(200, result.totalLocatedCount)
        assertEquals(40, result.points.size)
        assertEquals(40, result.samples.size)
        assertEquals(1, result.events.size)
        val handoverT = 10_000L + 100 * 1_000L
        assertEquals(handoverT, result.events.single().t)
        assertTrue("handover timestamp kept in downsampled track", result.points.any { it.t == handoverT })
        // Metric fields populated on TrackPoint.
        val first = result.points.first()
        assertEquals(-90, first.rsrp)
        assertEquals(15, first.sinr)
        assertEquals(-9, first.rsrq)
        assertEquals(35.0, first.rttMs!!, 1e-6)
        assertEquals(12_000_000L, first.rxBps)
        assertEquals("B3", first.band)
        assertEquals(11, first.pci)

        // Session query via loadSessionTrack.
        val sessionId = db.insertSession(10_000L, 60_000L, SessionKind.SAVED, "Morning drive", subId = 1)
        val (sess, sessTrack) = repo.loadSessionTrack(sessionId, maxPoints = 5000)
        assertEquals("Morning drive", sess.name)
        assertEquals(51, sessTrack.points.size)

        scope.cancel()
    }
}
