package dev.satotek.cellscope

import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteLocationEstimate
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

class SiteMapGeoJsonTest {

    private fun site(
        plmn: String = "440-10",
        rat: String = "NR",
        siteId: Long = 12345L,
        lat: Double? = 35.681,
        lon: Double? = 139.767,
        radiusM: Double = 180.0,
    ) = SiteSummary(
        key = "$plmn:$rat:$siteId",
        plmn = plmn,
        rat = rat,
        siteId = siteId,
        label = if (rat == "NR") "gNB $siteId" else "eNB $siteId",
        bands = listOf("n78"),
        pcis = listOf(100),
        cellIds = listOf(siteId * 4096),
        simLabels = setOf("SIM 1"),
        bestRsrp = -85,
        firstSeen = 1000L,
        lastSeen = 2000L,
        site = null,
        estimate = if (lat != null && lon != null) {
            SiteLocationEstimate(lat, lon, radiusM, EstimationMethod.CENTROID, 10, 0)
        } else {
            null
        },
    )

    private fun servingCell(
        rat: Rat = Rat.NR,
        mcc: String? = "440",
        mnc: String? = "10",
        gnbOrEnb: Long? = 12345L,
    ) = CellEntry(
        rat = rat,
        registered = true,
        isPrimary = true,
        isSecondary = false,
        mcc = mcc,
        mnc = mnc,
        operator = "Test",
        cellId = gnbOrEnb?.times(4096),
        gnbOrEnb = gnbOrEnb,
        sectorId = 1,
        pci = 100,
        tac = 1,
        arfcn = 650000,
        bands = listOf(78),
        bandwidthKhz = 100_000,
        dlMhz = 3700.0,
        ulMhz = 3700.0,
        rssi = null,
        rsrp = -85,
        rsrq = -10,
        sinr = 15,
        cqi = null,
        ta = null,
        csiRsrp = null,
        csiRsrq = null,
        csiSinr = null,
        level = 4,
        asuLevel = null,
        timestampNanos = 1L,
    )

    @Test fun findServingSiteMatchesExactPlmnFirstAndFallsBackToRatAndId() {
        val docomo = site(plmn = "440-10", rat = "NR", siteId = 500L)
        val kddi = site(plmn = "440-50", rat = "NR", siteId = 500L)
        val unestimated = site(plmn = "440-10", rat = "LTE", siteId = 999L, lat = null, lon = null)
        val all = listOf(docomo, kddi, unestimated)

        assertEquals(kddi, SiteMapGeoJson.findServingSite(servingCell(Rat.NR, "440", "50", 500L), all))
        assertEquals(docomo, SiteMapGeoJson.findServingSite(servingCell(Rat.NR, null, null, 500L), all))
        assertNull(SiteMapGeoJson.findServingSite(servingCell(Rat.LTE, "440", "10", 999L), all))
        assertNull(SiteMapGeoJson.findServingSite(servingCell(Rat.NR, "440", "10", null), all))
    }

    @Test fun servingLinkDrawsTwoPointLineOnlyWhenBothEndpointsExist() {
        val s = site(lat = 35.690, lon = 139.770)
        val fc = SiteMapGeoJson.servingLink(35.680 to 139.760, s)
        val features = fc.features().orEmpty()
        assertEquals(1, features.size)
        val line = features[0].geometry() as LineString
        assertEquals(2, line.coordinates().size)
        assertEquals(139.760, line.coordinates()[0].longitude(), 1e-6)
        assertEquals(35.680, line.coordinates()[0].latitude(), 1e-6)
        assertEquals(139.770, line.coordinates()[1].longitude(), 1e-6)
        assertEquals(35.690, line.coordinates()[1].latitude(), 1e-6)
        assertEquals("NR", features[0].getStringProperty(SiteMapGeoJson.PROP_RAT))

        assertTrue(SiteMapGeoJson.servingLink(null, s).features().orEmpty().isEmpty())
        assertTrue(SiteMapGeoJson.servingLink(35.680 to 139.760, null).features().orEmpty().isEmpty())
        assertTrue(
            SiteMapGeoJson.servingLink(35.680 to 139.760, site(lat = null, lon = null)).features().orEmpty().isEmpty(),
        )
    }

    @Test fun mergeVisibleSitesDeduplicatesServingSiteAndBuildsGeoJson() {
        val a = site(siteId = 1L, lat = 35.68, lon = 139.76)
        val b = site(siteId = 2L, rat = "LTE", lat = 35.69, lon = 139.77)
        val unestimated = site(siteId = 3L, lat = null, lon = null)

        val merged = SiteMapGeoJson.mergeVisibleSites(listOf(a, b, unestimated), a)
        assertEquals(listOf(a.key, b.key), merged.map { it.key })

        val markers = SiteMapGeoJson.markers(merged).features().orEmpty()
        assertEquals(2, markers.size)
        assertTrue(markers[0].geometry() is Point)
        assertEquals("gNB 1", markers[0].getStringProperty(SiteMapGeoJson.PROP_LABEL))

        val circles = SiteMapGeoJson.circles(merged).features().orEmpty()
        assertEquals(2, circles.size)
        assertTrue(circles[0].geometry() is Polygon)

        val selected = SiteMapGeoJson.selectedMarker(merged, b.key).features().orEmpty()
        assertEquals(1, selected.size)
        assertTrue(SiteMapGeoJson.selectedMarker(merged, "missing").features().orEmpty().isEmpty())
    }

    @Test fun formatDistanceSwitchesFromMetersToKilometers() {
        assertEquals("0 m", SiteMapGeoJson.formatDistance(-5.0))
        assertEquals("420 m", SiteMapGeoJson.formatDistance(420.4))
        assertEquals("999 m", SiteMapGeoJson.formatDistance(999.0))
        assertEquals("1.0 km", SiteMapGeoJson.formatDistance(1000.0))
        assertEquals("2.4 km", SiteMapGeoJson.formatDistance(2430.0))
    }

    private fun visited(pci: Int, arfcn: Int, siteId: Long, lastSeen: Long, plmn: String = "440-50") = VisitedCell(
        key = "$plmn:NR:${siteId * 4096}", plmn = plmn, rat = "NR", cellId = siteId * 4096, band = "n77",
        pci = pci, arfcn = arfcn, firstSeen = 0L, lastSeen = lastSeen, bestRsrp = -80, visits = 1,
        simLabels = emptySet(), gnbOrEnb = siteId,
    )

    @Test fun aSecondaryWithoutACellIdIsFoundThroughCellsSeenBefore() {
        val pcc = site(plmn = "440-50", rat = "LTE", siteId = 1L)
        val older = site(plmn = "440-50", rat = "NR", siteId = 7L)
        val newer = site(plmn = "440-50", rat = "NR", siteId = 8L)
        val scc = servingCell(Rat.NR, "440", "50", null).copy(registered = false, isPrimary = false, pci = 731, arfcn = 647328)
        val cells = listOf(visited(731, 647328, 7L, lastSeen = 100L), visited(731, 647328, 8L, lastSeen = 200L), visited(731, 650000, 9L, lastSeen = 300L))

        val found = SiteMapGeoJson.findSecondarySites(listOf(scc), setOf(scc), cells, listOf(pcc, older, newer), pcc, 24)
        assertEquals(listOf(SiteMapGeoJson.SecondarySite(newer, guessed = true)), found)

        // The PCC's own site is not linked twice.
        assertTrue(SiteMapGeoJson.findSecondarySites(listOf(scc), emptySet(), cells, listOf(newer), newer, 24).isEmpty())
    }

    @Test fun caLinksCarryTheirRoleAndServingComesLast() {
        val pcc = site(siteId = 1L, lat = 35.690, lon = 139.770)
        val scc = site(siteId = 2L, lat = 35.670, lon = 139.750)
        val guess = site(siteId = 3L, lat = 35.660, lon = 139.740)
        val fc = SiteMapGeoJson.servingLink(
            35.680 to 139.760,
            pcc,
            listOf(SiteMapGeoJson.SecondarySite(scc, false), SiteMapGeoJson.SecondarySite(guess, true)),
        )
        assertEquals(listOf("scc", "scc-guess", "pcc"), fc.features().orEmpty().map { it.getStringProperty(SiteMapGeoJson.PROP_ROLE) })
        val merged = SiteMapGeoJson.mergeVisibleSites(emptyList(), pcc, listOf(SiteMapGeoJson.SecondarySite(scc, false)))
        assertEquals(setOf(pcc.key, scc.key), merged.map { it.key }.toSet())
    }
}
