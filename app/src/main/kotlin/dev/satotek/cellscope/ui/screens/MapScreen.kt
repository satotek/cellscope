package dev.satotek.cellscope.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.map.TrackColorMapper
import dev.satotek.cellscope.data.map.TrackLegend
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.map.TrackMetricPalette
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.replay.Track
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.TrackMap
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette
import java.util.Locale

/** Windows offered on the map. Longer than the charts' default: the map answers "where", not "when". */
private val MapWindows = listOf(5, 15, 60)

/**
 * The map as a screen of its own: the whole tab is the map, so one finger pans and pinches zoom
 * without fighting a scrolling page. What is being measured and where sits in a card on top.
 */
@Composable
fun MapScreen(vm: MainViewModel, s: Snapshot) {
    var minutes by rememberSaveable { mutableIntStateOf(MapWindows.last()) }
    var selectedT by remember { mutableStateOf<Long?>(null) }
    var selectedSiteKey by remember { mutableStateOf<String?>(null) }
    var showLayersSheet by rememberSaveable { mutableStateOf(false) }
    var overlayHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    val metric by vm.mapTrackMetric.collectAsStateWithLifecycle()
    val showSites by vm.mapShowSites.collectAsStateWithLifecycle()
    val showEvents by vm.mapShowEvents.collectAsStateWithLifecycle()

    val h = s.history
    val windowMs = minutes * 60_000L
    val latest = h.lastOrNull()?.t ?: 0L
    val vis = remember(h, windowMs) { h.filter { it.t >= latest - windowMs } }
    val points = remember(vis) { Track.points(vis) }
    val events = remember(s.events, vis) { s.events.filter { it.t >= (vis.firstOrNull()?.t ?: 0L) } }

    val visited by vm.visitedCells.collectAsStateWithLifecycle()
    val rawSites by vm.visitedSites.collectAsStateWithLifecycle()
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()
    val placeName by vm.placeName.collectAsStateWithLifecycle()
    // Only while this screen is composed, so the geocoder is never asked in the background.
    LaunchedEffect(s.location) { s.location?.let { (lat, lon) -> vm.resolvePlace(lat, lon) } }
    val estimated = remember(visited, rawSites, gnbBits) {
        SiteSummaries.build(visited, rawSites, gnbBits).filter { it.estimate != null }
    }
    val servingSite = remember(s.serving, estimated) {
        SiteMapGeoJson.findServingSite(s.serving, estimated)
    }
    val servingSiteDistanceM = remember(s.location, servingSite) {
        val (lat, lon) = s.location ?: return@remember null
        val est = servingSite?.estimate ?: return@remember null
        SiteLocationEstimator.distanceMeters(lat, lon, est.lat, est.lon)
    }
    val selectedSite = remember(estimated, selectedSiteKey) {
        selectedSiteKey?.let { key -> estimated.firstOrNull { it.key == key } }
    }
    val selectedSiteDistanceM = remember(s.location, selectedSite) {
        val (lat, lon) = s.location ?: return@remember null
        val est = selectedSite?.estimate ?: return@remember null
        SiteLocationEstimator.distanceMeters(lat, lon, est.lat, est.lon)
    }

    val thresholds = LocalSignalThresholds.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val goodArgb = Palette.good.toArgb()
    val fairArgb = Palette.fair.toArgb()
    val poorArgb = Palette.poor.toArgb()
    val noneArgb = Palette.textDim.toArgb()
    val metricPalette = remember(goodArgb, fairArgb, poorArgb, noneArgb, isDark) {
        TrackMetricPalette(goodArgb, fairArgb, poorArgb, noneArgb, isDark)
    }
    val legend = remember(points, metric, thresholds, metricPalette) {
        TrackColorMapper.legend(points, metric, thresholds, metricPalette)
    }

    Box(Modifier.fillMaxSize()) {
        TrackMap(
            points, events, selectedT,
            onSelect = {
                selectedSiteKey = null
                selectedT = it
            },
            modifier = Modifier.fillMaxSize(),
            resetKey = s.sim?.subId to minutes,
            live = true,
            panWithOneFinger = true,
            topInset = overlayHeight,
            startFollowing = true,
            metric = metric,
            showEvents = showEvents,
            liveSpeedMps = s.locationSpeedMps,
            liveBearing = s.locationBearing,
            liveHasBearing = s.locationHasBearing,
            servingSite = servingSite,
            servingPosition = s.location,
            sites = if (showSites) estimated else emptyList(),
            selectedSiteKey = selectedSiteKey,
            onSelectSite = { key ->
                if (key != null) selectedT = null
                selectedSiteKey = key
            },
            accuracy = s.location?.let { (lat, lon) -> s.locationAccuracyM?.let { Triple(lat, lon, it) } },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .onSizeChanged { overlayHeight = with(density) { it.height.toDp() } },
        ) {
            HeaderCard(s, placeName, servingSiteDistanceM)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MapWindows.forEach { m ->
                        FilterChip(
                            selected = minutes == m,
                            onClick = { minutes = m },
                            label = { Text(stringResource(R.string.signal_minutes, m)) },
                            colors = overlayChipColors(),
                        )
                    }
                }
                FilledTonalIconButton(
                    onClick = { showLayersSheet = true },
                    modifier = Modifier.size(38.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (showSites || metric != TrackMetric.RSRP) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ),
                ) {
                    Icon(Icons.Outlined.Layers, stringResource(R.string.map_layers), Modifier.size(20.dp))
                }
            }
            if (points.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Panel {
                    Text(
                        stringResource(R.string.signal_map_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textDim,
                    )
                }
            }
        }

        if (selectedSite != null) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 22.dp),
            ) {
                SelectedSitePanel(
                    s = selectedSite,
                    distanceMeters = selectedSiteDistanceM,
                    onDismiss = { selectedSiteKey = null },
                )
            }
        } else {
            // Bottom metric legend pill; sits above the bottom-end attribution and opens the metric sheet on tap.
            MapMetricLegendBar(
                metric = metric,
                legend = legend,
                onClick = { showLayersSheet = true },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, end = 12.dp, bottom = 22.dp),
            )
        }
    }

    selectedT?.let { t ->
        if (h.isNotEmpty()) SampleSheet(h, s.events, t, onDismiss = { selectedT = null }, live = true, liveEdgeMs = windowMs / 30)
    }
    if (showLayersSheet) {
        MapLayersSheet(
            metric = metric,
            showSites = showSites,
            estimatedSiteCount = estimated.size,
            showEvents = showEvents,
            onMetric = vm::setMapTrackMetric,
            onShowSites = { on ->
                vm.setMapShowSites(on)
                if (!on && selectedSiteKey != servingSite?.key) selectedSiteKey = null
            },
            onShowEvents = vm::setMapShowEvents,
            onDismiss = { showLayersSheet = false },
        )
    }
}

/** Chips float on the map, so they need a filled ground to stay readable over any tile colour. */
@Composable
private fun overlayChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)

@StringRes
internal fun metricLabelRes(metric: TrackMetric): Int = when (metric) {
    TrackMetric.RSRP -> R.string.map_metric_rsrp
    TrackMetric.SINR -> R.string.map_metric_sinr
    TrackMetric.RSRQ -> R.string.map_metric_rsrq
    TrackMetric.RTT -> R.string.map_metric_rtt
    TrackMetric.THROUGHPUT -> R.string.map_metric_throughput
    TrackMetric.BAND -> R.string.map_metric_band
    TrackMetric.PCI -> R.string.map_metric_pci
}

@StringRes
internal fun metricShortLabelRes(metric: TrackMetric): Int = when (metric) {
    TrackMetric.THROUGHPUT -> R.string.map_metric_throughput_short
    else -> metricLabelRes(metric)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MapMetricLegendBar(
    metric: TrackMetric,
    legend: TrackLegend,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
        tonalElevation = 2.dp,
    ) {
        FlowRow(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(metricShortLabelRes(metric)),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = Palette.text,
            )
            if (legend.items.isEmpty()) {
                Text(
                    stringResource(R.string.map_legend_no_data),
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.textDim,
                )
            } else {
                legend.items.forEach { item ->
                    Legend(Color(item.colorArgb), item.label)
                }
                if (legend.overflowCount > 0) {
                    Text(
                        stringResource(R.string.map_legend_more, legend.overflowCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.textDim,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MapLayersSheet(
    metric: TrackMetric,
    showSites: Boolean,
    estimatedSiteCount: Int,
    showEvents: Boolean,
    onMetric: (TrackMetric) -> Unit,
    onShowSites: (Boolean) -> Unit,
    onShowEvents: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                stringResource(R.string.map_layers),
                style = MaterialTheme.typography.titleLarge,
                color = Palette.text,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.map_track_metric),
                style = MaterialTheme.typography.labelMedium,
                color = Palette.textDim,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TrackMetric.entries.forEach { m ->
                    FilterChip(
                        selected = metric == m,
                        onClick = { onMetric(m) },
                        label = { Text(stringResource(metricLabelRes(m))) },
                    )
                }
            }
            val hintRes = when {
                metric.isCategorical -> R.string.map_metric_categorical_hint
                metric == TrackMetric.THROUGHPUT -> R.string.map_metric_throughput_hint
                else -> null
            }
            hintRes?.let {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = Palette.outline)
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.map_layers_section),
                style = MaterialTheme.typography.labelMedium,
                color = Palette.textDim,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onShowSites(!showSites) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.map_layer_sites),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Palette.text,
                    )
                    Text(
                        if (estimatedSiteCount > 0) stringResource(R.string.map_layer_sites_summary, estimatedSiteCount)
                        else stringResource(R.string.map_layer_sites_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textDim,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = showSites, onCheckedChange = onShowSites)
            }
            if (showSites && estimatedSiteCount > 0) {
                FlowRow(
                    modifier = Modifier.padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Legend(Palette.nr, "5G NR")
                    Legend(Palette.lte, "LTE")
                    Legend(Palette.wcdma, "WCDMA")
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onShowEvents(!showEvents) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.map_layer_events),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Palette.text,
                    )
                    Text(
                        stringResource(R.string.map_layer_events_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textDim,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = showEvents, onCheckedChange = onShowEvents)
            }
        }
    }
}

@Composable
private fun HeaderCard(s: Snapshot, placeName: String?, servingSiteDistanceM: Double?) {
    val c = s.serving
    Panel(padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                placeName?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    s.location?.let { (lat, lon) -> String.format(Locale.US, "%.6f°, %.6f°", lat, lon) } ?: "—",
                    fontFamily = Mono,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                )
            }
            Spacer(Modifier.width(12.dp))
            val rsrp = c?.rsrp
            Text(
                rsrp?.toString() ?: "—",
                fontFamily = Mono,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineMedium,
                color = Palette.rsrp(rsrp),
            )
            Text(" dBm", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        }
        val fix = listOfNotNull(
            s.locationAltitudeM?.let { stringResource(R.string.map_altitude) to String.format(Locale.US, "%.0f m", it) },
            s.locationSpeedMps?.let { stringResource(R.string.map_speed) to String.format(Locale.US, "%.0f km/h", it * 3.6f) },
            s.locationAccuracyM?.let { stringResource(R.string.map_accuracy) to String.format(Locale.US, "±%.0f m", it) },
            servingSiteDistanceM?.let { stringResource(R.string.map_site_distance) to SiteMapGeoJson.formatDistance(it) },
        )
        if (fix.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                fix.forEach { (label, value) ->
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                        Text(value, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, color = Palette.text)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            listOfNotNull(
                s.network.operatorName.takeIf { it != "—" },
                c?.let { it.rat.name.replace("NR", "5G NR") },
                c?.bandLabel?.takeIf { it != "—" },
                c?.pci?.let { "PCI $it" },
            ).joinToString(" · ").ifEmpty { "—" },
            style = MaterialTheme.typography.bodySmall,
            color = Palette.textDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
