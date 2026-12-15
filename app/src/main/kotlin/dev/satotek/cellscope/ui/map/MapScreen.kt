package dev.satotek.cellscope.ui.map

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.HexBins
import dev.satotek.cellscope.data.map.MapShareCaption
import dev.satotek.cellscope.data.map.MapShareRenderer
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.map.TrackColorMapper
import dev.satotek.cellscope.data.map.TrackDownsampler
import dev.satotek.cellscope.data.map.TrackLegend
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.map.TrackMetricPalette
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.replay.Track
import dev.satotek.cellscope.data.storage.LastFix
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.storage.TrackRangeResult
import dev.satotek.cellscope.data.telephony.Carrier
import dev.satotek.cellscope.data.telephony.Carriers
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.components.Legend
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.SelectedSitePanel
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.TrackMap
import dev.satotek.cellscope.ui.components.TrackMapController
import dev.satotek.cellscope.ui.components.durationText
import dev.satotek.cellscope.ui.components.noServiceLabel
import dev.satotek.cellscope.ui.components.shareFiles
import dev.satotek.cellscope.ui.components.tickingState
import dev.satotek.cellscope.ui.signal.SampleSheet
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Short live windows backed by in-memory history. */
private val MapWindows = listOf(5, 15, 60)

private const val PERIOD_MIN = "min"
private const val PERIOD_TODAY = "today"
private const val PERIOD_SESSION = "session"

/**
 * The map as a screen of its own: the whole tab is the map, so one finger pans and pinches zoom
 * without fighting a scrolling page. What is being measured and where sits in a card on top.
 */
@Composable
fun MapScreen(vm: MainViewModel, s: Snapshot, history: HistoryWindow = HistoryWindow.EMPTY) {
    var periodKind by rememberSaveable { mutableStateOf(PERIOD_MIN) }
    var minutes by rememberSaveable { mutableIntStateOf(MapWindows.last()) }
    var pickedSessionId by rememberSaveable { mutableLongStateOf(-1L) }
    var pickedSessionName by rememberSaveable { mutableStateOf("") }

    var selectedT by remember { mutableStateOf<Long?>(null) }
    var selectedSiteKey by remember { mutableStateOf<String?>(null) }
    var showLayersSheet by rememberSaveable { mutableStateOf(false) }
    var showSessionSheet by rememberSaveable { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var overlayHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val context = LocalContext.current
    // The platform's last fix from any app; read once, since it only sets where an empty map opens.
    val lastKnown = remember { lastKnownLocation(context) }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val mapController = remember { TrackMapController() }

    val metric by vm.mapTrackMetric.collectAsStateWithLifecycle()
    val showSites by vm.mapShowSites.collectAsStateWithLifecycle()
    val showEvents by vm.mapShowEvents.collectAsStateWithLifecycle()
    val hexMode by vm.mapHexes.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val stackedPanels by vm.stackedPanels.collectAsStateWithLifecycle()

    // Database-backed range state for "Today" and picked sessions.
    var dbRange by remember { mutableStateOf<TrackRangeResult?>(null) }
    var loadedSession by remember { mutableStateOf<SessionRecord?>(null) }
    var loadingRange by remember { mutableStateOf(false) }

    LaunchedEffect(periodKind, pickedSessionId, s.sim?.subId) {
        when (periodKind) {
            PERIOD_TODAY -> {
                loadingRange = true
                loadedSession = null
                val now = System.currentTimeMillis()
                val from = TrackDownsampler.startOfDayMs(now)
                dbRange = runCatching { vm.loadTrackRange(from, now, s.sim?.subId) }.getOrNull()
                loadingRange = false
            }

            PERIOD_SESSION -> {
                if (pickedSessionId <= 0L) {
                    dbRange = null
                    loadedSession = null
                    loadingRange = false
                } else {
                    loadingRange = true
                    val res = runCatching { vm.loadSessionTrack(pickedSessionId) }.getOrNull()
                    loadedSession = res?.first
                    dbRange = res?.second
                    loadingRange = false
                }
            }

            else -> {
                dbRange = null
                loadedSession = null
                loadingRange = false
            }
        }
    }

    val h = history.samples
    val events = history.events
    val windowMs = minutes * 60_000L
    val latest = h.lastOrNull()?.t ?: 0L
    val liveVis = remember(history, windowMs, periodKind) {
        if (periodKind == PERIOD_MIN) h.filter { it.t >= latest - windowMs } else emptyList()
    }
    val liveEvents = remember(history, liveVis, periodKind) {
        if (periodKind == PERIOD_MIN) events.filter { it.t >= (liveVis.firstOrNull()?.t ?: 0L) } else emptyList()
    }

    // For Today, append newly arrived in-memory fixes after the initial DB query so the track stays live
    // without re-querying SQLite on every tick.
    val todayTailSamples = remember(history, dbRange, periodKind) {
        if (periodKind != PERIOD_TODAY) return@remember emptyList()
        val cutoff = dbRange?.samples?.lastOrNull()?.t ?: TrackDownsampler.startOfDayMs(System.currentTimeMillis())
        h.filter { it.t > cutoff && it.lat?.isFinite() == true && it.lon?.isFinite() == true }
    }
    val todayTailEvents = remember(history, dbRange, periodKind) {
        if (periodKind != PERIOD_TODAY) return@remember emptyList()
        val cutoff = dbRange?.samples?.lastOrNull()?.t ?: TrackDownsampler.startOfDayMs(System.currentTimeMillis())
        events.filter { it.t > cutoff }
    }

    val activeSamples = remember(periodKind, liveVis, dbRange, todayTailSamples) {
        when (periodKind) {
            PERIOD_MIN -> liveVis
            PERIOD_TODAY -> dbRange?.samples.orEmpty() + todayTailSamples
            PERIOD_SESSION -> dbRange?.samples.orEmpty()
            else -> liveVis
        }
    }
    val activeEvents = remember(periodKind, liveEvents, dbRange, todayTailEvents) {
        when (periodKind) {
            PERIOD_MIN -> liveEvents
            PERIOD_TODAY -> dbRange?.events.orEmpty() + todayTailEvents
            PERIOD_SESSION -> dbRange?.events.orEmpty()
            else -> liveEvents
        }
    }
    val points = remember(periodKind, liveVis, dbRange, todayTailSamples) {
        when (periodKind) {
            PERIOD_MIN -> Track.points(liveVis)
            PERIOD_TODAY -> dbRange?.points.orEmpty() + Track.points(todayTailSamples)
            PERIOD_SESSION -> dbRange?.points.orEmpty()
            else -> Track.points(liveVis)
        }
    }

    val isLiveRange = when (periodKind) {
        PERIOD_MIN, PERIOD_TODAY -> true
        PERIOD_SESSION -> loadedSession?.active == true
        else -> true
    }
    val startFollowing = periodKind == PERIOD_MIN

    val visited by vm.visitedCells.collectAsStateWithLifecycle()
    val rawSites by vm.visitedSites.collectAsStateWithLifecycle()
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()
    val placeName by vm.placeName.collectAsStateWithLifecycle()
    // Stopping on ON_STOP as well as on leaving the tab: a backgrounded map is not being looked at.
    LifecycleStartEffect(vm) {
        vm.setMapVisible(true)
        onStopOrDispose { vm.setMapVisible(false) }
    }
    // Android forgets its last GPS fix on reboot, and indoors none may come for a while; the
    // newest fix recorded with a sample still says where the phone last was, and when.
    val lastFix by produceState<LastFix?>(null, s.location == null) {
        value = if (s.location == null) vm.latestFix() else null
    }
    // Only while this screen is composed, so the geocoder is never asked in the background.
    LaunchedEffect(s.location, lastFix) {
        (s.location ?: lastFix?.let { it.lat to it.lon })?.let { (lat, lon) -> vm.resolvePlace(lat, lon) }
    }
    val estimated = remember(visited, rawSites, gnbBits) {
        SiteSummaries.build(visited, rawSites, gnbBits).filter { it.estimate != null }
    }
    val hiddenCarriers by vm.mapHiddenCarriers.collectAsStateWithLifecycle()
    val hiddenSiteRats by vm.mapHiddenSiteRats.collectAsStateWithLifecycle()
    val appContext = LocalContext.current.applicationContext
    // The carrier table is a 70 KB asset; parse it off the main thread before the first lookup.
    val carriersReady by produceState(Carriers.isLoaded) {
        if (!value) {
            withContext(Dispatchers.IO) { Carriers.of(appContext, "") }
            value = true
        }
    }
    val carrierOf: (String) -> Carrier = remember(appContext) { { plmn -> Carriers.named(appContext, plmn) } }
    val carrierCountries = remember(estimated, carriersReady, carrierOf) {
        if (carriersReady) SiteFilter.countries(estimated, SiteSummary::plmn, carrierOf) else emptyList()
    }
    val siteRats = remember(estimated) { estimated.groupingBy { it.rat }.eachCount() }
    val shownSites = remember(estimated, carriersReady, carrierOf, hiddenCarriers, hiddenSiteRats) {
        if (!carriersReady) {
            // Until carriers can be told apart, hide every site rather than flash hidden ones.
            if (hiddenCarriers.isEmpty()) estimated.filter { it.rat !in hiddenSiteRats } else emptyList()
        } else {
            SiteFilter.apply(estimated, SiteSummary::plmn, SiteSummary::rat, carrierOf, hiddenCarriers, hiddenSiteRats)
        }
    }
    val servingSite = remember(s.serving, estimated) {
        SiteMapGeoJson.findServingSite(s.serving, estimated)
    }
    // CA carriers are connected too; their sites get a fainter link of their own.
    val secondarySites = remember(s.secondaries, s.guessedSecondaries, visited, estimated, servingSite, gnbBits) {
        SiteMapGeoJson.findSecondarySites(s.secondaries, s.guessedSecondaries, visited, estimated, servingSite, gnbBits)
    }
    val servingSiteDistanceM = remember(s.location, servingSite) {
        val (lat, lon) = s.location ?: return@remember null
        val est = servingSite?.estimate ?: return@remember null
        SiteLocationEstimator.distanceMeters(lat, lon, est.lat, est.lon)
    }
    // Resolved from what the map actually draws, so a site the filter or the layer switch hides
    // also takes its panel away instead of describing a marker that is no longer there.
    val visibleSites = remember(showSites, shownSites, isLiveRange, servingSite, secondarySites) {
        SiteMapGeoJson.mergeVisibleSites(
            if (showSites) shownSites else emptyList(),
            if (isLiveRange) servingSite else null,
            if (isLiveRange) secondarySites else emptyList(),
        )
    }
    val selectedSite = remember(visibleSites, selectedSiteKey) {
        selectedSiteKey?.let { key -> visibleSites.firstOrNull { it.key == key } }
    }
    val selectedSiteDistanceM = remember(s.location, selectedSite) {
        val (lat, lon) = s.location ?: return@remember null
        val est = selectedSite?.estimate ?: return@remember null
        SiteLocationEstimator.distanceMeters(lat, lon, est.lat, est.lon)
    }

    val thresholds = LocalSignalThresholds.current
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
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

    // Coverage hexagons: the filter and the time cursor narrow the points, the cell size follows the
    // whole range so cells keep their place while the cursor plays through it.
    var hexBand by rememberSaveable(mapResetKeyBase(periodKind, pickedSessionId)) { mutableStateOf<String?>(null) }
    var hexUntil by rememberSaveable(mapResetKeyBase(periodKind, pickedSessionId)) { mutableFloatStateOf(1f) }
    val hexBands = remember(points, hexMode) { if (hexMode) HexBins.bands(points) else emptyList() }
    val hexSize = remember(points, hexMode) { if (hexMode) HexBins.autoSize(points) else 0.0 }
    val hexSpan = remember(points) { if (points.isEmpty()) null else points.minOf { it.t }..points.maxOf { it.t } }
    val hexCutoff = hexSpan?.let { it.first + ((it.last - it.first) * hexUntil).toLong() }
    val hexPoints = remember(points, hexMode, hexBand, hexCutoff) {
        if (!hexMode) emptyList() else points.filter { (hexBand == null || it.band == hexBand) && (hexCutoff == null || it.t <= hexCutoff) }
    }
    val hexGeo = remember(hexPoints, hexSize, metric, thresholds, metricPalette, hexMode) {
        if (hexMode) HexBins.geoJson(HexBins.bin(hexPoints, hexSize), metric, thresholds, metricPalette) else null
    }

    val mapResetKey = remember(s.sim?.subId, periodKind, minutes, pickedSessionId) {
        Triple(s.sim?.subId, periodKind, if (periodKind == PERIOD_MIN) minutes.toLong() else pickedSessionId)
    }

    val shareMap = {
        if (!sharing) {
            sharing = true
            val nowMs = System.currentTimeMillis()
            val placeLabel = placeName?.takeIf { it.isNotBlank() }
                ?: s.location?.let { (lat, lon) -> String.format(Locale.US, "%.5f°, %.5f°", lat, lon) }
                ?: resources.getString(R.string.app_name)
            val periodLabel = when (periodKind) {
                PERIOD_MIN -> if (minutes == 60) resources.getString(R.string.map_period_1h) else resources.getString(R.string.signal_minutes, minutes)
                PERIOD_TODAY -> resources.getString(R.string.map_period_today)
                PERIOD_SESSION -> pickedSessionName.ifBlank { resources.getString(R.string.map_period_session) }
                else -> ""
            }
            val caption = MapShareCaption(
                place = placeLabel,
                period = periodLabel,
                timestampLabel = MapShareRenderer.formatTimestamp(nowMs),
                metricLabel = resources.getString(metricShortLabelRes(metric)),
                legendItems = legend.items,
                overflowLabel = legend.overflowCount.takeIf { it > 0 }?.let { resources.getString(R.string.map_legend_more, it) },
                attribution = resources.getString(R.string.map_attribution),
                surfaceColor = scheme.surfaceContainerHigh.toArgb(),
                dividerColor = scheme.outlineVariant.toArgb(),
                textColor = scheme.onSurface.toArgb(),
                dimTextColor = scheme.onSurfaceVariant.toArgb(),
            )
            mapController.captureSnapshot { rawBitmap ->
                if (rawBitmap == null) {
                    sharing = false
                    Toast.makeText(context, resources.getString(R.string.map_share_failed), Toast.LENGTH_SHORT).show()
                } else {
                    scope.launch {
                        val file = runCatching {
                            withContext(Dispatchers.IO) {
                                MapShareRenderer.writeSharePng(context.cacheDir, rawBitmap, caption, nowMs)
                            }
                        }.getOrNull()
                        sharing = false
                        if (file != null) {
                            shareFiles(context, listOf(file), "image/png")
                        } else {
                            Toast.makeText(context, resources.getString(R.string.map_share_failed), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        TrackMap(
            points, activeEvents, selectedT,
            onSelect = {
                selectedSiteKey = null
                selectedT = it
            },
            modifier = Modifier.fillMaxSize(),
            resetKey = mapResetKey,
            live = isLiveRange,
            panWithOneFinger = true,
            topInset = overlayHeight,
            startFollowing = startFollowing,
            fallbackCenter = s.location ?: lastKnown,
            metric = metric,
            showEvents = showEvents,
            liveSpeedMps = if (isLiveRange) s.locationSpeedMps else null,
            liveBearing = if (isLiveRange) s.locationBearing else null,
            liveHasBearing = isLiveRange && s.locationHasBearing,
            servingSite = if (isLiveRange) servingSite else null,
            servingPosition = if (isLiveRange) s.location else null,
            secondarySites = if (isLiveRange) secondarySites else emptyList(),
            sites = if (showSites) shownSites else emptyList(),
            selectedSiteKey = selectedSiteKey,
            onSelectSite = { key ->
                if (key != null) selectedT = null
                selectedSiteKey = key
            },
            controller = mapController,
            hexes = hexGeo,
            actions = {
                MapOverlayTheme {
                    FilledTonalIconButton(
                        onClick = { showLayersSheet = true },
                        modifier = Modifier.mapOverlayShadow(CircleShape).size(36.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (showSites || hexMode || metric != TrackMetric.RSRP) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        ),
                    ) {
                        Icon(Icons.Outlined.Layers, stringResource(R.string.map_layers), Modifier.size(20.dp))
                    }
                    FilledTonalIconButton(
                        onClick = shareMap,
                        enabled = !sharing,
                        modifier = Modifier.mapOverlayShadow(CircleShape).size(36.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    ) {
                        Icon(Icons.Outlined.Share, stringResource(R.string.map_share), Modifier.size(19.dp))
                    }
                }
            },
            accuracy = if (isLiveRange) s.location?.let { (lat, lon) -> s.locationAccuracyM?.let { Triple(lat, lon, it) } } else null,
        )
        MapOverlayTheme {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .onSizeChanged { overlayHeight = with(density) { it.height.toDp() } },
            ) {
                HeaderCard(s, placeName, servingSiteDistanceM, lastFix)
                Spacer(Modifier.height(8.dp))
                // The period chips get the full width; the map's own actions live in the right-hand stack.
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MapWindows.forEach { m ->
                        val label = if (m == 60) {
                            stringResource(R.string.map_period_1h)
                        } else {
                            stringResource(R.string.signal_minutes, m)
                        }
                        FilterChip(
                            selected = periodKind == PERIOD_MIN && minutes == m,
                            onClick = {
                                periodKind = PERIOD_MIN
                                minutes = m
                                selectedT = null
                            },
                            label = { Text(label) },
                            colors = overlayChipColors(),
                            elevation = overlayChipElevation(),
                        )
                    }
                    FilterChip(
                        selected = periodKind == PERIOD_TODAY,
                        onClick = {
                            periodKind = PERIOD_TODAY
                            selectedT = null
                        },
                        label = { Text(stringResource(R.string.map_period_today)) },
                        colors = overlayChipColors(),
                        elevation = overlayChipElevation(),
                    )
                    val sessionChipLabel = if (periodKind == PERIOD_SESSION && pickedSessionName.isNotBlank()) {
                        pickedSessionName
                    } else {
                        stringResource(R.string.map_period_session)
                    }
                    FilterChip(
                        selected = periodKind == PERIOD_SESSION,
                        onClick = { showSessionSheet = true },
                        leadingIcon = { Icon(Icons.Outlined.History, null, Modifier.size(16.dp)) },
                        label = { Text(sessionChipLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = overlayChipColors(),
                        elevation = overlayChipElevation(),
                    )
                }
                if (loadingRange) {
                    Spacer(Modifier.height(8.dp))
                    Panel {
                        Text(
                            stringResource(R.string.map_range_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                        )
                    }
                } else if (points.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Panel {
                        Text(
                            stringResource(
                                if (periodKind == PERIOD_MIN) R.string.signal_map_empty else R.string.map_range_empty,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                        )
                    }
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
                MapOverlayTheme {
                    SelectedSitePanel(
                        s = selectedSite,
                        distanceMeters = selectedSiteDistanceM,
                        onDismiss = { selectedSiteKey = null },
                    )
                }
            }
        } else {
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, end = 12.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hexMode && hexSpan != null) {
                    MapOverlayTheme {
                        HexControls(
                            bands = hexBands,
                            band = hexBand,
                            onBand = { hexBand = it },
                            span = hexSpan,
                            until = hexUntil,
                            onUntil = { hexUntil = it },
                            sizeM = hexSize,
                            cells = hexGeo?.features()?.size ?: 0,
                        )
                    }
                }
                // Bottom metric legend pill; sits above the bottom-end attribution and opens the metric sheet on tap.
                MapOverlayTheme {
                    MapMetricLegendBar(
                        metric = metric,
                        legend = legend,
                        onClick = { showLayersSheet = true },
                    )
                }
            }
        }
    }

    selectedT?.let { t ->
        if (activeSamples.isNotEmpty()) {
            SampleSheet(
                samples = activeSamples,
                events = activeEvents,
                initialT = t,
                onDismiss = { selectedT = null },
                panels = stackedPanels,
                onPanelsChange = vm::setStackedPanels,
                live = isLiveRange && periodKind == PERIOD_MIN,
                liveEdgeMs = if (periodKind == PERIOD_MIN) windowMs / 30 else 0L,
                pinned = periodKind != PERIOD_MIN,
            )
        }
    }
    if (showLayersSheet) {
        MapLayersSheet(
            metric = metric,
            showSites = showSites,
            estimatedSiteCount = estimated.size,
            carrierCountries = carrierCountries,
            hiddenCarriers = hiddenCarriers,
            onHiddenCarriers = vm::setMapHiddenCarriers,
            siteRats = siteRats,
            hiddenSiteRats = hiddenSiteRats,
            onHiddenSiteRats = vm::setMapHiddenSiteRats,
            showEvents = showEvents,
            hexMode = hexMode,
            onHexMode = vm::setMapHexes,
            onMetric = vm::setMapTrackMetric,
            onShowSites = { on ->
                vm.setMapShowSites(on)
                if (!on && selectedSiteKey != servingSite?.key) selectedSiteKey = null
            },
            onShowEvents = vm::setMapShowEvents,
            onDismiss = { showLayersSheet = false },
        )
    }
    if (showSessionSheet) {
        MapSessionPickerSheet(
            sessions = sessions,
            selectedId = if (periodKind == PERIOD_SESSION) pickedSessionId else null,
            onRefresh = vm::refreshSessions,
            onPick = { session ->
                pickedSessionId = session.id
                pickedSessionName = session.name
                periodKind = PERIOD_SESSION
                selectedT = null
                showSessionSheet = false
            },
            onDismiss = { showSessionSheet = false },
        )
    }
}

/** Chips float on the map, so they need a filled ground to stay readable over any tile colour. */
@Composable
private fun overlayChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)

/** Lifts a chip off the map in light theme, where its ground alone does not set it apart. */
@Composable
private fun overlayChipElevation() = FilterChipDefaults.filterChipElevation(elevation = if (mapIsLight()) 3.dp else 0.dp)

@Composable
private fun mapIsLight() = MaterialTheme.colorScheme.background.luminance() >= 0.5f

/**
 * Everything drawn over the map. The light map is painted from the same pale surface containers
 * the cards use, so cards over it lost their edges; in light theme they become white instead. Dark
 * keeps its tonal surfaces, which already stand off the dark tiles.
 */
@Composable
private fun MapOverlayTheme(content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    if (!mapIsLight()) return content()
    val white = cs.surfaceContainerLowest
    MaterialTheme(colorScheme = cs.copy(surfaceContainer = white, surfaceContainerHigh = white), content = content)
}

/** A soft shadow under a card on the light map, the other half of what sets it apart. */
@Composable
private fun Modifier.mapOverlayShadow(shape: Shape): Modifier = if (mapIsLight()) shadow(4.dp, shape, clip = false) else this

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
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (mapIsLight()) 1f else 0.90f),
        tonalElevation = 2.dp,
        shadowElevation = if (mapIsLight()) 3.dp else 0.dp,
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
    carrierCountries: List<CarrierCountry>,
    hiddenCarriers: Set<String>,
    onHiddenCarriers: (Set<String>) -> Unit,
    siteRats: Map<String, Int>,
    hiddenSiteRats: Set<String>,
    onHiddenSiteRats: (Set<String>) -> Unit,
    showEvents: Boolean,
    hexMode: Boolean,
    onHexMode: (Boolean) -> Unit,
    onMetric: (TrackMetric) -> Unit,
    onShowSites: (Boolean) -> Unit,
    onShowEvents: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                // Grows with every country and carrier met; keep the switches below reachable.
                .verticalScroll(rememberScrollState())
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
                stringResource(R.string.map_view),
                style = MaterialTheme.typography.labelMedium,
                color = Palette.textDim,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !hexMode, onClick = { onHexMode(false) }, label = { Text(stringResource(R.string.map_view_line)) })
                FilterChip(selected = hexMode, onClick = { onHexMode(true) }, label = { Text(stringResource(R.string.map_view_hex)) })
            }
            if (hexMode) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.map_view_hex_hint), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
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
                        if (estimatedSiteCount > 0) {
                            pluralStringResource(R.plurals.map_layer_sites_summary, estimatedSiteCount, estimatedSiteCount)
                        } else {
                            stringResource(R.string.map_layer_sites_empty)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textDim,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = showSites, onCheckedChange = onShowSites)
            }
            if (showSites && estimatedSiteCount > 0) {
                SiteFilterSection(
                    countries = carrierCountries,
                    hiddenCarriers = hiddenCarriers,
                    onHiddenCarriers = onHiddenCarriers,
                    rats = siteRats,
                    hiddenRats = hiddenSiteRats,
                    onHiddenRats = onHiddenSiteRats,
                )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapSessionPickerSheet(
    sessions: List<SessionRecord>,
    selectedId: Long?,
    onRefresh: () -> Unit,
    onPick: (SessionRecord) -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) { onRefresh() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                stringResource(R.string.map_pick_session),
                style = MaterialTheme.typography.titleLarge,
                color = Palette.text,
            )
            Spacer(Modifier.height(12.dp))
            if (sessions.isEmpty()) {
                Text(
                    stringResource(R.string.map_sessions_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.textDim,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(sessions, key = { it.id }) { session ->
                        val picked = session.id == selectedId
                        val kindLabel = when {
                            session.active -> stringResource(R.string.csv_recording)
                            session.kind == SessionKind.SAVED -> stringResource(R.string.session_kind_saved)
                            session.kind == SessionKind.AUTO -> stringResource(R.string.session_kind_auto)
                            else -> null
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onPick(session) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (picked) MaterialTheme.colorScheme.secondaryContainer else Palette.surface,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            session.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = Palette.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        kindLabel?.let {
                                            Tag(it, if (session.active) Palette.poor else Palette.accent)
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${durationText(session.durationMs())} · ${pluralStringResource(R.plurals.session_samples_count, session.sampleCount, session.sampleCount)}",
                                        fontFamily = Numeric,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Palette.textDim,
                                    )
                                }
                                if (picked) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.Outlined.Check, null, tint = Palette.accent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderCard(s: Snapshot, placeName: String?, servingSiteDistanceM: Double?, lastFix: LastFix?) {
    val c = s.serving
    val cellLine = listOfNotNull(
        s.network.operatorName.takeIf { it != "—" },
        c?.let { it.rat.name.replace("NR", "5G NR") },
        c?.bandLabel?.takeIf { it != "—" },
        c?.pci?.let { "PCI $it" },
    ).joinToString(" · ")
    val noServiceDetail = s.network.noService?.takeIf { c == null }?.let { noServiceLabel(it, compact = false) }
    val detail = noServiceDetail ?: cellLine.ifEmpty { null }
    // Without a fix or a place name the left of the card was blank beside the reading; the cell
    // line moves up into that space instead of sitting alone underneath.
    val stale = lastFix?.takeIf { s.location == null }
    val detailOnTop = placeName == null && s.location == null && stale == null
    Panel(modifier = Modifier.mapOverlayShadow(MaterialTheme.shapes.extraLarge), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (detailOnTop) {
                    detail?.let {
                        Text(it, style = MaterialTheme.typography.titleSmall, color = Palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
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
                // The panel under this card already says a fix is pending, so a dash here only
                // left an empty-looking card.
                s.location?.let { (lat, lon) ->
                    Text(
                        String.format(Locale.US, "%.6f°, %.6f°", lat, lon),
                        fontFamily = Numeric,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textDim,
                    )
                }
                stale?.let { fix ->
                    // The age is what keeps an old position from reading as the current one.
                    val age by tickingState(fix.t, nextDelayMs = { 60_000L }) { System.currentTimeMillis() - fix.t }
                    Text(
                        stringResource(R.string.map_last_fix, durationText(age)),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.fair,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            val rsrp = c?.rsrp
            val noService = s.network.noService
            when {
                rsrp != null -> {
                    Text(
                        rsrp.toString(),
                        fontFamily = Numeric,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.headlineMedium,
                        color = Palette.rsrp(rsrp),
                    )
                    Text(" dBm", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                }

                // Out of service is the answer, not missing data, so say it where the reading goes.
                c == null && noService != null -> Text(
                    noServiceLabel(noService, compact = true),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.poor,
                )

                else -> Text(
                    stringResource(R.string.cell_pending_short),
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.textDim,
                )
            }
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
                        Text(value, fontFamily = Numeric, style = MaterialTheme.typography.titleSmall, color = Palette.text)
                    }
                }
            }
        }
        detail?.takeUnless { detailOnTop }?.let { line ->
            Spacer(Modifier.height(8.dp))
            Text(
                line,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@SuppressLint("MissingPermission")
private fun lastKnownLocation(context: Context): Pair<Double, Double>? {
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    return runCatching {
        lm.getProviders(true)
            .mapNotNull { lm.getLastKnownLocation(it) }
            .maxByOrNull { it.time }
            ?.let { it.latitude to it.longitude }
    }.getOrNull()
}

/** Saved per range, so a band picked for one session does not carry over to another. */
private fun mapResetKeyBase(periodKind: String, sessionId: Long?): String = "$periodKind:$sessionId"

/**
 * Narrows the coverage hexagons: a band filter, and a time cursor that shows only what had been
 * measured by then. Play runs the cursor from the start, so the map fills in the order it was walked.
 */
@Composable
private fun HexControls(
    bands: List<String>,
    band: String?,
    onBand: (String?) -> Unit,
    span: LongRange,
    until: Float,
    onUntil: (Float) -> Unit,
    sizeM: Double,
    cells: Int,
) {
    var playing by remember { mutableStateOf(false) }
    val latestUntil = rememberUpdatedState(until)
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var f = if (latestUntil.value >= 1f) 0f else latestUntil.value
        while (f < 1f) {
            onUntil(f)
            delay(HEX_PLAY_FRAME_MS)
            f += HEX_PLAY_FRAME_MS.toFloat() / HEX_PLAY_MS
        }
        onUntil(1f)
        playing = false
    }
    val locale = LocalLocale.current.platformLocale
    val sameDay = span.last - span.first < 24 * 60 * 60_000L
    val fmt = remember(locale, sameDay) { SimpleDateFormat(if (sameDay) "HH:mm" else "M/d HH:mm", locale) }
    val cutoff = span.first + ((span.last - span.first) * until).toLong()
    Surface(shape = RoundedCornerShape(20.dp), color = Palette.surface.copy(alpha = 0.94f), shadowElevation = 2.dp) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (bands.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = band == null, onClick = { onBand(null) }, label = { Text(stringResource(R.string.map_hex_all_bands)) })
                    bands.forEach { b -> FilterChip(selected = band == b, onClick = { onBand(if (band == b) null else b) }, label = { Text(b) }) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { playing = !playing }) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(if (playing) R.string.map_hex_pause else R.string.map_hex_play),
                    )
                }
                Slider(
                    value = until,
                    onValueChange = {
                        playing = false
                        onUntil(it)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                stringResource(R.string.map_hex_status, fmt.format(Date(cutoff)), SiteMapGeoJson.formatDistance(sizeM), cells),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = Numeric,
                color = Palette.textDim,
            )
        }
    }
}

private const val HEX_PLAY_MS = 8_000L
private const val HEX_PLAY_FRAME_MS = 80L

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SiteFilterSection(
    countries: List<CarrierCountry>,
    hiddenCarriers: Set<String>,
    onHiddenCarriers: (Set<String>) -> Unit,
    rats: Map<String, Int>,
    hiddenRats: Set<String>,
    onHiddenRats: (Set<String>) -> Unit,
) {
    Column(Modifier.padding(start = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (countries.isNotEmpty()) {
            Text(stringResource(R.string.map_site_carriers), style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
            if (countries.size > 1) {
                Text(stringResource(R.string.map_site_carriers_hint), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            countries.forEach { country ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier
                            .padding(top = 4.dp)
                            .size(40.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                onClickLabel = stringResource(R.string.map_site_country_toggle),
                                onClick = { onHiddenCarriers(SiteFilter.toggleCountry(hiddenCarriers, country)) },
                                onLongClickLabel = stringResource(R.string.map_site_country_only),
                                onLongClick = { onHiddenCarriers(SiteFilter.onlyCountry(countries, country)) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(Carrier.flagOf(country.iso).ifEmpty { "\uD83C\uDF10" }, fontSize = 22.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    FlowRow(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        country.carriers.forEach { (carrier, count) ->
                            FilterChip(
                                selected = carrier.key !in hiddenCarriers,
                                onClick = { onHiddenCarriers(SiteFilter.toggle(hiddenCarriers, carrier.key)) },
                                label = { Text("${carrier.name}  $count") },
                            )
                        }
                    }
                }
            }
        }
        if (rats.isNotEmpty()) {
            Text(stringResource(R.string.map_site_rats), style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Newest first, matching the order of the RAT colours elsewhere in the app.
                rats.entries.sortedBy { RAT_ORDER.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }.forEach { (rat, count) ->
                    FilterChip(
                        selected = rat !in hiddenRats,
                        onClick = { onHiddenRats(SiteFilter.toggle(hiddenRats, rat)) },
                        leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(ratColor(rat))) },
                        label = { Text("${ratLabel(rat)}  $count") },
                    )
                }
            }
        }
    }
}

private val RAT_ORDER = listOf("NR", "LTE", "WCDMA", "GSM")

private fun ratLabel(rat: String): String = when (rat) {
    "NR" -> "5G NR"
    "LTE" -> "4G LTE"
    "WCDMA" -> "3G WCDMA"
    "GSM" -> "2G GSM"
    else -> rat
}

@Composable
private fun ratColor(rat: String): Color = when (rat) {
    "NR" -> Palette.nr
    "LTE" -> Palette.lte
    "WCDMA" -> Palette.wcdma
    else -> Palette.textDim
}
