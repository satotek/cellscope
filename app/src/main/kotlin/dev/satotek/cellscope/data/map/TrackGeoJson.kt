package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.replay.TrackPoint
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs

/**
 * Converts drive-track samples and cell events into MapLibre GeoJSON [FeatureCollection]s.
 *
 * Track segments store the serving `rsrp` property directly so the MapLibre `LineLayer` can colour
 * them with a data-driven `step` expression derived from the active [SignalThresholds]. Adjacent
 * segments sharing the same `rsrp` within [GAP_MS] are coalesced into one `LineString` so joins
 * stay round and feature counts stay small on long drives.
 */
object TrackGeoJson {
    /** Logging pauses longer than this leave a gap rather than a straight line across the map. */
    const val GAP_MS = 60_000L
    const val PROP_RSRP = "rsrp"

    fun trackLines(points: List<TrackPoint>): FeatureCollection {
        if (points.size < 2) return FeatureCollection.fromFeatures(emptyList())
        val features = ArrayList<Feature>()
        var runCoords: ArrayList<Point>? = null
        var runRsrp: Int? = null

        fun flush() {
            val coords = runCoords ?: return
            if (coords.size >= 2) {
                val f = Feature.fromGeometry(LineString.fromLngLats(coords))
                runRsrp?.let { f.addNumberProperty(PROP_RSRP, it) }
                features.add(f)
            }
            runCoords = null
        }

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val cur = points[i]
            if (cur.t - prev.t > GAP_MS) {
                flush()
                continue
            }
            val rsrp = cur.rsrp
            if (runCoords == null) {
                runRsrp = rsrp
                runCoords = arrayListOf(
                    Point.fromLngLat(prev.lon, prev.lat),
                    Point.fromLngLat(cur.lon, cur.lat),
                )
            } else if (rsrp == runRsrp) {
                runCoords!!.add(Point.fromLngLat(cur.lon, cur.lat))
            } else {
                flush()
                runRsrp = rsrp
                runCoords = arrayListOf(
                    Point.fromLngLat(prev.lon, prev.lat),
                    Point.fromLngLat(cur.lon, cur.lat),
                )
            }
        }
        flush()
        return FeatureCollection.fromFeatures(features)
    }

    fun eventPoints(points: List<TrackPoint>, events: List<CellEvent>): FeatureCollection {
        if (points.isEmpty() || events.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
        val indices = events.map { nearestIndex(points, it.t) }.distinct()
        val features = indices.map { i ->
            Feature.fromGeometry(Point.fromLngLat(points[i].lon, points[i].lat))
        }
        return FeatureCollection.fromFeatures(features)
    }

    fun singlePoint(point: TrackPoint?): FeatureCollection {
        if (point == null) return FeatureCollection.fromFeatures(emptyList())
        return FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat)))
    }

    fun nearestIndex(points: List<TrackPoint>, t: Long): Int {
        val i = points.binarySearchBy(t) { it.t }
        if (i >= 0) return i
        val ins = -i - 1
        return listOf(ins - 1, ins)
            .filter { it in points.indices }
            .minByOrNull { abs(points[it].t - t) } ?: 0
    }
}
