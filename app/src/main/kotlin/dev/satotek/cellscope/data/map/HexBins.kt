package dev.satotek.cellscope.data.map

import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.replay.TrackPoint
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One hexagon of the coverage map: the points that fell in it, summarised as a single [TrackPoint]
 * (numbers averaged, band and PCI by majority) so the track's own colouring and legend apply unchanged.
 */
data class HexBin(val q: Int, val r: Int, val count: Int, val summary: TrackPoint, val ring: List<Pair<Double, Double>>)

/**
 * Bins track points into pointy-top hexagons laid out in Web Mercator. Mercator keeps the cells
 * true hexagons on the map; their size is set in ground metres at the track's middle latitude, which
 * is exact enough over the few kilometres one recording covers.
 *
 * Every point counts once, so a place where the phone sat for an hour outweighs a street driven past
 * in seconds. That is the honest average of what was measured there, and the cell's opacity shows
 * how much it rests on.
 */
object HexBins {
    private const val R = 6_378_137.0
    private val SQRT3 = sqrt(3.0)

    /** Sizes offered, centre to corner in metres; [autoSize] picks one from the track's extent. */
    val SIZES_M = listOf(25.0, 50.0, 100.0, 250.0, 500.0, 1000.0)

    fun bin(points: List<TrackPoint>, sizeM: Double): List<HexBin> {
        if (points.isEmpty()) return emptyList()
        val midLat = (points.minOf { it.lat } + points.maxOf { it.lat }) / 2
        val s = sizeM / cos(Math.toRadians(midLat))
        return points.groupBy { p -> axial(mercX(p.lon), mercY(p.lat), s) }
            .map { (key, inCell) ->
                val (q, r) = key
                HexBin(q, r, inCell.size, summarise(inCell), ring(q, r, s))
            }
    }

    /** About forty cells across the track's longer side, so a walk and a long drive both read at a glance. */
    fun autoSize(points: List<TrackPoint>): Double {
        if (points.size < 2) return SIZES_M[2]
        val midLat = Math.toRadians((points.minOf { it.lat } + points.maxOf { it.lat }) / 2)
        val heightM = Math.toRadians(points.maxOf { it.lat } - points.minOf { it.lat }) * R
        val widthM = Math.toRadians(points.maxOf { it.lon } - points.minOf { it.lon }) * R * cos(midLat)
        val want = maxOf(heightM, widthM) / 40
        return SIZES_M.firstOrNull { it >= want } ?: SIZES_M.last()
    }

    fun geoJson(bins: List<HexBin>, metric: TrackMetric, thresholds: SignalThresholds, palette: TrackMetricPalette): FeatureCollection {
        val most = bins.maxOfOrNull { it.count } ?: 1
        return FeatureCollection.fromFeatures(
            bins.map { b ->
                val ring = b.ring.map { (lat, lon) -> Point.fromLngLat(lon, lat) }
                Feature.fromGeometry(Polygon.fromLngLats(listOf(ring + ring.first()))).apply {
                    addStringProperty("color", MapStyle.hex(TrackColorMapper.colorFor(b.summary, metric, thresholds, palette)))
                    addNumberProperty("opacity", opacity(b.count, most))
                    addNumberProperty("t", b.summary.t)
                }
            },
        )
    }

    /** Thin evidence fades: one sample reads faint, the busiest cell solid, on a log scale between. */
    internal fun opacity(count: Int, most: Int): Float {
        if (most <= 1) return 0.7f
        val share = ln(count.toDouble()) / ln(most.toDouble())
        return (0.3 + 0.45 * share).toFloat()
    }

    internal fun summarise(points: List<TrackPoint>): TrackPoint {
        fun meanInt(pick: (TrackPoint) -> Int?) = points.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        fun <T> majority(pick: (TrackPoint) -> T?) = points.mapNotNull(pick).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val latest = points.maxBy { it.t }
        return TrackPoint(
            t = latest.t,
            lat = points.sumOf { it.lat } / points.size,
            lon = points.sumOf { it.lon } / points.size,
            rsrp = meanInt { it.rsrp },
            sinr = meanInt { it.sinr },
            rsrq = meanInt { it.rsrq },
            rttMs = points.mapNotNull { it.rttMs }.takeIf { it.isNotEmpty() }?.average(),
            rxBps = points.mapNotNull { it.rxBps }.takeIf { it.isNotEmpty() }?.average()?.toLong(),
            band = majority { it.band },
            pci = majority { it.pci },
        )
    }

    private fun mercX(lon: Double) = R * Math.toRadians(lon)
    private fun mercY(lat: Double) = R * ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.0, 85.0)) / 2))
    private fun lonOf(x: Double) = Math.toDegrees(x / R)
    private fun latOf(y: Double) = Math.toDegrees(2 * atan(exp(y / R)) - PI / 2)

    /** Pixel-to-hex for pointy-top axial coordinates, rounded through cube coordinates. */
    internal fun axial(x: Double, y: Double, s: Double): Pair<Int, Int> {
        val fq = (SQRT3 / 3 * x - y / 3) / s
        val fr = (2.0 / 3 * y) / s
        val fs = -fq - fr
        var q = fq.roundToInt()
        var r = fr.roundToInt()
        val rs = fs.roundToInt()
        val dq = abs(q - fq)
        val dr = abs(r - fr)
        val ds = abs(rs - fs)
        if (dq > dr && dq > ds) {
            q = -r - rs
        } else if (dr > ds) {
            r = -q - rs
        }
        return q to r
    }

    private fun ring(q: Int, r: Int, s: Double): List<Pair<Double, Double>> {
        val cx = s * (SQRT3 * q + SQRT3 / 2 * r)
        val cy = s * (1.5 * r)
        return (0 until 6).map { i ->
            val a = Math.toRadians(60.0 * i - 30)
            latOf(cy + s * kotlin.math.sin(a)) to lonOf(cx + s * cos(a))
        }
    }

    /** Distinct bands in the points, most-sampled first, for the filter chips. */
    fun bands(points: List<TrackPoint>): List<String> =
        points.mapNotNull { it.band }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
}
