package dev.satotek.cellscope.ui.comm

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.replay.TrackPoint
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.TrackMap
import dev.satotek.cellscope.ui.theme.Palette

/**
 * The estimated base station a test ran through, found by its cell ID. On a mobile link that site,
 * not the test server, is what sets the result; this is what Cloudflare's server map stands in for.
 */
@Composable
fun rememberSpeedSite(vm: MainViewModel, r: SpeedResult): SiteSummary? {
    val visited by vm.visitedCells.collectAsStateWithLifecycle()
    val rawSites by vm.visitedSites.collectAsStateWithLifecycle()
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()
    val cellId = r.cellId ?: return null
    return remember(visited, rawSites, gnbBits, cellId, r.rat) {
        SiteSummaries.build(visited, rawSites, gnbBits)
            .firstOrNull { it.estimate != null && it.rat == r.rat && cellId in it.cellIds }
    }
}

// No macro cell reaches past ~35 km, and an estimate looser than 10 km cannot point anywhere useful.
// Either means the site's observations disagree, so drawing a link would only frame a wrong place.
private const val MAX_PLAUSIBLE_SITE_DISTANCE_M = 35_000.0
private const val MAX_PLAUSIBLE_SITE_RADIUS_M = 10_000.0

/** Where the test ran, the site it went through, and how far apart they were. */
@Composable
fun SpeedPlacePanel(r: SpeedResult, candidate: SiteSummary?) {
    val lat = r.lat ?: return
    val lon = r.lon ?: return
    val site = candidate?.takeIf { s ->
        val e = s.estimate ?: return@takeIf false
        e.confidenceRadiusM <= MAX_PLAUSIBLE_SITE_RADIUS_M &&
            SiteLocationEstimator.distanceMeters(lat, lon, e.lat, e.lon) <= MAX_PLAUSIBLE_SITE_DISTANCE_M
    }
    val est = site?.estimate
    Panel(title = stringResource(R.string.speed_place)) {
        TrackMap(
            points = listOf(TrackPoint(r.t, lat, lon, r.rsrp)),
            events = emptyList(),
            selectedT = r.t,
            onSelect = {},
            modifier = Modifier.fillMaxWidth().height(220.dp),
            resetKey = r.t,
            showEvents = false,
            servingSite = site,
            servingPosition = lat to lon,
            sites = listOfNotNull(site),
            fitAlso = listOfNotNull(est?.let { it.lat to it.lon }),
        )
        Spacer(Modifier.height(8.dp))
        val text = if (site != null && est != null) {
            val d = SiteLocationEstimator.distanceMeters(lat, lon, est.lat, est.lon)
            stringResource(
                R.string.speed_place_site,
                site.label,
                SiteMapGeoJson.formatDistance(d),
                SiteMapGeoJson.formatDistance(est.confidenceRadiusM),
            )
        } else {
            stringResource(R.string.speed_place_no_site)
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}
