package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.replay.TrackPoint
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs

/**
 * Converts drive-track samples and cell events into MapLibre GeoJSON [FeatureCollection]s.
 *
 * Adjacent segments sharing the same resolved colour (or raw RSRP for the single-argument
 * overload) within [GAP_MS] are coalesced into one `LineString` so joins stay round and feature
 * counts stay small on long drives.
 */
object TrackGeoJson {
    /** Logging pauses longer than this leave a gap rather than a straight line across the map. */
    const val GAP_MS = 60_000L

    /**
     * Faster than any train, so a step beyond it is a position that was wrong at one end, typically
     * the spot GPS was paused at, still on samples taken after the phone had left it. A line across
     * that step would draw a route never travelled.
     */
    const val MAX_STEP_SPEED_MPS = 100.0

    /** Steps shorter than this are left alone; between fixes a second apart, fix noise alone is tens of metres. */
    const val MIN_JUMP_M = 300.0

    /** True when the track should not be drawn from [prev] to [cur]. */
    fun breaksBetween(prev: TrackPoint, cur: TrackPoint): Boolean {
        val dt = cur.t - prev.t
        if (dt > GAP_MS) return true
        val d = SiteLocationEstimator.distanceMeters(prev.lat, prev.lon, cur.lat, cur.lon)
        return d > MIN_JUMP_M && d > MAX_STEP_SPEED_MPS * dt.coerceAtLeast(0L) / 1000.0
    }
    const val PROP_RSRP = "rsrp"
    const val PROP_COLOR = "color"
    const val PROP_BEARING = "bearing"

    /** Below ~1 m/s GPS bearings drift randomly, so the live point falls back to a dot. */
    const val HEADING_MIN_SPEED_MPS = 1.0f

    fun shouldShowHeadingArrow(speedMps: Float?, hasBearing: Boolean, bearing: Float?): Boolean =
        hasBearing &&
            bearing != null &&
            bearing.isFinite() &&
            speedMps != null &&
            speedMps.isFinite() &&
            speedMps > HEADING_MIN_SPEED_MPS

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
            if (breaksBetween(prev, cur)) {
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

    /**
     * Builds track `LineString` features coloured by [metric]. Coalescing by resolved colour
     * rather than raw numeric value keeps feature counts small even for continuous metrics like
     * RTT and downlink throughput.
     */
    fun trackLines(
        points: List<TrackPoint>,
        metric: TrackMetric,
        thresholds: SignalThresholds,
        palette: TrackMetricPalette,
    ): FeatureCollection {
        if (points.size < 2) return FeatureCollection.fromFeatures(emptyList())
        val features = ArrayList<Feature>()
        var runCoords: ArrayList<Point>? = null
        var runColor = 0

        fun flush() {
            val coords = runCoords ?: return
            if (coords.size >= 2) {
                val f = Feature.fromGeometry(LineString.fromLngLats(coords))
                f.addStringProperty(PROP_COLOR, MapStyle.hex(runColor))
                features.add(f)
            }
            runCoords = null
        }

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val cur = points[i]
            if (breaksBetween(prev, cur)) {
                flush()
                continue
            }
            val color = TrackColorMapper.colorFor(cur, metric, thresholds, palette)
            if (runCoords == null) {
                runColor = color
                runCoords = arrayListOf(
                    Point.fromLngLat(prev.lon, prev.lat),
                    Point.fromLngLat(cur.lon, cur.lat),
                )
            } else if (color == runColor) {
                runCoords!!.add(Point.fromLngLat(cur.lon, cur.lat))
            } else {
                flush()
                runColor = color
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

    fun headingPoint(point: TrackPoint?, bearing: Float): FeatureCollection {
        if (point == null || !bearing.isFinite()) return FeatureCollection.fromFeatures(emptyList())
        val f = Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat))
        f.addNumberProperty(PROP_BEARING, bearing.toDouble())
        return FeatureCollection.fromFeature(f)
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
