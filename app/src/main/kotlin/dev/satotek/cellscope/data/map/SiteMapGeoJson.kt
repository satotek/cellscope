package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.util.Locale

/**
 * Pure-Kotlin GeoJSON builders and lookup helpers for estimated base-station sites, shared
 * between the Map tab overlay and the full-screen sites dialog.
 */
object SiteMapGeoJson {
    const val PROP_RAT = "rat"
    const val PROP_LABEL = "label"
    const val PROP_KEY = "key"

    /** "pcc", "scc" or "scc-guess" on a link line, so the CA links draw lighter than the serving one. */
    const val PROP_ROLE = "role"

    /** A site a CA secondary is served from; [guessed] when the cell was picked by ARFCN alone. */
    data class SecondarySite(val site: SiteSummary, val guessed: Boolean)

    /**
     * Sites the CA secondaries come from. A secondary usually lacks a cell id (it is reported like a
     * neighbour), so it is looked up among cells seen before with the same RAT, ARFCN and PCI, the
     * most recently seen one winning. Sites already linked as serving are left out.
     */
    fun findSecondarySites(
        secondaries: List<CellEntry>,
        guessed: Set<CellEntry>,
        visitedCells: List<VisitedCell>,
        estimatedSites: List<SiteSummary>,
        servingSite: SiteSummary?,
        gnbBits: Int,
    ): List<SecondarySite> {
        val out = LinkedHashMap<String, SecondarySite>()
        for (c in secondaries) {
            val site = findServingSite(c, estimatedSites) ?: run {
                val pci = c.pci ?: return@run null
                val plmn = if (c.mcc != null && c.mnc != null) "${c.mcc}-${c.mnc}" else null
                val known = visitedCells
                    .filter { it.rat == c.rat.name && it.pci == pci && it.arfcn == c.arfcn && (plmn == null || it.plmn == plmn) }
                    .maxByOrNull { it.lastSeen } ?: return@run null
                val siteId = known.resolvedSiteId(gnbBits) ?: return@run null
                estimatedSites.firstOrNull { it.key == VisitedSite.keyOf(known.plmn, known.rat, siteId) && it.estimate != null }
            } ?: continue
            if (site.key == servingSite?.key) continue
            val g = c in guessed
            // The same site through a sure and a guessed carrier counts as sure.
            out[site.key] = SecondarySite(site, g && out[site.key]?.guessed != false)
        }
        return out.values.toList()
    }

    /** Finds the estimated site matching [serving]'s eNB/gNB (PLMN+RAT+siteId first, then RAT+siteId). */
    fun findServingSite(serving: CellEntry?, estimatedSites: List<SiteSummary>): SiteSummary? {
        val siteId = serving?.gnbOrEnb ?: return null
        val rat = serving.rat.name
        val plmn = if (serving.mcc != null && serving.mnc != null) "${serving.mcc}-${serving.mnc}" else null
        if (plmn != null) {
            val key = VisitedSite.keyOf(plmn, rat, siteId)
            estimatedSites.firstOrNull { it.key == key && it.estimate != null }?.let { return it }
        }
        return estimatedSites.firstOrNull { it.rat == rat && it.siteId == siteId && it.estimate != null }
    }

    /** Combines overlay [sites] with the always-visible [servingSite] and CA sites without duplicating keys. */
    fun mergeVisibleSites(sites: List<SiteSummary>, servingSite: SiteSummary?, secondarySites: List<SecondarySite> = emptyList()): List<SiteSummary> {
        val out = LinkedHashMap<String, SiteSummary>(sites.size + 1 + secondarySites.size)
        for (s in sites) {
            if (s.estimate != null) out[s.key] = s
        }
        for (s in secondarySites) {
            if (s.site.estimate != null) out[s.site.key] = s.site
        }
        if (servingSite?.estimate != null) {
            out[servingSite.key] = servingSite
        }
        return out.values.toList()
    }

    /** Confidence-circle polygons for each site that has a location estimate. */
    fun circles(sites: List<SiteSummary>): FeatureCollection {
        val features = sites.mapNotNull { s ->
            val est = s.estimate ?: return@mapNotNull null
            val ring = SiteLocationEstimator.circlePolygon(est.lat, est.lon, est.confidenceRadiusM)
                .map { (lat, lon) -> Point.fromLngLat(lon, lat) }
            Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))).apply {
                addStringProperty(PROP_RAT, s.rat)
                addStringProperty(PROP_KEY, s.key)
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    /** Point markers with RAT colour key and site label (e.g. "gNB 12345"). */
    fun markers(sites: List<SiteSummary>): FeatureCollection {
        val features = sites.mapNotNull { s ->
            val est = s.estimate ?: return@mapNotNull null
            Feature.fromGeometry(Point.fromLngLat(est.lon, est.lat)).apply {
                addStringProperty(PROP_RAT, s.rat)
                addStringProperty(PROP_LABEL, s.label)
                addStringProperty(PROP_KEY, s.key)
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    /** Selection highlight ring around the chosen site, if present. */
    fun selectedMarker(sites: List<SiteSummary>, selectedKey: String?): FeatureCollection {
        val hit = selectedKey?.let { key -> sites.firstOrNull { it.key == key }?.estimate }
            ?: return FeatureCollection.fromFeatures(emptyList())
        return FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(hit.lon, hit.lat)))
    }

    /** Dashed link line from the current position to the estimated serving site. */
    fun servingLink(from: Pair<Double, Double>?, servingSite: SiteSummary?, secondarySites: List<SecondarySite> = emptyList()): FeatureCollection {
        val (lat, lon) = from ?: return FeatureCollection.fromFeatures(emptyList())
        if (!lat.isFinite() || !lon.isFinite()) return FeatureCollection.fromFeatures(emptyList())
        fun link(site: SiteSummary, role: String): Feature? {
            val est = site.estimate ?: return null
            return Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(lon, lat), Point.fromLngLat(est.lon, est.lat)))).apply {
                addStringProperty(PROP_RAT, site.rat)
                addStringProperty(PROP_ROLE, role)
            }
        }
        // Serving last, so it draws over a CA link that shares its direction.
        val features = secondarySites.mapNotNull { link(it.site, if (it.guessed) "scc-guess" else "scc") } +
            listOfNotNull(servingSite?.let { link(it, "pcc") })
        return FeatureCollection.fromFeatures(features)
    }

    /** Formats a metric distance compactly for header and detail rows ("420 m" / "1.4 km"). */
    fun formatDistance(meters: Double): String = when {
        meters < 1_000.0 -> String.format(Locale.US, "%.0f m", meters.coerceAtLeast(0.0))
        else -> String.format(Locale.US, "%.1f km", meters / 1_000.0)
    }
}
