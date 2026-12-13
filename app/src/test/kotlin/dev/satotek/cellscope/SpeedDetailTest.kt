package dev.satotek.cellscope

import dev.satotek.cellscope.data.speed.CellMark
import dev.satotek.cellscope.data.speed.Ndt7Client
import dev.satotek.cellscope.data.speed.PhaseTrace
import dev.satotek.cellscope.data.speed.QualityGrade
import dev.satotek.cellscope.data.speed.SpeedDetail
import dev.satotek.cellscope.data.speed.SpeedQuality
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.speed.TracePoint
import dev.satotek.cellscope.data.storage.StructuredDataCodecs
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedDetailTest {
    private val detail = SpeedDetail(
        idleRttMs = listOf(20.0, 24.0, 22.0, 30.0),
        download = PhaseTrace(
            startT = 1_000L,
            points = listOf(TracePoint(250, 120.5, null), TracePoint(500, 140.0, 85.2)),
            loadedRttMs = listOf(80.0, 90.0, 100.0),
            retransPct = 0.42,
        ),
        upload = PhaseTrace(startT = 12_000L, points = listOf(TracePoint(250, 12.0, 140.0)), loadedRttMs = listOf(140.0)),
        cells = listOf(
            CellMark(1_000L, "NR", "n77+n78", 123, -90, 12),
            CellMark(2_000L, "NR", "n77+n78", 123, -88, 14),
            CellMark(5_000L, "LTE", "B1+B3", 45, -95, 8),
        ),
    )

    private fun result(dl: Double, ul: Double, d: SpeedDetail?) =
        SpeedResult(t = 1L, dlMbps = dl, ulMbps = ul, minRttMs = 20.0, server = "s", rat = "NR", band = "n77", pci = 1, rsrp = -90, detail = d)

    @Test fun encodesAndDecodesWithoutLoss() {
        assertEquals(detail, SpeedDetail.decode(detail.encode()))
    }

    @Test fun anUnreadableColumnCostsOnlyTheDetail() {
        assertNull(SpeedDetail.decode(null))
        assertNull(SpeedDetail.decode(""))
        assertNull(SpeedDetail.decode("{not json"))
    }

    @Test fun summarisesLatency() {
        assertEquals(23.0, detail.idleMs!!, 1e-9)
        // |24-20| + |22-24| + |30-22| over three steps
        assertEquals(14.0 / 3, detail.idleJitterMs!!, 1e-9)
        assertEquals(90.0, detail.downloadLoadedMs!!, 1e-9)
        assertEquals(140.0, detail.uploadLoadedMs!!, 1e-9)
    }

    @Test fun onlyAHandoverOrCaChangeCountsAsACellChange() {
        assertEquals(1, detail.cellChanges)
    }

    @Test fun backupLinesCarryTheDetail() {
        val r = result(150.0, 20.0, detail)
        val line = StructuredDataCodecs.encodeSpeedJson(r)
        assertEquals(r, StructuredDataCodecs.parseSpeedJsonObject(JsonParser.parseString(line).asJsonObject))
        val bare = result(150.0, 20.0, null)
        assertEquals(bare, StructuredDataCodecs.parseSpeedJsonObject(JsonParser.parseString(StructuredDataCodecs.encodeSpeedJson(bare)).asJsonObject))
    }

    @Test fun gradesAFastQuietLinkGoodEverywhere() {
        val q = SpeedQuality.of(result(150.0, 20.0, detail))
        assertEquals(SpeedQuality(QualityGrade.GOOD, QualityGrade.GOOD, QualityGrade.GOOD), q)
    }

    @Test fun bufferbloatCostsGamingButNotStreaming() {
        val bloated = detail.copy(download = detail.download!!.copy(loadedRttMs = listOf(250.0)), upload = detail.upload!!.copy(loadedRttMs = listOf(600.0)))
        val q = SpeedQuality.of(result(150.0, 20.0, bloated))
        assertEquals(QualityGrade.GOOD, q.streaming)
        assertEquals(QualityGrade.POOR, q.gaming)
    }

    @Test fun anOldResultIsGradedFromItsMinRttAlone() {
        val q = SpeedQuality.of(result(3.0, 0.5, null))
        assertEquals(SpeedQuality(QualityGrade.POOR, QualityGrade.GOOD, QualityGrade.POOR), q)
    }

    @Test fun p90SkipsSlowStartAndInterpolates() {
        // The 900 Mbps burst at 1 s is slow start overshoot and must not count.
        val pts = listOf(TracePoint(1_000, 900.0)) + (1..10).map { TracePoint(2_000 + it * 250, it * 10.0) }
        assertEquals(91.0, PhaseTrace(0L, pts).p90Mbps!!, 1e-9)
        assertNull(PhaseTrace(0L, listOf(TracePoint(500, 5.0))).p90Mbps)
    }

    @Test fun loadedJitterComesFromTheProbesTakenUnderLoad() {
        assertEquals(10.0, detail.downloadJitterMs!!, 1e-9)
        assertNull(detail.uploadJitterMs)
    }

    @Test fun readsTheClientAddressInBothFamilies() {
        assertEquals("2400:4050::1", Ndt7Client.parseClientIp("""{"ConnectionInfo":{"Client":"[2400:4050::1]:51234","Server":"x"}}"""))
        assertEquals("203.0.113.5", Ndt7Client.parseClientIp("""{"ConnectionInfo":{"Client":"203.0.113.5:443"}}"""))
        assertNull(Ndt7Client.parseClientIp("""{"TCPInfo":{}}"""))
        assertEquals(true, detail.copy(clientIp = "2400:4050::1").ipv6)
        assertEquals(false, detail.copy(clientIp = "203.0.113.5").ipv6)
        val withIp = detail.copy(clientIp = "2400:4050::1")
        assertEquals(withIp, SpeedDetail.decode(withIp.encode()))
    }

    @Test fun aShortOrCappedPhaseSurvivesTheRoundTrip() {
        val d = detail.copy(download = detail.download!!.copy(durationMs = 5_000L, capped = true))
        assertEquals(d, SpeedDetail.decode(d.encode()))
    }

    @Test fun aSkippedDirectionIsNotGradedOrExportedAsZero() {
        val latencyOnly = result(0.0, 0.0, SpeedDetail(idleRttMs = listOf(20.0, 22.0)))
        assertEquals(false, latencyOnly.measuredDownload)
        val q = SpeedQuality.of(latencyOnly)
        assertNull(q.streaming)
        assertNull(q.videoCall)
        assertEquals(QualityGrade.GOOD, q.gaming)
        val row = StructuredDataCodecs.formatSpeedCsv(listOf(latencyOnly), java.util.TimeZone.getTimeZone("UTC")).lines()[1]
        assertEquals(",,", row.substringAfter(',').take(2))
        // Rows from before details were kept measured both ways.
        assertEquals(true, result(10.0, 2.0, null).measuredUpload)
    }
}
