package dev.satotek.cellscope.data.visits

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin base-station location estimator.
 *
 * Combines an RSRP-weighted centroid (amplitude weighting so stronger observations pull harder)
 * with Gauss-Newton multilateration when enough spatially spread Timing Advance readings exist.
 */
object SiteLocationEstimator {
    const val MAX_ACCURACY_M = 50f
    const val MIN_OBS_INTERVAL_MS = 10_000L
    const val MIN_MOVING_INTERVAL_MS = 2_000L
    const val MIN_OBS_DISTANCE_M = 20.0
    const val MIN_OBSERVATIONS = 5

    const val MAX_TA_SAMPLES = 64
    const val TA_MIN_SPACING_M = 40.0
    const val MAX_TA_DISTANCE_M = 35_000.0
    const val MIN_TA_SAMPLES = 3
    const val MIN_TA_SPREAD_M = 200.0
    const val MIN_TA_MINOR_SPREAD_M = 25.0
    const val MIN_TA_ASPECT_RATIO = 0.05
    const val MAX_TA_SHIFT_FROM_CENTROID_M = 5_000.0
    const val MIN_TA_CONFIDENCE_M = 40.0

    /**
     * Least error assumed of one TA range: an LTE TA step is 78 m, so rounding alone is about 23 m
     * (78 / sqrt 12), with the GPS fix's own error on top.
     */
    const val TA_RANGE_SIGMA_M = 30.0
    const val MIN_CENTROID_CONFIDENCE_M = 50.0

    private const val EARTH_RADIUS_M = 6_371_008.8
    private const val METERS_PER_DEG_LAT = EARTH_RADIUS_M * PI / 180.0
    private const val MAX_GN_ITERATIONS = 50
    private const val GN_CONVERGENCE_M = 0.05
    private const val GN_DIVERGENCE_M = 20_000.0

    /** Linear amplitude weight: 10^((rsrp + 140) / 20), clamped to sane RSRP bounds. */
    fun rsrpWeight(rsrp: Int): Double = 10.0.pow((rsrp.coerceIn(-156, -40) + 140.0) / 20.0)

    /** True if the fix is usable for site estimation. */
    fun isUsableFix(lat: Double, lon: Double, accuracyM: Float?, rsrp: Int?): Boolean {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        if (accuracyM == null || !accuracyM.isFinite() || accuracyM <= 0f || accuracyM > MAX_ACCURACY_M) return false
        if (rsrp == null || rsrp !in -156..-30) return false
        return true
    }

    /**
     * Rate- and space-limits observations per site.
     * Requires spatial movement (>= [MIN_OBS_DISTANCE_M]) after the first sample so lingering at a
     * desk or home does not swamp the centroid, while moving drives record up to once per ~20 m.
     */
    fun shouldRecordObservation(existing: VisitedSite?, nowMs: Long, lat: Double, lon: Double): Boolean {
        if (existing == null) return true
        val dist = distanceMeters(existing.lastObsLat, existing.lastObsLon, lat, lon)
        if (dist < MIN_OBS_DISTANCE_M) return false
        val dt = nowMs - existing.lastObservedAt
        return dt < 0L || dt >= MIN_MOVING_INTERVAL_MS
    }

    /** Adds one eligible observation into [existing] (or starts a new [VisitedSite]). */
    fun recordObservation(
        existing: VisitedSite?,
        plmn: String,
        rat: String,
        siteId: Long,
        lat: Double,
        lon: Double,
        rsrp: Int,
        taDistanceM: Double?,
        nowMs: Long,
    ): VisitedSite {
        val w = rsrpWeight(rsrp)
        val validTa = taDistanceM?.takeIf { it.isFinite() && it in 0.0..MAX_TA_DISTANCE_M }
            ?.let { TaSample(lat, lon, it) }
        if (existing == null) {
            return VisitedSite(
                key = VisitedSite.keyOf(plmn, rat, siteId),
                plmn = plmn,
                rat = rat,
                siteId = siteId,
                count = 1,
                sumW = w,
                sumWLat = w * lat,
                sumWLon = w * lon,
                m2Lat = 0.0,
                m2Lon = 0.0,
                minLat = lat,
                maxLat = lat,
                minLon = lon,
                maxLon = lon,
                bestRsrp = rsrp,
                bestRsrpLat = lat,
                bestRsrpLon = lon,
                firstObservedAt = nowMs,
                lastObservedAt = nowMs,
                lastObsLat = lat,
                lastObsLon = lon,
                taSamples = listOfNotNull(validTa),
            )
        }
        val oldMeanLat = if (existing.sumW > 0.0) existing.sumWLat / existing.sumW else lat
        val oldMeanLon = if (existing.sumW > 0.0) existing.sumWLon / existing.sumW else lon
        val newSumW = existing.sumW + w
        val newSumWLat = existing.sumWLat + w * lat
        val newSumWLon = existing.sumWLon + w * lon
        val newMeanLat = newSumWLat / newSumW
        val newMeanLon = newSumWLon / newSumW
        val newM2Lat = (existing.m2Lat + w * (lat - oldMeanLat) * (lat - newMeanLat)).coerceAtLeast(0.0)
        val newM2Lon = (existing.m2Lon + w * (lon - oldMeanLon) * (lon - newMeanLon)).coerceAtLeast(0.0)
        val betterRsrp = rsrp > existing.bestRsrp
        val nextTa = if (validTa != null) addTaSample(existing.taSamples, validTa) else existing.taSamples
        return existing.copy(
            count = existing.count + 1,
            sumW = newSumW,
            sumWLat = newSumWLat,
            sumWLon = newSumWLon,
            m2Lat = newM2Lat,
            m2Lon = newM2Lon,
            minLat = minOf(existing.minLat, lat),
            maxLat = maxOf(existing.maxLat, lat),
            minLon = minOf(existing.minLon, lon),
            maxLon = maxOf(existing.maxLon, lon),
            bestRsrp = if (betterRsrp) rsrp else existing.bestRsrp,
            bestRsrpLat = if (betterRsrp) lat else existing.bestRsrpLat,
            bestRsrpLon = if (betterRsrp) lon else existing.bestRsrpLon,
            firstObservedAt = minOf(existing.firstObservedAt, nowMs),
            lastObservedAt = maxOf(existing.lastObservedAt, nowMs),
            lastObsLat = lat,
            lastObsLon = lon,
            taSamples = nextTa,
        )
    }

    /** Updates TA samples on an existing site without inflating centroid counts when stationary. */
    fun addTaOnly(existing: VisitedSite, lat: Double, lon: Double, taDistanceM: Double): VisitedSite {
        if (!taDistanceM.isFinite() || taDistanceM !in 0.0..MAX_TA_DISTANCE_M) return existing
        return existing.copy(taSamples = addTaSample(existing.taSamples, TaSample(lat, lon, taDistanceM)))
    }

    /**
     * Maintains at most [MAX_TA_SAMPLES] spatially spread TA observations.
     * A sample within [TA_MIN_SPACING_M] of an existing point refreshes that cell; once full,
     * one sample from the closest pair is dropped to preserve angular coverage around the site.
     */
    fun addTaSample(existing: List<TaSample>, sample: TaSample): List<TaSample> {
        if (!sample.lat.isFinite() || !sample.lon.isFinite() || !sample.distanceM.isFinite() ||
            sample.distanceM !in 0.0..MAX_TA_DISTANCE_M
        ) {
            return existing
        }
        val list = existing.toMutableList()
        var nearestIdx = -1
        var nearestDist = Double.MAX_VALUE
        for (i in list.indices) {
            val d = distanceMeters(list[i].lat, list[i].lon, sample.lat, sample.lon)
            if (d < nearestDist) {
                nearestDist = d
                nearestIdx = i
            }
        }
        if (nearestIdx >= 0 && nearestDist < TA_MIN_SPACING_M) {
            list[nearestIdx] = sample
        } else {
            list.add(sample)
        }
        return thinTaSamples(list).sortedWith(TA_COMPARATOR)
    }

    /** Idempotently merges two TA sample sets while keeping the result spatially thinned to <= [MAX_TA_SAMPLES]. */
    fun mergeTaSamples(a: List<TaSample>, b: List<TaSample>): List<TaSample> {
        if (a == b && a.size <= MAX_TA_SAMPLES) return a
        val combined = (a + b)
            .filter { it.lat.isFinite() && it.lon.isFinite() && it.distanceM.isFinite() && it.distanceM in 0.0..MAX_TA_DISTANCE_M }
            .sortedWith(TA_COMPARATOR)
        val deduped = ArrayList<TaSample>(combined.size)
        for (s in combined) {
            if (deduped.none { distanceMeters(it.lat, it.lon, s.lat, s.lon) < TA_MIN_SPACING_M }) {
                deduped.add(s)
            }
        }
        return thinTaSamples(deduped).sortedWith(TA_COMPARATOR)
    }

    private fun thinTaSamples(input: List<TaSample>): List<TaSample> {
        if (input.size <= MAX_TA_SAMPLES) return input
        val kept = input.toMutableList()
        val originLat = kept.map { it.lat }.average()
        val mPerDegLon = metersPerDegLon(originLat)
        while (kept.size > MAX_TA_SAMPLES) {
            var bestI = 0
            var bestJ = 1
            var minD2 = Double.MAX_VALUE
            for (i in 0 until kept.size - 1) {
                val ai = kept[i]
                for (j in i + 1 until kept.size) {
                    val aj = kept[j]
                    val dx = (aj.lon - ai.lon) * mPerDegLon
                    val dy = (aj.lat - ai.lat) * METERS_PER_DEG_LAT
                    val d2 = dx * dx + dy * dy
                    if (d2 < minD2) {
                        minD2 = d2
                        bestI = i
                        bestJ = j
                    }
                }
            }
            // Drop whichever point in the closest pair is more crowded by the rest of the set.
            val nextI = nearestOtherDist2(kept, bestI, bestJ, mPerDegLon)
            val nextJ = nearestOtherDist2(kept, bestJ, bestI, mPerDegLon)
            kept.removeAt(if (nextI < nextJ) bestI else bestJ)
        }
        return kept
    }

    private fun nearestOtherDist2(list: List<TaSample>, idx: Int, skip: Int, mPerDegLon: Double): Double {
        val p = list[idx]
        var best = Double.MAX_VALUE
        for (k in list.indices) {
            if (k == idx || k == skip) continue
            val q = list[k]
            val dx = (q.lon - p.lon) * mPerDegLon
            val dy = (q.lat - p.lat) * METERS_PER_DEG_LAT
            val d2 = dx * dx + dy * dy
            if (d2 < best) best = d2
        }
        return best
    }

    /**
     * Estimates the base-station position for [site]. Returns null until at least
     * [MIN_OBSERVATIONS] samples have been accumulated.
     */
    fun estimate(site: VisitedSite): SiteLocationEstimate? {
        if (site.count < MIN_OBSERVATIONS || !site.sumW.isFinite() || site.sumW <= 0.0) return null
        val cLat = site.sumWLat / site.sumW
        val cLon = site.sumWLon / site.sumW
        if (!cLat.isFinite() || !cLon.isFinite() || cLat !in -90.0..90.0 || cLon !in -180.0..180.0) return null

        val mLon = metersPerDegLon(cLat)
        val varLatM2 = (site.m2Lat / site.sumW).coerceAtLeast(0.0) * METERS_PER_DEG_LAT * METERS_PER_DEG_LAT
        val varLonM2 = (site.m2Lon / site.sumW).coerceAtLeast(0.0) * mLon * mLon
        val centroidSpreadM = sqrt(varLatM2 + varLonM2)
        val centroidEstimate = SiteLocationEstimate(
            lat = cLat,
            lon = cLon,
            confidenceRadiusM = centroidSpreadM.coerceAtLeast(MIN_CENTROID_CONFIDENCE_M),
            method = EstimationMethod.CENTROID,
            observationCount = site.count,
            taSampleCount = site.taSamples.size,
        )

        if (site.taSamples.size < MIN_TA_SAMPLES) return centroidEstimate
        return solveMultilateration(site, cLat, cLon, mLon) ?: centroidEstimate
    }

    private fun solveMultilateration(
        site: VisitedSite,
        originLat: Double,
        originLon: Double,
        mLon: Double,
    ): SiteLocationEstimate? {
        val samples = site.taSamples
        val n = samples.size
        val xs = DoubleArray(n)
        val ys = DoubleArray(n)
        val ds = DoubleArray(n)
        for (i in 0 until n) {
            xs[i] = (samples[i].lon - originLon) * mLon
            ys[i] = (samples[i].lat - originLat) * METERS_PER_DEG_LAT
            ds[i] = samples[i].distanceM
        }

        // Require sufficient spatial baseline so TA circles actually intersect cleanly.
        var maxPairwise = 0.0
        for (i in 0 until n - 1) {
            for (j in i + 1 until n) {
                val d = hypot(xs[j] - xs[i], ys[j] - ys[i])
                if (d > maxPairwise) maxPairwise = d
            }
        }
        if (maxPairwise <= MIN_TA_SPREAD_M) return null

        // Reject collinear / 1D tracks (e.g. a single straight road) where left/right mirror
        // solutions are indistinguishable and the Jacobian becomes rank-deficient.
        var meanX = 0.0
        var meanY = 0.0
        for (i in 0 until n) {
            meanX += xs[i]
            meanY += ys[i]
        }
        meanX /= n
        meanY /= n
        var cxx = 0.0
        var cyy = 0.0
        var cxy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - meanX
            val dy = ys[i] - meanY
            cxx += dx * dx
            cyy += dy * dy
            cxy += dx * dy
        }
        cxx /= n
        cyy /= n
        cxy /= n
        val disc = sqrt(((cxx - cyy) * (cxx - cyy) + 4.0 * cxy * cxy).coerceAtLeast(0.0))
        val lambda1 = ((cxx + cyy + disc) / 2.0).coerceAtLeast(0.0)
        val lambda2 = ((cxx + cyy - disc) / 2.0).coerceAtLeast(0.0)
        val majorSpread = sqrt(lambda1)
        val minorSpread = sqrt(lambda2)
        if (majorSpread <= 0.0 || minorSpread < MIN_TA_MINOR_SPREAD_M || minorSpread / majorSpread < MIN_TA_ASPECT_RATIO) {
            return null
        }

        fun cost(px: Double, py: Double): Double {
            var sum = 0.0
            for (i in 0 until n) {
                val r = hypot(px - xs[i], py - ys[i]) - ds[i]
                sum += r * r
            }
            return sum
        }

        // Seed at the weighted centroid (0, 0); nudge slightly if it sits directly on a sample.
        var x = 0.0
        var y = 0.0
        if ((0 until n).any { hypot(x - xs[it], y - ys[it]) < 1.0 }) {
            x = 1.0
            y = 1.0
        }
        var curCost = cost(x, y)
        var converged = false

        for (iter in 0 until MAX_GN_ITERATIONS) {
            var a00 = 0.0
            var a01 = 0.0
            var a11 = 0.0
            var b0 = 0.0
            var b1 = 0.0
            for (i in 0 until n) {
                val rx = x - xs[i]
                val ry = y - ys[i]
                val rho = hypot(rx, ry)
                if (rho < 1e-6) continue
                val gx = rx / rho
                val gy = ry / rho
                val residual = rho - ds[i]
                a00 += gx * gx
                a01 += gx * gy
                a11 += gy * gy
                b0 -= gx * residual
                b1 -= gy * residual
            }
            val trace = a00 + a11
            val det = a00 * a11 - a01 * a01
            if (!det.isFinite() || trace <= 1e-9 || det <= 1e-4 * trace * trace) return null

            val dx = (a11 * b0 - a01 * b1) / det
            val dy = (a00 * b1 - a01 * b0) / det
            if (!dx.isFinite() || !dy.isFinite()) return null

            if (hypot(dx, dy) < GN_CONVERGENCE_M) {
                converged = true
                break
            }

            // Backtracking line search keeps Gauss-Newton monotone on noisy range circles.
            var alpha = 1.0
            var accepted = false
            for (bt in 0 until 10) {
                val nx = x + alpha * dx
                val ny = y + alpha * dy
                val nextCost = cost(nx, ny)
                if (nextCost.isFinite() && nextCost <= curCost + 1e-9) {
                    val step = hypot(nx - x, ny - y)
                    x = nx
                    y = ny
                    curCost = nextCost
                    accepted = true
                    if (step < GN_CONVERGENCE_M) converged = true
                    break
                }
                alpha *= 0.5
            }
            if (!accepted) {
                // Gradient is already essentially flat at the current iterate.
                if (hypot(b0, b1) < 1.0) converged = true else return null
                break
            }
            if (hypot(x, y) > GN_DIVERGENCE_M) return null
            if (converged) break
        }

        if (!converged) return null
        if (hypot(x, y) > MAX_TA_SHIFT_FROM_CENTROID_M) return null

        val radius = taConfidenceRadius(x, y, xs, ys, curCost) ?: return null

        val estLat = originLat + y / METERS_PER_DEG_LAT
        val estLon = originLon + x / mLon
        if (!estLat.isFinite() || !estLon.isFinite() || estLat !in -90.0..90.0 || estLon !in -180.0..180.0) {
            return null
        }
        return SiteLocationEstimate(
            lat = estLat,
            lon = estLon,
            confidenceRadiusM = radius.coerceAtLeast(MIN_TA_CONFIDENCE_M),
            method = EstimationMethod.TA_MULTILATERATION,
            observationCount = site.count,
            taSampleCount = n,
        )
    }

    /**
     * How far the fitted site can be from the truth: the root of the trace of the fit's covariance,
     * sigma^2 (J^T J)^-1. The residual spread alone stays the same however many readings agree; this
     * shrinks as they pile up and as they surround the site, and widens when they sit on one side,
     * which is what a radius drawn on the map should say.
     *
     * Sigma comes from the residuals with the two fitted coordinates taken off, but never below
     * [TA_RANGE_SIGMA_M]: a few readings that happen to agree would otherwise claim metres.
     */
    private fun taConfidenceRadius(x: Double, y: Double, xs: DoubleArray, ys: DoubleArray, cost: Double): Double? {
        val n = xs.size
        var a00 = 0.0
        var a01 = 0.0
        var a11 = 0.0
        for (i in 0 until n) {
            val rx = x - xs[i]
            val ry = y - ys[i]
            val rho = hypot(rx, ry)
            if (rho < 1e-6) continue
            a00 += rx * rx / (rho * rho)
            a01 += rx * ry / (rho * rho)
            a11 += ry * ry / (rho * rho)
        }
        val det = a00 * a11 - a01 * a01
        if (!det.isFinite() || det <= 1e-9) return null
        val sigma2 = maxOf(cost / (n - 2).coerceAtLeast(1), TA_RANGE_SIGMA_M * TA_RANGE_SIGMA_M)
        return sqrt(sigma2 * (a00 + a11) / det).takeIf { it.isFinite() }
    }

    /** Haversine great-circle distance in meters. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2.0).let { it * it } +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2.0).let { it * it }
        return 2.0 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /**
     * Generates a closed ring of `(lat, lon)` vertices approximating a circle of [radiusM] meters
     * around `(lat, lon)` for both MapLibre polygons and KML export.
     */
    fun circlePolygon(lat: Double, lon: Double, radiusM: Double, segments: Int = 48): List<Pair<Double, Double>> {
        val r = radiusM.coerceAtLeast(1.0)
        val count = segments.coerceAtLeast(12)
        val mLon = metersPerDegLon(lat)
        return List(count + 1) { i ->
            val angle = 2.0 * PI * (i % count) / count
            val pLat = (lat + (r * sin(angle)) / METERS_PER_DEG_LAT).coerceIn(-89.9999, 89.9999)
            val pLon = (lon + (r * cos(angle)) / mLon).coerceIn(-180.0, 180.0)
            pLat to pLon
        }
    }

    private fun metersPerDegLon(latDeg: Double): Double =
        METERS_PER_DEG_LAT * cos(Math.toRadians(latDeg)).coerceAtLeast(1e-6)

    private val TA_COMPARATOR = compareBy<TaSample>({ it.lat }, { it.lon }, { it.distanceM })
}
