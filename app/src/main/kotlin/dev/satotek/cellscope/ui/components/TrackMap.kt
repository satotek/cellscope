package dev.satotek.cellscope.ui.components

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.MapLibreInit
import dev.satotek.cellscope.data.map.MapPalette
import dev.satotek.cellscope.data.map.MapStyle
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.map.TrackGeoJson
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.map.TrackMetricPalette
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.replay.TrackPoint
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.theme.LocalSignalThresholds
import dev.satotek.cellscope.ui.theme.Palette
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.hypot
import android.graphics.Color as AndroidColor

private const val SRC_TRACK = "cellscope-track-src"
private const val SRC_HEX = "cellscope-hex-src"
private const val SRC_EVENTS = "cellscope-events-src"
private const val SRC_LIVE = "cellscope-live-src"
private const val SRC_LIVE_ARROW = "cellscope-live-arrow-src"
private const val SRC_SELECTED = "cellscope-selected-src"
private const val SRC_ACCURACY = "cellscope-accuracy-src"
private const val SRC_SERVING_LINK = "cellscope-serving-link-src"
private const val SRC_SITE_CIRCLES = "cellscope-site-circles-src"
private const val SRC_SITE_MARKERS = "cellscope-site-markers-src"
private const val SRC_SITE_SELECTED = "cellscope-site-selected-src"
private const val LAYER_ACCURACY_FILL = "cellscope-accuracy-fill"
private const val LAYER_ACCURACY_LINE = "cellscope-accuracy-line"
private const val LAYER_SITE_CIRCLES_FILL = "cellscope-site-circles-fill"
private const val LAYER_SITE_CIRCLES_LINE = "cellscope-site-circles-line"
private const val LAYER_SERVING_LINK = "cellscope-serving-link-layer"
private const val LAYER_SITE_MARKERS = "cellscope-site-markers-layer"
private const val LAYER_SITE_SELECTED = "cellscope-site-selected-layer"
private const val LAYER_SITE_LABELS = "cellscope-site-labels-layer"

private const val LAYER_HEX_FILL = "cellscope-hex-fill"
private const val LAYER_HEX_LINE = "cellscope-hex-line"
private const val LAYER_TRACK_CASING = "cellscope-track-casing"
private const val LAYER_TRACK_LINE = "cellscope-track-line"
private const val LAYER_EVENTS = "cellscope-events-layer"
private const val LAYER_LIVE = "cellscope-live-layer"
private const val LAYER_LIVE_ARROW = "cellscope-live-arrow-layer"
private const val LAYER_SELECTED = "cellscope-selected-layer"
private const val IMG_HEADING_ARROW = "cellscope-heading-arrow"

private const val MAX_FIT_ZOOM = 17.5
private const val DEFAULT_POINT_ZOOM = 16.0

/** City scale: a last-known fix may be hours old, so street level would overstate it. */
private const val FALLBACK_ZOOM = 12.0
private const val MIN_BOUNDS_SPAN_DEG = 1e-5

private enum class CameraMode { FIT, FOCUS, FOLLOW, FREE }

/** Imperative bridge for one-shot actions on [TrackMap] such as capturing a MapLibre snapshot. */
class TrackMapController {
    internal var map: MapLibreMap? = null

    fun captureSnapshot(onResult: (Bitmap?) -> Unit) {
        val current = map
        if (current == null) {
            onResult(null)
            return
        }
        runCatching {
            current.snapshot { bitmap -> onResult(bitmap) }
        }.onFailure {
            onResult(null)
        }
    }
}

/** Around a macro site in town: far enough for its track to show, near enough to tell streets apart. */
private const val FOCUS_RADIUS_M = 1_500.0
private const val FOCUS_PANEL_DP = 200f

/**
 * The drive track on MapLibre vector tiles (OpenFreeMap), coloured by serving RSRP with
 * data-driven thresholds and cell changes marked. Two fingers zoom and pan so one finger still
 * scrolls the surrounding page, unless [panWithOneFinger] gives the map the screen to itself;
 * a tap picks the nearest sample. [resetKey] marks when a manually moved camera is stale: a live
 * track grows every second and must not snap back while the user is inspecting it. [live] marks
 * the newest point and enables follow mode.
 */
@Composable
fun TrackMap(
    points: List<TrackPoint>,
    events: List<CellEvent>,
    selectedT: Long?,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier,
    resetKey: Any? = points,
    live: Boolean = false,
    panWithOneFinger: Boolean = false,
    /** Height of anything the caller floats over the map's top edge, so the map's own buttons clear it. */
    topInset: Dp = 0.dp,
    /** The same for the bottom edge, which the fitted track and a moving cursor stay clear of. */
    bottomInset: Dp = 0.dp,
    /** Current fix and its accuracy in metres, drawn as a circle under the track. */
    accuracy: Triple<Double, Double, Float>? = null,
    /** Open centred on the newest point instead of the whole track: right for "where am I now" screens. */
    startFollowing: Boolean = false,
    /** Where to open while the track is still empty, so a first visit is not a world map. */
    fallbackCenter: Pair<Double, Double>? = null,
    /** Extra map actions appended under the camera buttons, so a screen's buttons share their column. */
    actions: (@Composable ColumnScope.() -> Unit)? = null,
    /** Metric used to colour track segments; defaults to serving RSRP. */
    metric: TrackMetric = TrackMetric.RSRP,
    /** Whether cell-change event dots are drawn over the track. */
    showEvents: Boolean = true,
    /** Live motion telemetry; when moving above ~1 m/s with a bearing, the live point draws as an arrow. */
    liveSpeedMps: Float? = null,
    liveBearing: Float? = null,
    liveHasBearing: Boolean = false,
    /** Estimated serving base station and current coordinates for drawing the dashed link line. */
    servingSite: SiteSummary? = null,
    servingPosition: Pair<Double, Double>? = null,
    /** Sites the CA secondaries come from, linked from [servingPosition] more faintly than the serving one. */
    secondarySites: List<SiteMapGeoJson.SecondarySite> = emptyList(),
    /** Estimated sites rendered as confidence circles + markers when the sites layer is enabled. */
    sites: List<SiteSummary> = emptyList(),
    selectedSiteKey: String? = null,
    onSelectSite: ((String?) -> Unit)? = null,
    /** Optional controller for capturing the current map view as a bitmap. */
    controller: TrackMapController? = null,
    onExpand: (() -> Unit)? = null,
    /** Coverage hexagons from [dev.satotek.cellscope.data.map.HexBins]; when set they replace the track line. */
    hexes: FeatureCollection? = null,
    /** Extra positions the opening view must include, such as a base station away from the track. */
    fitAlso: List<Pair<Double, Double>> = emptyList(),
    /** A place to open on instead of the whole track, with the part of the track around it. */
    focus: Pair<Double, Double>? = null,
    /** Moves the map along when [selectedT] leaves the view, for a time cursor rather than a tap. */
    keepSelectedInView: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current.density
    val configuration = LocalConfiguration.current

    val scheme = MaterialTheme.colorScheme
    val mapPalette = remember(scheme) { MapPalette.from(scheme) }
    val language = remember(configuration) { MapPalette.appLanguage(context) }
    val styleJson = remember(mapPalette, language) { MapStyle.buildJson(mapPalette, language) }

    val thresholds = LocalSignalThresholds.current
    val isDark = scheme.background.luminance() < 0.5f
    val goodArgb = Palette.good.toArgb()
    val fairArgb = Palette.fair.toArgb()
    val poorArgb = Palette.poor.toArgb()
    val noneArgb = Palette.textDim.toArgb()
    val accentArgb = Palette.accent.toArgb()
    val nrArgb = Palette.nr.toArgb()
    val lteArgb = Palette.lte.toArgb()
    val wcdmaArgb = Palette.wcdma.toArgb()
    val casingArgb = Color(mapPalette.background).copy(alpha = 0.72f).toArgb()
    val metricPalette = remember(goodArgb, fairArgb, poorArgb, noneArgb, isDark) {
        TrackMetricPalette(goodArgb, fairArgb, poorArgb, noneArgb, isDark)
    }
    val siteColours = remember(nrArgb, lteArgb, wcdmaArgb, accentArgb, mapPalette) {
        SiteMapColours(nrArgb, lteArgb, wcdmaArgb, accentArgb, mapPalette.labelPrimary, mapPalette.labelHalo)
    }

    val trackGeo = remember(points, metric, thresholds, metricPalette, hexes != null) {
        if (hexes != null) FeatureCollection.fromFeatures(emptyList()) else TrackGeoJson.trackLines(points, metric, thresholds, metricPalette)
    }
    val hexGeo = hexes ?: FeatureCollection.fromFeatures(emptyList())
    val latestHexGeo = rememberUpdatedState(hexGeo)
    val eventsGeo = remember(points, events, showEvents) {
        if (showEvents) TrackGeoJson.eventPoints(points, events) else FeatureCollection.fromFeatures(emptyList())
    }
    val accuracyGeo = remember(accuracy) { accuracyCircle(accuracy) }
    val latestAccuracyGeo = rememberUpdatedState(accuracyGeo)
    val servingLinkGeo = remember(servingPosition, servingSite, secondarySites) { SiteMapGeoJson.servingLink(servingPosition, servingSite, secondarySites) }
    val siteCirclesGeo = remember(sites) { SiteMapGeoJson.circles(sites) }
    val visibleSites = remember(sites, servingSite, secondarySites) { SiteMapGeoJson.mergeVisibleSites(sites, servingSite, secondarySites) }
    val siteMarkersGeo = remember(visibleSites) { SiteMapGeoJson.markers(visibleSites) }
    val siteSelectedGeo = remember(visibleSites, selectedSiteKey) {
        SiteMapGeoJson.selectedMarker(visibleSites, selectedSiteKey)
    }
    val showHeadingArrow = live && TrackGeoJson.shouldShowHeadingArrow(liveSpeedMps, liveHasBearing, liveBearing)
    val liveGeo = remember(points, live, showHeadingArrow) {
        TrackGeoJson.singlePoint(if (live && !showHeadingArrow) points.lastOrNull() else null)
    }
    val liveArrowGeo = remember(points, showHeadingArrow, liveBearing) {
        if (showHeadingArrow) {
            TrackGeoJson.headingPoint(points.lastOrNull(), liveBearing!!)
        } else {
            FeatureCollection.fromFeatures(emptyList())
        }
    }
    val selectedGeo = remember(points, selectedT) {
        val hit = selectedT?.takeIf { points.isNotEmpty() }?.let { points[TrackGeoJson.nearestIndex(points, it)] }
        TrackGeoJson.singlePoint(hit)
    }

    val cameraModeState = remember(resetKey) { mutableStateOf(if (startFollowing && live) CameraMode.FOLLOW else CameraMode.FIT) }
    var cameraMode by cameraModeState

    // The place is often known only after the first frame, once the sites have loaded.
    LaunchedEffect(focus) { if (focus != null) cameraMode = CameraMode.FOCUS }

    // The gesture listener is attached once per map, but a new resetKey makes a new state: without
    // this it would keep writing FREE into the old one and every fix would refit the user's zoom.
    val latestCameraMode = rememberUpdatedState(cameraModeState)
    LaunchedEffect(live) {
        if (!live && cameraMode == CameraMode.FOLLOW) cameraMode = CameraMode.FIT
    }

    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    DisposableEffect(controller, mapRef) {
        controller?.map = mapRef
        onDispose {
            if (controller?.map === mapRef) controller?.map = null
        }
    }

    val latestPoints = rememberUpdatedState(points)
    val latestOnSelect = rememberUpdatedState(onSelect)
    val latestTrackGeo = rememberUpdatedState(trackGeo)
    val latestEventsGeo = rememberUpdatedState(eventsGeo)
    val latestLiveGeo = rememberUpdatedState(liveGeo)
    val latestLiveArrowGeo = rememberUpdatedState(liveArrowGeo)
    val latestSelectedGeo = rememberUpdatedState(selectedGeo)
    val latestServingLinkGeo = rememberUpdatedState(servingLinkGeo)
    val latestSiteCirclesGeo = rememberUpdatedState(siteCirclesGeo)
    val latestSiteMarkersGeo = rememberUpdatedState(siteMarkersGeo)
    val latestSiteSelectedGeo = rememberUpdatedState(siteSelectedGeo)
    val latestVisibleSites = rememberUpdatedState(visibleSites)
    val latestSelectedSiteKey = rememberUpdatedState(selectedSiteKey)
    val latestOnSelectSite = rememberUpdatedState(onSelectSite)
    val latestColours = rememberUpdatedState(TrackColours(noneArgb, accentArgb, casingArgb))
    val latestSiteColours = rememberUpdatedState(siteColours)

    val mapView = remember(context) {
        MapLibreInit.ensure(context)
        // TextureView respects Compose rounded clipping, LazyColumn scrolling, and animated tab
        // transitions; SurfaceView punches through windows and bleeds over predictive-back sheets.
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .foregroundLoadColor(mapPalette.background)
            .localIdeographFontFamilyEnabled(true)
            .localIdeographFontFamily("sans-serif")
            .logoEnabled(false)
            .attributionEnabled(false)
            .compassEnabled(false)
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
        CellScopeMapView(context, options)
    }

    DisposableEffect(mapView, lifecycleOwner) {
        var created = false
        var started = false
        var resumed = false
        var destroyed = false

        val observer = LifecycleEventObserver { _, event ->
            if (destroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_CREATE -> if (!created) {
                    created = true
                    mapView.onCreate(null)
                }

                Lifecycle.Event.ON_START -> {
                    if (!created) {
                        created = true
                        mapView.onCreate(null)
                    }
                    if (!started) {
                        started = true
                        mapView.onStart()
                    }
                }

                Lifecycle.Event.ON_RESUME -> {
                    if (!created) {
                        created = true
                        mapView.onCreate(null)
                    }
                    if (!started) {
                        started = true
                        mapView.onStart()
                    }
                    if (!resumed) {
                        resumed = true
                        mapView.onResume()
                    }
                }

                Lifecycle.Event.ON_PAUSE -> if (resumed) {
                    resumed = false
                    mapView.onPause()
                }

                Lifecycle.Event.ON_STOP -> {
                    if (resumed) {
                        resumed = false
                        mapView.onPause()
                    }
                    if (started) {
                        started = false
                        mapView.onStop()
                    }
                }

                Lifecycle.Event.ON_DESTROY -> {
                    if (resumed) {
                        resumed = false
                        mapView.onPause()
                    }
                    if (started) {
                        started = false
                        mapView.onStop()
                    }
                    destroyed = true
                    mapRef = null
                    loadedStyle = null
                    mapView.onDestroy()
                }

                else -> {}
            }
        }
        val lowMem = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() {
                if (!destroyed) mapView.onLowMemory()
            }
            override fun onTrimMemory(level: Int) {
                if (!destroyed) mapView.onLowMemory()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)
        context.applicationContext.registerComponentCallbacks(lowMem)
        mapView.getMapAsync { map ->
            if (destroyed) return@getMapAsync
            map.setMaxZoomPreference(19.0)
            map.uiSettings.apply {
                isLogoEnabled = false
                isAttributionEnabled = false
                isCompassEnabled = false
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
                isScrollGesturesEnabled = true
                isZoomGesturesEnabled = true
                isDoubleTapGesturesEnabled = true
                isQuickZoomGesturesEnabled = true
            }
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    latestCameraMode.value.value = CameraMode.FREE
                }
            }
            map.addOnMapClickListener { latLng ->
                val projection = map.projection
                val tap = projection.toScreenLocation(latLng)

                val siteClickHandler = latestOnSelectSite.value
                val siteList = latestVisibleSites.value
                if (siteClickHandler != null && siteList.isNotEmpty()) {
                    val maxSiteDist = 36f * density
                    var bestSiteKey: String? = null
                    var bestSiteDist = Float.MAX_VALUE
                    for (site in siteList) {
                        val est = site.estimate ?: continue
                        val p = projection.toScreenLocation(LatLng(est.lat, est.lon))
                        val d = hypot(p.x - tap.x, p.y - tap.y)
                        if (d < bestSiteDist) {
                            bestSiteDist = d
                            bestSiteKey = site.key
                        }
                    }
                    if (bestSiteKey != null && bestSiteDist <= maxSiteDist) {
                        siteClickHandler(bestSiteKey)
                        return@addOnMapClickListener true
                    }
                }

                val pts = latestPoints.value
                if (pts.isNotEmpty()) {
                    val visible = projection.visibleRegion.latLngBounds
                    val padLat = (visible.latitudeSpan * 0.1).coerceAtLeast(0.001)
                    val padLon = (visible.longitudeSpan * 0.1).coerceAtLeast(0.001)
                    val minLat = visible.latitudeSouth - padLat
                    val maxLat = visible.latitudeNorth + padLat
                    val minLon = visible.longitudeWest - padLon
                    val maxLon = visible.longitudeEast + padLon
                    val maxDist = 32f * density
                    var bestIdx = -1
                    var bestDist = Float.MAX_VALUE
                    for (i in pts.indices) {
                        val p = pts[i]
                        if (p.lat < minLat || p.lat > maxLat || p.lon < minLon || p.lon > maxLon) continue
                        val s = projection.toScreenLocation(LatLng(p.lat, p.lon))
                        val d = hypot(s.x - tap.x, s.y - tap.y)
                        if (d < bestDist) {
                            bestDist = d
                            bestIdx = i
                        }
                    }
                    if (bestIdx >= 0 && bestDist <= maxDist) {
                        siteClickHandler?.invoke(null)
                        latestOnSelect.value(pts[bestIdx].t)
                        return@addOnMapClickListener true
                    }
                }

                if (siteClickHandler != null && latestSelectedSiteKey.value != null) {
                    siteClickHandler(null)
                    true
                } else {
                    false
                }
            }
            mapRef = map
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            context.applicationContext.unregisterComponentCallbacks(lowMem)
            if (!destroyed) {
                if (resumed) {
                    resumed = false
                    mapView.onPause()
                }
                if (started) {
                    started = false
                    mapView.onStop()
                }
                destroyed = true
                mapRef = null
                loadedStyle = null
                mapView.onDestroy()
            }
        }
    }

    // Apply or rebuild the vector style whenever the Material 3 theme or app language changes.
    // Because the style JSON is built locally, onStyleLoaded fires even when offline, so the
    // GeoJSON track still renders on the plain themed background if tile requests fail.
    LaunchedEffect(mapRef, styleJson) {
        val map = mapRef ?: return@LaunchedEffect
        loadedStyle = null
        map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
            if (mapRef !== map || !style.isFullyLoaded) return@setStyle
            installOverlayLayers(
                style = style,
                trackGeo = latestTrackGeo.value,
                hexGeo = latestHexGeo.value,
                accuracyGeo = latestAccuracyGeo.value,
                eventsGeo = latestEventsGeo.value,
                liveGeo = latestLiveGeo.value,
                liveArrowGeo = latestLiveArrowGeo.value,
                selectedGeo = latestSelectedGeo.value,
                servingLinkGeo = latestServingLinkGeo.value,
                siteCirclesGeo = latestSiteCirclesGeo.value,
                siteMarkersGeo = latestSiteMarkersGeo.value,
                siteSelectedGeo = latestSiteSelectedGeo.value,
                colours = latestColours.value,
                siteColours = latestSiteColours.value,
            )
            loadedStyle = style
        }
    }

    // Update GeoJSON sources in place as live points, events, or selection change without reloading the style.
    LaunchedEffect(
        loadedStyle,
        trackGeo,
        hexGeo,
        eventsGeo,
        liveGeo,
        liveArrowGeo,
        selectedGeo,
        accuracyGeo,
        servingLinkGeo,
        siteCirclesGeo,
        siteMarkersGeo,
        siteSelectedGeo,
    ) {
        val style = loadedStyle ?: return@LaunchedEffect
        if (!style.isFullyLoaded) return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>(SRC_ACCURACY)?.setGeoJson(accuracyGeo)
        style.getSourceAs<GeoJsonSource>(SRC_SITE_CIRCLES)?.setGeoJson(siteCirclesGeo)
        style.getSourceAs<GeoJsonSource>(SRC_SERVING_LINK)?.setGeoJson(servingLinkGeo)
        style.getSourceAs<GeoJsonSource>(SRC_TRACK)?.setGeoJson(trackGeo)
        style.getSourceAs<GeoJsonSource>(SRC_HEX)?.setGeoJson(hexGeo)
        style.getSourceAs<GeoJsonSource>(SRC_EVENTS)?.setGeoJson(eventsGeo)
        style.getSourceAs<GeoJsonSource>(SRC_SITE_MARKERS)?.setGeoJson(siteMarkersGeo)
        style.getSourceAs<GeoJsonSource>(SRC_SITE_SELECTED)?.setGeoJson(siteSelectedGeo)
        style.getSourceAs<GeoJsonSource>(SRC_LIVE)?.setGeoJson(liveGeo)
        style.getSourceAs<GeoJsonSource>(SRC_LIVE_ARROW)?.setGeoJson(liveArrowGeo)
        style.getSourceAs<GeoJsonSource>(SRC_SELECTED)?.setGeoJson(selectedGeo)
    }

    // Update overlay chrome colours when the active theme or palette changes.
    LaunchedEffect(loadedStyle, noneArgb, accentArgb, casingArgb, siteColours) {
        val style = loadedStyle ?: return@LaunchedEffect
        if (!style.isFullyLoaded) return@LaunchedEffect
        val colours = TrackColours(noneArgb, accentArgb, casingArgb)
        val ratColor = ratColorExpression(siteColours)
        style.addImage(IMG_HEADING_ARROW, createHeadingArrowBitmap(colours.accent))
        style.getLayerAs<LineLayer>(LAYER_TRACK_CASING)?.setProperties(PropertyFactory.lineColor(colours.casing))
        style.getLayerAs<LineLayer>(LAYER_TRACK_LINE)?.setProperties(PropertyFactory.lineColor(trackColorExpression(colours)))
        style.getLayerAs<FillLayer>(LAYER_SITE_CIRCLES_FILL)?.setProperties(PropertyFactory.fillColor(ratColor))
        style.getLayerAs<LineLayer>(LAYER_SITE_CIRCLES_LINE)?.setProperties(PropertyFactory.lineColor(ratColor))
        style.getLayerAs<LineLayer>(LAYER_SERVING_LINK)?.setProperties(PropertyFactory.lineColor(ratColor))
        style.getLayerAs<CircleLayer>(LAYER_SITE_MARKERS)?.setProperties(PropertyFactory.circleColor(ratColor))
        style.getLayerAs<CircleLayer>(LAYER_SITE_SELECTED)?.setProperties(PropertyFactory.circleStrokeColor(colours.accent))
        style.getLayerAs<SymbolLayer>(LAYER_SITE_LABELS)?.setProperties(
            PropertyFactory.textColor(siteColours.labelPrimary),
            PropertyFactory.textHaloColor(siteColours.labelHalo),
        )
        style.getLayerAs<CircleLayer>(LAYER_LIVE)?.setProperties(PropertyFactory.circleColor(colours.accent))
        style.getLayerAs<FillLayer>(LAYER_ACCURACY_FILL)?.setProperties(PropertyFactory.fillColor(colours.accent))
        style.getLayerAs<LineLayer>(LAYER_ACCURACY_LINE)?.setProperties(PropertyFactory.lineColor(colours.accent))
        style.getLayerAs<CircleLayer>(LAYER_SELECTED)?.setProperties(PropertyFactory.circleStrokeColor(colours.accent))
    }

    // Position the camera once the map has a real viewport size, and keep fitting or following until user gesture.
    LaunchedEffect(mapRef, points, cameraMode, resetKey, viewSize, topInset, bottomInset, fallbackCenter, focus) {
        val map = mapRef ?: return@LaunchedEffect
        if (viewSize.width <= 0 || viewSize.height <= 0) return@LaunchedEffect
        if (points.isEmpty()) {
            if (focus != null && cameraMode == CameraMode.FOCUS) {
                val edge = (16 * density).toInt()
                fitCameraToTrack(map, fitAlso + focus, intArrayOf(edge, edge, edge, edge))
            } else if (cameraMode != CameraMode.FREE) {
                fallbackCenter?.let { (lat, lon) ->
                    map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), FALLBACK_ZOOM))
                }
            }
            return@LaunchedEffect
        }
        // Centre and fit within the part of the map not covered by the caller's overlay.
        when (cameraMode) {
            CameraMode.FIT, CameraMode.FOCUS -> {
                // The fit brings its own padding; the camera's, left from following, would add to it.
                map.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, 0.0))
                val edge = 24 * density
                // In a short window the overlays may cover most of the map; keep some of it to fit into.
                val near = focus?.takeIf { cameraMode == CameraMode.FOCUS }
                // Whatever is focused on is described in a panel at the bottom.
                val bottom = if (near != null) maxOf(bottomInset.value, FOCUS_PANEL_DP) else bottomInset.value
                val inset = (topInset.value + bottom) * density
                val shrink = (viewSize.height * 0.6f / inset.coerceAtLeast(1f)).coerceAtMost(1f)
                fitCameraToTrack(
                    map,
                    if (near != null) {
                        points.filter { SiteLocationEstimator.distanceMeters(near.first, near.second, it.lat, it.lon) <= FOCUS_RADIUS_M }
                            .map { it.lat to it.lon } + near
                    } else {
                        points.map { it.lat to it.lon } + fitAlso
                    },
                    intArrayOf(
                        edge.toInt(),
                        (topInset.value * density * shrink + edge).toInt(),
                        edge.toInt(),
                        (bottom * density * shrink + edge).toInt(),
                    ),
                )
            }

            CameraMode.FOLLOW -> {
                map.moveCamera(CameraUpdateFactory.paddingTo(0.0, (topInset.value * density).toDouble(), 0.0, 0.0))
                val last = points.last()
                val targetZoom = map.cameraPosition.zoom.coerceAtLeast(DEFAULT_POINT_ZOOM)
                map.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(last.lat, last.lon), targetZoom),
                    300,
                )
            }

            CameraMode.FREE -> Unit
        }
    }

    LaunchedEffect(mapRef, selectedT, keepSelectedInView) {
        val map = mapRef ?: return@LaunchedEffect
        if (!keepSelectedInView || selectedT == null || points.isEmpty()) return@LaunchedEffect
        val p = points[TrackGeoJson.nearestIndex(points, selectedT)]
        val at = map.projection.toScreenLocation(LatLng(p.lat, p.lon))
        val margin = 12 * density
        val inView = at.x in margin..(viewSize.width - margin) && at.y in (topInset.value * density + margin)..(viewSize.height - bottomInset.value * density - margin)
        if (!inView) {
            cameraMode = CameraMode.FREE
            map.moveCamera(CameraUpdateFactory.paddingTo(0.0, (topInset.value * density).toDouble(), 0.0, (bottomInset.value * density).toDouble()))
            map.moveCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)))
        }
    }

    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(mapPalette.background))
            .onSizeChanged { viewSize = it },
    ) {
        AndroidView(
            factory = { mapView },
            update = { view -> view.panWithOneFinger = panWithOneFinger },
            modifier = Modifier.fillMaxSize(),
        )
        // One column of icon buttons down the right edge. Both views are always offered and the
        // current one is filled, so the column never shifts as the camera mode changes.
        Column(
            modifier = Modifier.align(Alignment.TopEnd).padding(top = topInset).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (live) {
                val following = cameraMode == CameraMode.FOLLOW
                MapModeButton(following, stringResource(R.string.map_follow), Icons.Default.MyLocation) {
                    cameraMode = if (following) CameraMode.FIT else CameraMode.FOLLOW
                }
            }
            if (points.isNotEmpty()) {
                MapModeButton(cameraMode == CameraMode.FIT, stringResource(R.string.replay_map_fit), Icons.Outlined.ZoomOutMap) {
                    cameraMode = CameraMode.FIT
                }
            }
            actions?.invoke(this)
        }
        onExpand?.let {
            FilledTonalIconButton(
                onClick = it,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).size(36.dp),
            ) {
                Icon(Icons.Default.OpenInFull, stringResource(R.string.map_expand), Modifier.size(18.dp))
            }
        }
        // OpenFreeMap / OpenMapTiles / OpenStreetMap require visible attribution wherever tiles are shown.
        Text(
            stringResource(R.string.map_attribution),
            fontSize = 8.sp,
            lineHeight = 10.sp,
            color = scheme.onSurfaceVariant,
            maxLines = 2,
            textAlign = TextAlign.End,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                // Clear of the expand button, which owns the bottom-start corner.
                .padding(start = 48.dp, end = 4.dp, bottom = 4.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(scheme.surface.copy(alpha = 0.6f))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun MapModeButton(selected: Boolean, label: String, icon: ImageVector, onClick: () -> Unit) {
    // On the pale light map a flat tonal button blends in; a small shadow lifts it off the tiles.
    val lift = if (MaterialTheme.colorScheme.background.luminance() >= 0.5f) Modifier.shadow(3.dp, CircleShape, clip = false) else Modifier
    if (selected) {
        FilledIconButton(onClick = onClick, modifier = lift.size(36.dp)) { Icon(icon, label, Modifier.size(18.dp)) }
    } else {
        FilledTonalIconButton(onClick = onClick, modifier = lift.size(36.dp)) { Icon(icon, label, Modifier.size(18.dp)) }
    }
}

private data class TrackColours(
    val none: Int,
    val accent: Int,
    val casing: Int,
)

private fun trackColorExpression(colours: TrackColours): Expression =
    Expression.switchCase(
        Expression.has(TrackGeoJson.PROP_COLOR),
        Expression.toColor(Expression.get(TrackGeoJson.PROP_COLOR)),
        Expression.color(colours.none),
    )

/**
 * Site and event dots keep their size up close but shrink when zoomed out, where at full size they
 * merged into a band that hid the track under them.
 */
private const val EVENTS_MIN_ZOOM = 10f
private const val SITE_LABELS_MIN_ZOOM = 11.5f

private fun byZoom(vararg stops: Pair<Float, Float>): Expression =
    Expression.interpolate(Expression.linear(), Expression.zoom(), *stops.map { (z, v) -> Expression.stop(z, v) }.toTypedArray())

private fun installOverlayLayers(
    style: Style,
    trackGeo: org.maplibre.geojson.FeatureCollection,
    hexGeo: org.maplibre.geojson.FeatureCollection,
    accuracyGeo: org.maplibre.geojson.FeatureCollection,
    eventsGeo: org.maplibre.geojson.FeatureCollection,
    liveGeo: org.maplibre.geojson.FeatureCollection,
    liveArrowGeo: org.maplibre.geojson.FeatureCollection,
    selectedGeo: org.maplibre.geojson.FeatureCollection,
    servingLinkGeo: org.maplibre.geojson.FeatureCollection,
    siteCirclesGeo: org.maplibre.geojson.FeatureCollection,
    siteMarkersGeo: org.maplibre.geojson.FeatureCollection,
    siteSelectedGeo: org.maplibre.geojson.FeatureCollection,
    colours: TrackColours,
    siteColours: SiteMapColours,
) {
    style.addImage(IMG_HEADING_ARROW, createHeadingArrowBitmap(colours.accent))
    style.addSource(GeoJsonSource(SRC_ACCURACY, accuracyGeo))
    style.addSource(GeoJsonSource(SRC_SITE_CIRCLES, siteCirclesGeo))
    style.addSource(GeoJsonSource(SRC_SERVING_LINK, servingLinkGeo))
    style.addSource(GeoJsonSource(SRC_TRACK, trackGeo))
    style.addSource(GeoJsonSource(SRC_HEX, hexGeo))
    style.addSource(GeoJsonSource(SRC_EVENTS, eventsGeo))
    style.addSource(GeoJsonSource(SRC_SITE_MARKERS, siteMarkersGeo))
    style.addSource(GeoJsonSource(SRC_SITE_SELECTED, siteSelectedGeo))
    style.addSource(GeoJsonSource(SRC_LIVE, liveGeo))
    style.addSource(GeoJsonSource(SRC_LIVE_ARROW, liveArrowGeo))
    style.addSource(GeoJsonSource(SRC_SELECTED, selectedGeo))

    val ratColor = ratColorExpression(siteColours)

    // Under the track: the circle says how far off the dot may be, it is not the thing being read.
    style.addLayer(
        FillLayer(LAYER_ACCURACY_FILL, SRC_ACCURACY).withProperties(
            PropertyFactory.fillColor(colours.accent),
            PropertyFactory.fillOpacity(0.14f),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_ACCURACY_LINE, SRC_ACCURACY).withProperties(
            PropertyFactory.lineColor(colours.accent),
            PropertyFactory.lineOpacity(0.55f),
            PropertyFactory.lineWidth(1.2f),
        ),
    )
    style.addLayer(
        FillLayer(LAYER_SITE_CIRCLES_FILL, SRC_SITE_CIRCLES).withProperties(
            PropertyFactory.fillColor(ratColor),
            PropertyFactory.fillOpacity(0.14f),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_SITE_CIRCLES_LINE, SRC_SITE_CIRCLES).withProperties(
            PropertyFactory.lineColor(ratColor),
            PropertyFactory.lineWidth(1.5f),
            PropertyFactory.lineOpacity(0.65f),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_SERVING_LINK, SRC_SERVING_LINK).withProperties(
            PropertyFactory.lineColor(ratColor),
            PropertyFactory.lineOpacity(
                Expression.match(
                    Expression.get(SiteMapGeoJson.PROP_ROLE),
                    Expression.literal(0.85f),
                    Expression.stop("scc", 0.6f),
                    Expression.stop("scc-guess", 0.35f),
                ),
            ),
            PropertyFactory.lineWidth(
                Expression.match(Expression.get(SiteMapGeoJson.PROP_ROLE), Expression.literal(1.4f), Expression.stop("pcc", 2.2f)),
            ),
            PropertyFactory.lineDasharray(arrayOf(4f, 3f)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    // Coverage cells sit where the track would, under sites and the live dot; colour and opacity are per cell.
    style.addLayer(
        FillLayer(LAYER_HEX_FILL, SRC_HEX).withProperties(
            PropertyFactory.fillColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.fillOpacity(Expression.get("opacity")),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_HEX_LINE, SRC_HEX).withProperties(
            PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.lineWidth(0.8f),
            PropertyFactory.lineOpacity(0.9f),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_TRACK_CASING, SRC_TRACK).withProperties(
            PropertyFactory.lineColor(colours.casing),
            PropertyFactory.lineWidth(6.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_TRACK_LINE, SRC_TRACK).withProperties(
            PropertyFactory.lineColor(trackColorExpression(colours)),
            PropertyFactory.lineWidth(4.0f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    style.addLayer(
        // Narrower than the track until street level: where cells change often the dots join up
        // and would hide the colours under them.
        CircleLayer(LAYER_EVENTS, SRC_EVENTS).withProperties(
            PropertyFactory.circleRadius(byZoom(10f to 1f, 14f to 2f, 17f to 4.5f)),
            PropertyFactory.circleColor(AndroidColor.WHITE),
            PropertyFactory.circleStrokeWidth(byZoom(10f to 0.3f, 14f to 0.7f, 17f to 1.5f)),
            PropertyFactory.circleStrokeColor(AndroidColor.BLACK),
        ).apply { minZoom = EVENTS_MIN_ZOOM },
    )
    style.addLayer(
        CircleLayer(LAYER_SITE_MARKERS, SRC_SITE_MARKERS).withProperties(
            PropertyFactory.circleRadius(byZoom(6f to 1.5f, 10f to 3f, 13f to 6.5f)),
            PropertyFactory.circleColor(ratColor),
            PropertyFactory.circleStrokeWidth(byZoom(6f to 0f, 10f to 0.8f, 13f to 2f)),
            PropertyFactory.circleStrokeColor(AndroidColor.WHITE),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_SITE_SELECTED, SRC_SITE_SELECTED).withProperties(
            PropertyFactory.circleRadius(11.0f),
            PropertyFactory.circleOpacity(0f),
            PropertyFactory.circleStrokeWidth(3.0f),
            PropertyFactory.circleStrokeColor(colours.accent),
        ),
    )
    style.addLayer(
        SymbolLayer(LAYER_SITE_LABELS, SRC_SITE_MARKERS).withProperties(
            PropertyFactory.textField(Expression.get(SiteMapGeoJson.PROP_LABEL)),
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textSize(11f),
            PropertyFactory.textOffset(arrayOf(0f, 1.35f)),
            PropertyFactory.textColor(siteColours.labelPrimary),
            PropertyFactory.textHaloColor(siteColours.labelHalo),
            PropertyFactory.textHaloWidth(1.5f),
        ).apply { minZoom = SITE_LABELS_MIN_ZOOM },
    )
    style.addLayer(
        CircleLayer(LAYER_LIVE, SRC_LIVE).withProperties(
            PropertyFactory.circleRadius(6.0f),
            PropertyFactory.circleColor(colours.accent),
            PropertyFactory.circleStrokeWidth(2.0f),
            PropertyFactory.circleStrokeColor(AndroidColor.WHITE),
        ),
    )
    style.addLayer(
        SymbolLayer(LAYER_LIVE_ARROW, SRC_LIVE_ARROW).withProperties(
            PropertyFactory.iconImage(IMG_HEADING_ARROW),
            PropertyFactory.iconSize(0.85f),
            PropertyFactory.iconRotate(Expression.get(TrackGeoJson.PROP_BEARING)),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_SELECTED, SRC_SELECTED).withProperties(
            PropertyFactory.circleRadius(9.0f),
            PropertyFactory.circleOpacity(0f),
            PropertyFactory.circleStrokeWidth(3.0f),
            PropertyFactory.circleStrokeColor(colours.accent),
        ),
    )
}

private fun createHeadingArrowBitmap(fillArgb: Int): Bitmap {
    val size = 64
    val bmp = createBitmap(size, size).apply {
        // Mark as xhdpi (2x) so MapLibre renders the 64px glyph at ~32dp before iconSize scaling.
        density = DisplayMetrics.DENSITY_XHIGH
    }
    val canvas = Canvas(bmp)
    val path = Path().apply {
        moveTo(size * 0.50f, size * 0.10f)
        lineTo(size * 0.84f, size * 0.86f)
        lineTo(size * 0.50f, size * 0.68f)
        lineTo(size * 0.16f, size * 0.86f)
        close()
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = AndroidColor.WHITE
        strokeWidth = 6.0f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillArgb
    }
    canvas.drawPath(path, strokePaint)
    canvas.drawPath(path, fillPaint)
    return bmp
}

private fun accuracyCircle(accuracy: Triple<Double, Double, Float>?): FeatureCollection {
    val (lat, lon, radius) = accuracy ?: return FeatureCollection.fromFeatures(emptyList())
    if (radius <= 0f) return FeatureCollection.fromFeatures(emptyList())
    val ring = SiteLocationEstimator.circlePolygon(lat, lon, radius.toDouble()).map { (pLat, pLon) -> Point.fromLngLat(pLon, pLat) }
    return FeatureCollection.fromFeature(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))))
}

private fun fitCameraToTrack(map: MapLibreMap, points: List<Pair<Double, Double>>, padPx: IntArray) {
    var minLat = Double.MAX_VALUE
    var maxLat = -Double.MAX_VALUE
    var minLon = Double.MAX_VALUE
    var maxLon = -Double.MAX_VALUE
    for ((lat, lon) in points) {
        if (lat < minLat) minLat = lat
        if (lat > maxLat) maxLat = lat
        if (lon < minLon) minLon = lon
        if (lon > maxLon) maxLon = lon
    }
    if (maxLat - minLat < MIN_BOUNDS_SPAN_DEG && maxLon - minLon < MIN_BOUNDS_SPAN_DEG) {
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng((minLat + maxLat) / 2, (minLon + maxLon) / 2), DEFAULT_POINT_ZOOM))
        return
    }
    val bounds = LatLngBounds.Builder()
        .include(LatLng(minLat, minLon))
        .include(LatLng(maxLat, maxLon))
        .build()
    val fitted = map.getCameraForLatLngBounds(bounds, padPx)
    if (fitted != null) {
        val clamped = CameraPosition.Builder(fitted)
            .zoom(fitted.zoom.coerceIn(2.0, MAX_FIT_ZOOM))
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(clamped))
    } else {
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, padPx[0], padPx[1], padPx[2], padPx[3]))
    }
}

/**
 * Routes touch gestures cleanly between MapLibre and a surrounding Compose [LazyColumn].
 * When [panWithOneFinger] is false (embedded panel), single-finger drags yield to the parent
 * scroll container while taps still reach [MapLibreMap.OnMapClickListener] and multi-touch
 * gestures disallow parent interception so two-finger pinch/pan operates the map.
 */
@SuppressLint("ViewConstructor")
private class CellScopeMapView(
    context: Context,
    options: MapLibreMapOptions,
) : MapView(context, options) {
    var panWithOneFinger: Boolean = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var multiTouchActive = false
    private var oneFingerCancelled = false
    private var downX = 0f
    private var downY = 0f

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (panWithOneFinger) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE ->
                    parent?.requestDisallowInterceptTouchEvent(true)

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    parent?.requestDisallowInterceptTouchEvent(false)
            }
            return super.dispatchTouchEvent(ev)
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                multiTouchActive = false
                oneFingerCancelled = false
                downX = ev.x
                downY = ev.y
                return super.dispatchTouchEvent(ev)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!oneFingerCancelled && ev.pointerCount >= 2) {
                    multiTouchActive = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                return super.dispatchTouchEvent(ev)
            }

            MotionEvent.ACTION_MOVE -> {
                if (oneFingerCancelled) return false
                if (multiTouchActive || ev.pointerCount >= 2) {
                    multiTouchActive = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return super.dispatchTouchEvent(ev)
                }
                if (hypot(ev.x - downX, ev.y - downY) > touchSlop) {
                    oneFingerCancelled = true
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    return false
                }
                return super.dispatchTouchEvent(ev)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val cancelled = oneFingerCancelled
                multiTouchActive = false
                oneFingerCancelled = false
                return if (cancelled) false else super.dispatchTouchEvent(ev)
            }

            else -> return super.dispatchTouchEvent(ev)
        }
    }
}
