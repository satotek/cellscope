package dev.satotek.cellscope

import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.data.visits.TaSample
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class SiteLocationEstimatorTest {
    private val trueLat = 35.681236
    private val trueLon = 139.767125
    private val metersPerDegLat = 111_195.08
    private val metersPerDegLon = metersPerDegLat * cos(Math.toRadians(trueLat))

    private fun offset(dxMeters: Double, dyMeters: Double): Pair<Double, Double> =
        (trueLat + dyMeters / metersPerDegLat) to (trueLon + dxMeters / metersPerDegLon)

    @Test fun requiresAtLeastFiveObservations() {
        var site: VisitedSite? = null
        for (i in 1..4) {
            val (lat, lon) = offset(i * 50.0, 0.0)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 1001L, lat, lon, -85, null, i * 10_000L)
            assertNull("should not estimate with only $i observations", SiteLocationEstimator.estimate(site))
        }
        val (lat5, lon5) = offset(250.0, 40.0)
        site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 1001L, lat5, lon5, -85, null, 50_000L)
        val est = SiteLocationEstimator.estimate(site)
        assertNotNull(est)
        assertEquals(EstimationMethod.CENTROID, est!!.method)
        assertEquals(5, est.observationCount)
    }

    @Test fun weightedCentroidPullsTowardStrongerReadings() {
        val rng = Random(42)
        var site: VisitedSite? = null
        // Asymmetric distribution: close strong points near the tower plus many distant weak points to the east.
        val points = buildList {
            for (k in 0 until 8) {
                val angle = 2.0 * PI * k / 8.0
                val dist = 60.0 + rng.nextDouble(-10.0, 10.0)
                add(dist * cos(angle) to dist * sin(angle))
            }
            for (k in 0 until 20) {
                val dx = 400.0 + rng.nextDouble(0.0, 400.0)
                val dy = rng.nextDouble(-300.0, 300.0)
                add(dx to dy)
            }
        }
        points.forEachIndexed { idx, (dx, dy) ->
            val (lat, lon) = offset(dx, dy)
            val d = SiteLocationEstimator.distanceMeters(trueLat, trueLon, lat, lon).coerceAtLeast(20.0)
            // Log-distance path loss with ±3 dB shadowing noise.
            val rsrp = (-52.0 - 35.0 * log10(d / 30.0) + rng.nextDouble(-3.0, 3.0)).roundToInt().coerceIn(-140, -44)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "NR", 2002L, lat, lon, rsrp, null, idx * 10_000L)
        }
        val est = SiteLocationEstimator.estimate(site!!)!!
        val err = SiteLocationEstimator.distanceMeters(trueLat, trueLon, est.lat, est.lon)
        assertEquals(EstimationMethod.CENTROID, est.method)
        assertTrue("weighted centroid error ${err}m should stay within 100m", err < 100.0)
        assertTrue("confidence radius should be positive and finite", est.confidenceRadiusM.isFinite() && est.confidenceRadiusM >= SiteLocationEstimator.MIN_CENTROID_CONFIDENCE_M)
    }

    @Test fun taMultilaterationRecoversOffCenterSiteWithinTolerance() {
        val rng = Random(1234)
        var site: VisitedSite? = null
        // All observations lie in the south-east quadrant so the weighted centroid sits ~450 m away.
        val coords = listOf(
            200.0 to -120.0,
            350.0 to -80.0,
            520.0 to -160.0,
            640.0 to -310.0,
            450.0 to -420.0,
            260.0 to -480.0,
            120.0 to -360.0,
            310.0 to -260.0,
            580.0 to -520.0,
            400.0 to -600.0,
            180.0 to -240.0,
            490.0 to -210.0,
        )
        coords.forEachIndexed { idx, (dx, dy) ->
            val (lat, lon) = offset(dx, dy)
            val trueDist = SiteLocationEstimator.distanceMeters(trueLat, trueLon, lat, lon)
            // Quantise to LTE TA steps (78.12 m) plus modest multipath jitter.
            val taStep = ((trueDist + rng.nextDouble(-25.0, 25.0)) / 78.12).roundToInt().coerceAtLeast(0)
            val taDist = taStep * 78.12
            val rsrp = (-60.0 - 30.0 * log10(trueDist / 50.0)).roundToInt().coerceIn(-130, -50)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 12345L, lat, lon, rsrp, taDist, idx * 10_000L)
        }
        val est = SiteLocationEstimator.estimate(site!!)!!
        val err = SiteLocationEstimator.distanceMeters(trueLat, trueLon, est.lat, est.lon)
        assertEquals(EstimationMethod.TA_MULTILATERATION, est.method)
        assertTrue("TA multilateration error ${err}m should be within 80m", err < 80.0)
        assertTrue("RMS confidence ${est.confidenceRadiusM}m should stay reasonable", est.confidenceRadiusM in 40.0..150.0)
    }

    private fun arcSite(samples: Int, spanDeg: Double, rangeM: Double = 1_500.0): VisitedSite {
        val rng = Random(7)
        var site: VisitedSite? = null
        repeat(samples) { k ->
            val a = Math.toRadians(-spanDeg / 2 + spanDeg * k / (samples - 1).coerceAtLeast(1))
            val (lat, lon) = offset(rangeM * cos(a), rangeM * sin(a))
            val dist = SiteLocationEstimator.distanceMeters(trueLat, trueLon, lat, lon) + rng.nextDouble(-20.0, 20.0)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 1L, lat, lon, -90, dist, k * 10_000L)
        }
        return site!!
    }

    @Test fun taRadiusShrinksAsReadingsAccumulate() {
        val few = SiteLocationEstimator.estimate(arcSite(6, 45.0))!!
        val many = SiteLocationEstimator.estimate(arcSite(30, 45.0))!!
        assertEquals(EstimationMethod.TA_MULTILATERATION, few.method)
        assertEquals(EstimationMethod.TA_MULTILATERATION, many.method)
        assertTrue("few ${few.confidenceRadiusM} > many ${many.confidenceRadiusM}", few.confidenceRadiusM > many.confidenceRadiusM)
    }

    @Test fun taRadiusIsWiderWhenReadingsSitOnOneSide() {
        val oneSide = SiteLocationEstimator.estimate(arcSite(8, 45.0))!!
        val around = SiteLocationEstimator.estimate(arcSite(8, 300.0))!!
        assertTrue("one side ${oneSide.confidenceRadiusM} > around ${around.confidenceRadiusM}", oneSide.confidenceRadiusM > around.confidenceRadiusM)
        assertEquals(SiteLocationEstimator.MIN_TA_CONFIDENCE_M, around.confidenceRadiusM, 1e-6)
    }

    @Test fun taFallsBackToCentroidWhenSpreadTooSmall() {
        var site: VisitedSite? = null
        // All points within ~120 m of each other (< 200 m baseline).
        val offsets = listOf(0.0 to 0.0, 60.0 to 10.0, 110.0 to 40.0, 50.0 to 90.0, 10.0 to 70.0)
        offsets.forEachIndexed { idx, (dx, dy) ->
            val (lat, lon) = offset(dx, dy)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 3003L, lat, lon, -85, 312.48, idx * 10_000L)
        }
        val est = SiteLocationEstimator.estimate(site!!)!!
        assertEquals(EstimationMethod.CENTROID, est.method)
    }

    @Test fun taFallsBackToCentroidOnCollinearTrack() {
        var site: VisitedSite? = null
        // Straight east-west road with tiny 2 m GPS jitter: mirror ambiguity makes multilateration invalid.
        val xs = listOf(-400.0, -250.0, -100.0, 50.0, 200.0, 350.0, 500.0)
        xs.forEachIndexed { idx, dx ->
            val dy = if (idx % 2 == 0) 2.0 else -2.0
            val (lat, lon) = offset(dx, dy)
            val dist = SiteLocationEstimator.distanceMeters(trueLat + 300.0 / metersPerDegLat, trueLon, lat, lon)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 4004L, lat, lon, -90, dist, idx * 10_000L)
        }
        val est = SiteLocationEstimator.estimate(site!!)!!
        assertEquals(EstimationMethod.CENTROID, est.method)
    }

    @Test fun singlePointClusterFallsBackCleanly() {
        var site: VisitedSite? = null
        for (i in 1..8) {
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 5005L, trueLat, trueLon, -95, 234.36, i * 10_000L)
        }
        val est = SiteLocationEstimator.estimate(site!!)!!
        assertEquals(EstimationMethod.CENTROID, est.method)
        assertEquals(trueLat, est.lat, 1e-6)
        assertEquals(trueLon, est.lon, 1e-6)
        assertEquals(SiteLocationEstimator.MIN_CENTROID_CONFIDENCE_M, est.confidenceRadiusM, 1e-6)
    }

    @Test fun taFallsBackWhenSolutionLandsOverFiveKmFromCentroid() {
        var site: VisitedSite? = null
        val (farLat, farLon) = offset(8_000.0, 0.0)
        // Observations clustered around origin, but TA ranges point to a site 8 km east.
        val pts = listOf(0.0 to 0.0, 300.0 to 0.0, 150.0 to 300.0, 0.0 to 300.0, 300.0 to 300.0)
        pts.forEachIndexed { idx, (dx, dy) ->
            val (lat, lon) = offset(dx, dy)
            val dist = SiteLocationEstimator.distanceMeters(farLat, farLon, lat, lon)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 6006L, lat, lon, -100, dist, idx * 10_000L)
        }
        val est = SiteLocationEstimator.estimate(site!!)!!
        assertEquals(EstimationMethod.CENTROID, est.method)
    }

    @Test fun taSampleSetStaysBoundedAndPreservesSpatialSpan() {
        var samples = emptyList<TaSample>()
        for (gx in 0 until 15) {
            for (gy in 0 until 15) {
                val (lat, lon) = offset(gx * 80.0, gy * 80.0)
                samples = SiteLocationEstimator.addTaSample(samples, TaSample(lat, lon, 300.0))
            }
        }
        assertEquals(SiteLocationEstimator.MAX_TA_SAMPLES, samples.size)
        val spanLat = (samples.maxOf { it.lat } - samples.minOf { it.lat }) * metersPerDegLat
        val spanLon = (samples.maxOf { it.lon } - samples.minOf { it.lon }) * metersPerDegLon
        assertTrue("thinned TA set should keep broad north-south span (was ${spanLat}m)", spanLat > 900.0)
        assertTrue("thinned TA set should keep broad east-west span (was ${spanLon}m)", spanLon > 900.0)
    }

    @Test fun throttleRequiresMovementAfterFirstObservation() {
        assertTrue(SiteLocationEstimator.shouldRecordObservation(null, 1_000L, trueLat, trueLon))
        val first = SiteLocationEstimator.recordObservation(null, "440-10", "LTE", 1L, trueLat, trueLon, -90, null, 1_000L)
        // Stationary even after 60s should not accumulate duplicate desk samples.
        assertFalse(SiteLocationEstimator.shouldRecordObservation(first, 61_000L, trueLat, trueLon))
        val (nearLat, nearLon) = offset(10.0, 0.0)
        assertFalse(SiteLocationEstimator.shouldRecordObservation(first, 20_000L, nearLat, nearLon))
        // Moving >= 20 m within < 2 s is still throttled; after >= 2 s it is accepted.
        val (movedLat, movedLon) = offset(30.0, 0.0)
        assertFalse(SiteLocationEstimator.shouldRecordObservation(first, 2_000L, movedLat, movedLon))
        assertTrue(SiteLocationEstimator.shouldRecordObservation(first, 3_500L, movedLat, movedLon))
    }

    @Test fun siteMergeCombinesDisjointBatchesAndIsIdempotentOnOverlap() {
        var batchA: VisitedSite? = null
        var batchB: VisitedSite? = null
        var sequential: VisitedSite? = null
        val obs = listOf(
            Triple(0.0, 0.0, -80),
            Triple(100.0, 50.0, -85),
            Triple(200.0, -40.0, -90),
            Triple(-80.0, 140.0, -82),
            Triple(160.0, 180.0, -88),
            Triple(-120.0, -90.0, -92),
        )
        obs.forEachIndexed { idx, (dx, dy, rsrp) ->
            val (lat, lon) = offset(dx, dy)
            val t = (idx + 1) * 10_000L
            sequential = SiteLocationEstimator.recordObservation(sequential, "440-10", "LTE", 77L, lat, lon, rsrp, 234.36, t)
            if (idx < 3) {
                batchA = SiteLocationEstimator.recordObservation(batchA, "440-10", "LTE", 77L, lat, lon, rsrp, 234.36, t)
            } else {
                batchB = SiteLocationEstimator.recordObservation(batchB, "440-10", "LTE", 77L, lat, lon, rsrp, 234.36, t)
            }
        }
        val a = batchA!!
        val b = batchB!!
        val seq = sequential!!
        val merged = a.merge(b)
        assertEquals(6, merged.count)
        assertEquals(seq.sumW, merged.sumW, 1e-6)
        assertEquals(seq.sumWLat, merged.sumWLat, 1e-6)
        assertEquals(seq.sumWLon, merged.sumWLon, 1e-6)
        assertEquals(seq.m2Lat, merged.m2Lat, 1e-12)
        assertEquals(seq.m2Lon, merged.m2Lon, 1e-12)
        // Re-merging with self or an earlier backup slice must not double-count.
        assertEquals(merged, merged.merge(merged))
        assertEquals(6, merged.merge(a).count)
        assertEquals(6, merged.merge(b).count)
    }

    @Test fun siteSummariesJoinSectorsAndResolveLegacyCells() {
        val legacyCell1 = VisitedCell("440-10:LTE:25601", "440-10", "LTE", 25601L, "B1", 101, 100, 10L, 50L, -85, 2, setOf("SIM1"))
        val legacyCell2 = VisitedCell("440-10:LTE:25602", "440-10", "LTE", 25602L, "B3", 102, 1300, 20L, 80L, -78, 3, setOf("SIM1"))
        // 25601 shr 8 == 100, 25602 shr 8 == 100
        var site: VisitedSite? = null
        for (i in 0 until 6) {
            val (lat, lon) = offset(i * 40.0, (i % 2) * 30.0)
            site = SiteLocationEstimator.recordObservation(site, "440-10", "LTE", 100L, lat, lon, -82, null, 100L + i * 10_000L)
        }
        val summaries = SiteSummaries.build(listOf(legacyCell1, legacyCell2), listOf(site!!))
        assertEquals(1, summaries.size)
        val s = summaries.single()
        assertEquals("eNB 100", s.label)
        assertEquals(listOf("B1", "B3"), s.bands)
        assertEquals(listOf(101, 102), s.pcis)
        assertEquals(-78, s.bestRsrp)
        assertNotNull(s.estimate)
    }

    @Test fun circlePolygonIsClosedAtRequestedRadius() {
        val ring = SiteLocationEstimator.circlePolygon(trueLat, trueLon, 250.0, segments = 36)
        assertEquals(37, ring.size)
        assertEquals(ring.first(), ring.last())
        for ((lat, lon) in ring) {
            val d = SiteLocationEstimator.distanceMeters(trueLat, trueLon, lat, lon)
            assertEquals(250.0, d, 2.0)
        }
    }
}
