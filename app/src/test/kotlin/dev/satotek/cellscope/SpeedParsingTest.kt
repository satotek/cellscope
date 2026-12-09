package dev.satotek.cellscope

import dev.satotek.cellscope.data.speed.Ndt7Client
import dev.satotek.cellscope.data.speed.SpeedErrorKind
import dev.satotek.cellscope.data.speed.SpeedResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class SpeedParsingTest {

    @Test fun parseTcpReadsMinRttMicrosAsMillisecondsAndReceivedBytes() {
        val minRtt = AtomicReference<Double?>(null)
        val serverBytes = AtomicLong(0L)
        Ndt7Client.parseTcp("""{"TCPInfo":{"MinRTT":12345,"BytesReceived":1000000}}""", minRtt, serverBytes)
        assertEquals(12.345, minRtt.get()!!, 1e-9)
        assertEquals(1_000_000L, serverBytes.get())
    }

    @Test fun parseTcpKeepsTheLowestMinRtt() {
        val minRtt = AtomicReference<Double?>(null)
        val serverBytes = AtomicLong(0L)
        Ndt7Client.parseTcp("""{"TCPInfo":{"MinRTT":20000}}""", minRtt, serverBytes)
        assertEquals(20.0, minRtt.get()!!, 1e-9)
        Ndt7Client.parseTcp("""{"TCPInfo":{"MinRTT":15000}}""", minRtt, serverBytes)
        assertEquals(15.0, minRtt.get()!!, 1e-9)
        Ndt7Client.parseTcp("""{"TCPInfo":{"MinRTT":30000}}""", minRtt, serverBytes)
        assertEquals(15.0, minRtt.get()!!, 1e-9)
    }

    @Test fun tcpInfoBytesAreAuthoritativeAndAppInfoOnlyRaisesTheCount() {
        val minRtt = AtomicReference<Double?>(null)
        val serverBytes = AtomicLong(0L)
        Ndt7Client.parseTcp("""{"TCPInfo":{"BytesReceived":800}}""", minRtt, serverBytes)
        assertEquals(800L, serverBytes.get())
        Ndt7Client.parseTcp("""{"TCPInfo":{"BytesReceived":800},"AppInfo":{"NumBytes":2000}}""", minRtt, serverBytes)
        assertEquals(2000L, serverBytes.get())
        Ndt7Client.parseTcp("""{"AppInfo":{"NumBytes":1500}}""", minRtt, serverBytes)
        assertEquals(2000L, serverBytes.get())
        Ndt7Client.parseTcp("""{"AppInfo":{"NumBytes":500}}""", minRtt, serverBytes)
        assertEquals(2000L, serverBytes.get())
        Ndt7Client.parseTcp("""{"TCPInfo":{"BytesReceived":3000}}""", minRtt, serverBytes)
        assertEquals(3000L, serverBytes.get())
    }

    @Test fun parseTcpIgnoresMalformedMissingAndNonPositiveMessages() {
        val minRtt = AtomicReference<Double?>(10.0)
        val serverBytes = AtomicLong(500L)
        for (text in listOf(
            "not json",
            "{}",
            """{"TCPInfo":null}""",
            """{"AppInfo":{"NumBytes":400}}""",
            """{"TCPInfo":{"MinRTT":0,"BytesReceived":0}}""",
            """{"TCPInfo":{"MinRTT":-5,"BytesReceived":-1}}""",
        )) {
            Ndt7Client.parseTcp(text, minRtt, serverBytes)
        }
        assertEquals(10.0, minRtt.get()!!, 1e-9)
        assertEquals(500L, serverBytes.get())
    }

    @Test fun mbpsConvertsBytesOverMilliseconds() {
        assertEquals(8.0, Ndt7Client.mbps(1_000_000L, 1_000L), 1e-9)
        assertEquals(0.0, Ndt7Client.mbps(0L, 1_000L), 0.0)
        assertEquals(0.0, Ndt7Client.mbps(1_000L, 0L), 0.0)
    }

    @Test fun speedErrorClassifiesTransportFailures() {
        assertEquals(SpeedErrorKind.DNS to null, Ndt7Client.speedError(UnknownHostException("dns")))
        assertEquals(SpeedErrorKind.TIMEOUT to null, Ndt7Client.speedError(SocketTimeoutException("timeout")))
        assertEquals(SpeedErrorKind.CONNECT to null, Ndt7Client.speedError(ConnectException("refused")))
    }

    @Test fun speedErrorTruncatesDetailsAndFallsBackToTheClass() {
        val long = "x".repeat(100)
        assertEquals(SpeedErrorKind.OTHER to "x".repeat(80), Ndt7Client.speedError(RuntimeException(long)))
        assertEquals(SpeedErrorKind.OTHER to "RuntimeException", Ndt7Client.speedError(RuntimeException()))
    }

    @Test fun jsonRoundTripPreservesEveryField() {
        val result = SpeedResult(
            t = 1_767_268_800_000L, dlMbps = 125.5, ulMbps = 22.25, minRttMs = 18.5,
            server = "host · city", rat = "NR", band = "n78", pci = 321, rsrp = -88,
            viaCellular = false, subId = 2, simLabel = "SIM", cellId = 1234L, sinr = 14,
            lat = 35.6812, lon = 139.7671,
        )
        assertEquals(result, SpeedResult.fromJson(result.toJson()))
    }

    @Test fun toJsonSkipsAbsentAndNonFiniteValues() {
        val minimal = SpeedResult(
            t = 1L, dlMbps = 10.0, ulMbps = 2.0, minRttMs = null,
            server = "", rat = "—", band = "—", pci = null, rsrp = null,
            lat = Double.NaN, lon = Double.POSITIVE_INFINITY,
        )
        val o = minimal.toJson()
        assertFalse(o.has("minRttMs"))
        assertFalse(o.has("pci"))
        assertFalse(o.has("rsrp"))
        assertFalse(o.has("lat"))
        assertFalse(o.has("lon"))
        assertTrue(o.has("viaCellular"))

        val nonFiniteRtt = minimal.copy(minRttMs = Double.NaN)
        assertFalse(nonFiniteRtt.toJson().has("minRttMs"))
    }

    @Test fun fromJsonUsesDefaultsAndNullsForMissingOptionals() {
        val seeded = JSONObject("""{"t":1,"dlMbps":10.5,"ulMbps":2.0}""")
        val result = SpeedResult.fromJson(seeded)
        assertEquals(1L, result.t)
        assertEquals(10.5, result.dlMbps, 0.0)
        assertEquals(2.0, result.ulMbps, 0.0)
        assertNull(result.minRttMs)
        assertNull(result.pci)
        assertNull(result.rsrp)
        assertNull(result.subId)
        assertNull(result.simLabel)
        assertNull(result.cellId)
        assertNull(result.sinr)
        assertNull(result.lat)
        assertNull(result.lon)
        assertEquals("", result.server)
        assertEquals("—", result.rat)
        assertEquals("—", result.band)
        assertTrue(result.viaCellular)

        val explicitNulls = JSONObject(
            """{"t":2,"dlMbps":1,"ulMbps":1,"minRttMs":null,"pci":null,"rsrp":null,
               "subId":null,"simLabel":null,"cellId":null,"sinr":null,"lat":null,"lon":null}""",
        )
        val nullable = SpeedResult.fromJson(explicitNulls)
        assertNull(nullable.minRttMs)
        assertNull(nullable.pci)
        assertNull(nullable.simLabel)
        assertNull(nullable.lat)
    }
}
