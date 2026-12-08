package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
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

    /** Combines overlay [sites] with an always-visible [servingSite] without duplicating keys. */
    fun mergeVisibleSites(sites: List<SiteSummary>, servingSite: SiteSummary?): List<SiteSummary> {
        val out = LinkedHashMap<String, SiteSummary>(sites.size + 1)
        for (s in sites) {
            if (s.estimate != null) out[s.key] = s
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
    fun servingLink(from: Pair<Double, Double>?, servingSite: SiteSummary?): FeatureCollection {
        val (lat, lon) = from ?: return FeatureCollection.fromFeatures(emptyList())
        val est = servingSite?.estimate ?: return FeatureCollection.fromFeatures(emptyList())
        if (!lat.isFinite() || !lon.isFinite()) return FeatureCollection.fromFeatures(emptyList())
        val f = Feature.fromGeometry(
            LineString.fromLngLats(
                listOf(
                    Point.fromLngLat(lon, lat),
                    Point.fromLngLat(est.lon, est.lat),
                ),
            ),
        )
        f.addStringProperty(PROP_RAT, servingSite.rat)
        return FeatureCollection.fromFeature(f)
    }

    /** Formats a metric distance compactly for header and detail rows ("420 m" / "1.4 km"). */
    fun formatDistance(meters: Double): String = when {
        meters < 1_000.0 -> String.format(Locale.US, "%.0f m", meters.coerceAtLeast(0.0))
        else -> String.format(Locale.US, "%.1f km", meters / 1_000.0)
    }
}
