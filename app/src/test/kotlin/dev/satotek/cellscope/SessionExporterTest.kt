package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.storage.SessionExporter
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

class SessionExporterTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun sampleRow(
        t: Long = 1_700_000_000_000L, // 2023-11-14T22:13:20.000Z
        lat: Double? = 35.6812,
        lon: Double? = 139.7671,
        simLabel: String? = "povo",
    ) = SampleRecord(
        id = 1L,
        t = t,
        subId = 2,
        slot = 0,
        simLabel = simLabel,
        passive = false,
        rat = Rat.LTE,
        overrideType = "NR_NSA",
        nrState = "CONNECTED",
        mcc = "440",
        mnc = "54",
        operator = "KDDI",
        cellId = 123456789L,
        siteId = 482253L,
        sectorId = 21,
        pci = 179,
        tac = 12345,
        arfcn = 1300,
        band = "B3",
        dlMhz = 1815.0,
        bwKhz = 20_000,
        rsrp = -89,
        rsrq = -11,
        sinr = 9,
        cqi = 12,
        ta = 7,
        level = 3,
        nrRsrp = -108,
        nrRsrq = -13,
        nrSinr = 2,
        nrPci = 220,
        ccLte = 2,
        ccNr = 1,
        rxBps = 12_000_000L,
        txBps = 1_500_000L,
        rttMs = 24.5,
        lat = lat,
        lon = lon,
        accM = 8.0f,
        neighbours = listOf(NbSample(Rat.NR, "n77", 220, 647328, -108, -13, 2)),
    )

    @Test fun csvMatchesLegacy27ColumnSchemaAndEscapesCarrier() {
        val csv = SessionExporter.buildCsv(listOf(sampleRow(simLabel = "KDDI, \"povo\"")), utc)
        val lines = csv.trimEnd('\n').split('\n')
        assertEquals(2, lines.size)
        assertEquals(SessionExporter.CSV_HEADER, lines[0])

        val headerCols = lines[0].split(',')
        assertEquals(27, headerCols.size)

        val row = lines[1]
        assertTrue(row.startsWith("2023-11-14T22:13:20.000,35.6812,139.7671,LTE,NR_NSA,440,54,123456789,482253,21,179,12345,1300,B3,1815.0,20000,-89,-11,9,12,7,3,3,CONNECTED,2,0,"))
        assertTrue(row.endsWith("\"KDDI, \"\"povo\"\"\""))
    }

    @Test fun jsonlEmitsLegacyReplayKeysAndNeighbours() {
        val jsonl = SessionExporter.buildJsonl(listOf(sampleRow(), sampleRow(t = 1_700_000_001_000L, lat = null, lon = null)))
        val lines = jsonl.trimEnd('\n').split('\n')
        assertEquals(2, lines.size)

        val first = lines[0]
        assertTrue(first.contains("\"t\":1700000000000"))
        assertTrue(first.contains("\"rat\":\"LTE\""))
        assertTrue(first.contains("\"band\":\"B3\""))
        assertTrue(first.contains("\"pci\":179"))
        assertTrue(first.contains("\"rsrp\":-89"))
        assertTrue(first.contains("\"nrRsrp\":-108"))
        assertTrue(first.contains("\"nrPci\":220"))
        assertTrue(first.contains("\"ccCount\":3"))
        assertTrue(first.contains("\"ccLte\":2"))
        assertTrue(first.contains("\"ccNr\":1"))
        assertTrue(first.contains("\"rttMs\":24.5"))
        assertTrue(first.contains("\"sub\":2"))
        assertTrue(first.contains("\"simLabel\":\"povo\""))
        assertTrue(first.contains("\"neighbours\":[{\"rat\":\"NR\",\"band\":\"n77\",\"pci\":220,\"arfcn\":647328,\"rsrp\":-108,\"rsrq\":-13,\"sinr\":2}]"))
        assertTrue(first.contains("\"lat\":35.6812,\"lon\":139.7671"))

        val second = lines[1]
        assertFalse(second.contains("\"lat\""))
        assertFalse(second.contains("\"lon\""))
    }

    @Test fun gpxIncludesOnlySamplesWithCoordinatesAndEscapesXml() {
        val gpx = SessionExporter.buildGpx(
            sessionName = "Drive <A & B>",
            records = listOf(
                sampleRow(t = 1_700_000_000_000L, lat = 35.6812, lon = 139.7671),
                sampleRow(t = 1_700_000_001_000L, lat = null, lon = null),
                sampleRow(t = 1_700_000_002_000L, lat = 35.6820, lon = 139.7680),
            ),
            createdAtMs = 1_700_000_000_000L,
        )
        assertTrue(gpx.contains("""<gpx version="1.1" creator="CellScope" xmlns="http://www.topografix.com/GPX/1/1">"""))
        assertTrue(gpx.contains("<name>Drive &lt;A &amp; B&gt;</name>"))
        assertTrue(gpx.contains("""<trkpt lat="35.681200" lon="139.767100">"""))
        assertTrue(gpx.contains("""<trkpt lat="35.682000" lon="139.768000">"""))
        assertTrue(gpx.contains("<time>2023-11-14T22:13:20.000Z</time>"))
        assertEquals(2, Regex("<trkpt ").findAll(gpx).count())
    }

    @Test fun exportToFileDeduplicatesSameTimestampSessions() {
        val dir = File(System.getProperty("java.io.tmpdir"), "cellscope-export-test-${System.nanoTime()}")
        try {
            val s1 = SessionRecord(1, 1_700_000_000_000L, 1_700_000_010_000L, SessionKind.RECORD, "s1")
            val s2 = SessionRecord(2, 1_700_000_000_000L, 1_700_000_020_000L, SessionKind.SAVED, "s2")
            val used = HashSet<String>()
            val f1 = SessionExporter.exportToFile(dir, s1, listOf(sampleRow()), ExportFormat.CSV, used, utc)
            val f2 = SessionExporter.exportToFile(dir, s2, listOf(sampleRow()), ExportFormat.CSV, used, utc)

            assertEquals("cellscope-20231114-221320.csv", f1.name)
            assertEquals("cellscope-20231114-221320-2.csv", f2.name)
            assertTrue(f1.isFile && f2.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
