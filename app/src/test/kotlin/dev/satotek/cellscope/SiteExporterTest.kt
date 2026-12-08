package dev.satotek.cellscope

import com.google.gson.JsonParser
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteExporter
import dev.satotek.cellscope.data.visits.SiteLocationEstimate
import dev.satotek.cellscope.data.visits.SiteSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

class SiteExporterTest {

    private fun sampleSites(): List<SiteSummary> = listOf(
        SiteSummary(
            key = "440-10:LTE:12345",
            plmn = "440-10",
            rat = "LTE",
            siteId = 12345L,
            label = "eNB 12345",
            bands = listOf("B1", "B3"),
            pcis = listOf(101, 102),
            cellIds = listOf(3160321L, 3160322L),
            simLabels = setOf("SIM 1"),
            bestRsrp = -76,
            firstSeen = 1_000L,
            lastSeen = 2_000L,
            site = null,
            estimate = SiteLocationEstimate(35.681234, 139.767123, 64.6, EstimationMethod.TA_MULTILATERATION, 18, 9),
        ),
        SiteSummary(
            key = "440-54:NR:98765",
            plmn = "440-54",
            rat = "NR",
            siteId = 98765L,
            label = "gNB 98765",
            bands = listOf("n77"),
            pcis = listOf(512),
            cellIds = listOf(404541441L),
            simLabels = setOf("SIM 2"),
            bestRsrp = -88,
            firstSeen = 1_000L,
            lastSeen = 3_000L,
            site = null,
            estimate = SiteLocationEstimate(35.690000, 139.700000, 142.0, EstimationMethod.CENTROID, 7, 0),
        ),
        // Unestimated site must be omitted from exports.
        SiteSummary(
            key = "440-20:LTE:555",
            plmn = "440-20",
            rat = "LTE",
            siteId = 555L,
            label = "eNB 555",
            bands = listOf("B8"),
            pcis = listOf(10),
            cellIds = listOf(142081L),
            simLabels = setOf("SIM 1"),
            bestRsrp = -95,
            firstSeen = 1_000L,
            lastSeen = 1_500L,
            site = null,
            estimate = null,
        ),
    )

    @Test fun kmlIsValidXmlWithPlacemarksPointsAndConfidencePolygons() {
        val kml = SiteExporter.buildKml(sampleSites(), includeConfidenceCircles = true)
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(kml.toByteArray(Charsets.UTF_8)))
        val placemarks = doc.getElementsByTagName("Placemark")
        assertEquals(2, placemarks.length)

        val names = (0 until placemarks.length).map { i ->
            doc.getElementsByTagName("name").item(i + 1).textContent // item(0) is Document/name
        }
        assertEquals(listOf("eNB 12345", "gNB 98765"), names)

        val points = doc.getElementsByTagName("Point")
        assertEquals(2, points.length)
        // KML coordinates must be longitude,latitude,altitude.
        assertEquals("139.767123,35.681234,0", points.item(0).textContent.trim())

        val polygons = doc.getElementsByTagName("Polygon")
        assertEquals(2, polygons.length)
        val ring = polygons.item(0).textContent.trim().split(" ")
        assertEquals(ring.first(), ring.last())

        val desc0 = doc.getElementsByTagName("description").item(1).textContent
        assertTrue(desc0.contains("440-10"))
        assertTrue(desc0.contains("B1, B3"))
        assertTrue(desc0.contains("101, 102"))
        assertTrue(desc0.contains("±65 m"))
        assertTrue(desc0.contains("not official"))
    }

    @Test fun kmlWithoutConfidenceCirclesEmitsPointOnly() {
        val kml = SiteExporter.buildKml(sampleSites(), includeConfidenceCircles = false)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(kml.toByteArray(Charsets.UTF_8)))
        assertEquals(2, doc.getElementsByTagName("Point").length)
        assertEquals(0, doc.getElementsByTagName("Polygon").length)
    }

    @Test fun geoJsonIsValidFeatureCollectionWithLonLatOrderAndProperties() {
        val raw = SiteExporter.buildGeoJson(sampleSites())
        val root = JsonParser.parseString(raw).asJsonObject
        assertEquals("FeatureCollection", root.get("type").asString)
        val features = root.getAsJsonArray("features")
        assertEquals(2, features.size())

        val f0 = features[0].asJsonObject
        val coords = f0.getAsJsonObject("geometry").getAsJsonArray("coordinates")
        assertEquals(139.767123, coords[0].asDouble, 1e-6)
        assertEquals(35.681234, coords[1].asDouble, 1e-6)

        val props = f0.getAsJsonObject("properties")
        assertEquals("eNB 12345", props.get("name").asString)
        assertEquals("440-10", props.get("plmn").asString)
        assertEquals("LTE", props.get("rat").asString)
        assertEquals(18, props.get("observations").asInt)
        assertEquals("ta_multilateration", props.get("method").asString)
        assertEquals(65, props.get("confidenceRadiusM").asInt)
        assertEquals(-76, props.get("bestRsrp").asInt)
        assertTrue(props.get("estimated").asBoolean)
        assertEquals(2, props.getAsJsonArray("bands").size())
        assertEquals(2, props.getAsJsonArray("pcis").size())
    }

    @Test fun xmlAndJsonEscapingHandleSpecialCharactersSafely() {
        val tricky = SiteSummary(
            key = "440-10:LTE:1",
            plmn = "440-10<&>\"'",
            rat = "LTE",
            siteId = 1L,
            label = "eNB <1 & \"2\">",
            bands = listOf("B1\\test"),
            pcis = emptyList(),
            cellIds = emptyList(),
            simLabels = emptySet(),
            bestRsrp = null,
            firstSeen = 0L,
            lastSeen = 0L,
            site = null,
            estimate = SiteLocationEstimate(35.0, 139.0, 50.0, EstimationMethod.CENTROID, 5, 0),
        )
        val kml = SiteExporter.buildKml(listOf(tricky), includeConfidenceCircles = false)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(kml.toByteArray(Charsets.UTF_8)))
        assertEquals("eNB <1 & \"2\">", doc.getElementsByTagName("name").item(1).textContent)

        val json = SiteExporter.buildGeoJson(listOf(tricky))
        val root = JsonParser.parseString(json).asJsonObject
        val props = root.getAsJsonArray("features")[0].asJsonObject.getAsJsonObject("properties")
        assertEquals("eNB <1 & \"2\">", props.get("name").asString)
        assertEquals("440-10<&>\"'", props.get("plmn").asString)
        assertEquals("B1\\test", props.getAsJsonArray("bands")[0].asString)
    }
}
