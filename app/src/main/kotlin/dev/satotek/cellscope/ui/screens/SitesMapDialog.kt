package dev.satotek.cellscope.ui.screens

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.MapLibreInit
import dev.satotek.cellscope.data.map.MapPalette
import dev.satotek.cellscope.data.map.MapStyle
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.components.KeyValueRow
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.theme.Mono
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
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val SRC_CIRCLES = "cellscope-sites-circles-src"
private const val SRC_MARKERS = "cellscope-sites-markers-src"
private const val SRC_SELECTED = "cellscope-sites-selected-src"

private const val LAYER_CIRCLE_FILL = "cellscope-sites-circle-fill"
private const val LAYER_CIRCLE_LINE = "cellscope-sites-circle-line"
private const val LAYER_MARKERS = "cellscope-sites-markers"
private const val LAYER_SELECTED = "cellscope-sites-selected"
private const val LAYER_LABELS = "cellscope-sites-labels"

private const val PROP_RAT = "rat"
private const val PROP_LABEL = "label"

private const val MAX_SITE_FIT_ZOOM = 16.5
private const val SINGLE_SITE_ZOOM = 15.0
private const val MIN_SPAN_DEG = 1e-4

/**
 * Full-screen dialog displaying estimated base-station locations and their geographic confidence
 * circles on the app's themed MapLibre basemap.
 */
@Composable
fun SitesMapDialog(
    sites: List<SiteSummary>,
    initialSiteKey: String? = null,
    onDismiss: () -> Unit,
) {
    val estimated = remember(sites) { sites.filter { it.estimate != null } }
    var selectedKey by remember(initialSiteKey) { mutableStateOf(initialSiteKey) }
    val selected = remember(estimated, selectedKey) { estimated.firstOrNull { it.key == selectedKey } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Palette.bg) {
            Column(Modifier.systemBarsPadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${stringResource(R.string.visits_map_title)} · ${estimated.size}",
                            style = MaterialTheme.typography.titleMedium,
                            color = Palette.text,
                        )
                        Text(
                            stringResource(R.string.visits_map_disclaimer),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = Palette.text)
                    }
                }
                Spacer(Modifier.height(8.dp))
                SitesMapCanvas(
                    sites = estimated,
                    selectedKey = selectedKey,
                    initialFocusKey = initialSiteKey,
                    onSelect = { selectedKey = it },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Legend(Palette.nr, "5G NR")
                    Legend(Palette.lte, "LTE")
                    Legend(Palette.wcdma, "WCDMA")
                }
                Spacer(Modifier.height(8.dp))
                if (selected != null && selected.estimate != null) {
                    SelectedSitePanel(selected)
                } else {
                    Text(
                        stringResource(R.string.visits_map_tap_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textDim,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedSitePanel(s: SiteSummary) {
    val est = s.estimate ?: return
    val methodText = stringResource(
        if (est.method == EstimationMethod.TA_MULTILATERATION) R.string.visits_method_ta
        else R.string.visits_method_centroid,
    )
    Panel(padding = 14.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${s.label} · ${s.rat}",
                style = MaterialTheme.typography.titleSmall,
                color = Palette.text,
                modifier = Modifier.weight(1f),
            )
            Text(
                s.bands.ifEmpty { listOf("—") }.joinToString(" / "),
                fontFamily = Mono,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
        }
        Spacer(Modifier.height(4.dp))
        KeyValueRow(
            stringResource(R.string.visits_site_coords),
            String.format(Locale.US, "%.5f, %.5f", est.lat, est.lon),
        )
        KeyValueRow(
            stringResource(R.string.visits_site_method),
            "$methodText · ±${est.confidenceRadiusM.roundToInt()} m",
        )
        KeyValueRow(
            stringResource(R.string.visits_site_observations),
            if (est.taSampleCount > 0) "${est.observationCount} (TA: ${est.taSampleCount})" else "${est.observationCount}",
        )
        if (s.pcis.isNotEmpty()) {
            KeyValueRow("PLMN / PCI", "${s.plmn} · ${s.pcis.joinToString(", ")}")
        } else {
            KeyValueRow("PLMN", s.plmn)
        }
    }
}

@Composable
private fun SitesMapCanvas(
    sites: List<SiteSummary>,
    selectedKey: String?,
    initialFocusKey: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current.density
    val configuration = LocalConfiguration.current

    val scheme = MaterialTheme.colorScheme
    val mapPalette = remember(scheme) { MapPalette.from(scheme) }
    val language = remember(configuration) { MapPalette.appLanguage(context) }
    val styleJson = remember(mapPalette, language) { MapStyle.buildJson(mapPalette, language) }

    val nrArgb = Palette.nr.toArgb()
    val lteArgb = Palette.lte.toArgb()
    val wcdmaArgb = Palette.wcdma.toArgb()
    val accentArgb = Palette.accent.toArgb()

    val circlesGeo = remember(sites) { buildCirclesGeo(sites) }
    val markersGeo = remember(sites) { buildMarkersGeo(sites) }
    val selectedGeo = remember(sites, selectedKey) {
        val hit = sites.firstOrNull { it.key == selectedKey }?.estimate
        if (hit == null) FeatureCollection.fromFeatures(emptyList())
        else FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(hit.lon, hit.lat)))
    }

    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var fitted by remember { mutableStateOf(true) }
    var fitTrigger by remember { mutableIntStateOf(0) }
    var focusedInitially by remember { mutableStateOf(false) }

    val latestSites = rememberUpdatedState(sites)
    val latestOnSelect = rememberUpdatedState(onSelect)
    val latestCircles = rememberUpdatedState(circlesGeo)
    val latestMarkers = rememberUpdatedState(markersGeo)
    val latestSelected = rememberUpdatedState(selectedGeo)
    val latestColours = rememberUpdatedState(
        SiteMapColours(nrArgb, lteArgb, wcdmaArgb, accentArgb, mapPalette.labelPrimary, mapPalette.labelHalo),
    )

    val mapView = remember(context) {
        MapLibreInit.ensure(context)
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
        MapView(context, options)
    }

    DisposableEffect(mapView, lifecycleOwner) {
        var created = false
        var started = false
        var resumed = false
        var destroyed = false

        val observer = LifecycleEventObserver { _, event ->
            if (destroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_CREATE -> if (!created) { created = true; mapView.onCreate(null) }
                Lifecycle.Event.ON_START -> {
                    if (!created) { created = true; mapView.onCreate(null) }
                    if (!started) { started = true; mapView.onStart() }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!created) { created = true; mapView.onCreate(null) }
                    if (!started) { started = true; mapView.onStart() }
                    if (!resumed) { resumed = true; mapView.onResume() }
                }
                Lifecycle.Event.ON_PAUSE -> if (resumed) { resumed = false; mapView.onPause() }
                Lifecycle.Event.ON_STOP -> {
                    if (resumed) { resumed = false; mapView.onPause() }
                    if (started) { started = false; mapView.onStop() }
                }
                Lifecycle.Event.ON_DESTROY -> {
                    if (resumed) { resumed = false; mapView.onPause() }
                    if (started) { started = false; mapView.onStop() }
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
            override fun onLowMemory() { if (!destroyed) mapView.onLowMemory() }
            override fun onTrimMemory(level: Int) { if (!destroyed) mapView.onLowMemory() }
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
                    fitted = false
                }
            }
            map.addOnMapClickListener { latLng ->
                val list = latestSites.value
                if (list.isEmpty()) return@addOnMapClickListener false
                val projection = map.projection
                val tap = projection.toScreenLocation(latLng)
                val maxDist = 36f * density
                var bestKey: String? = null
                var bestDist = Float.MAX_VALUE
                for (s in list) {
                    val est = s.estimate ?: continue
                    val p = projection.toScreenLocation(LatLng(est.lat, est.lon))
                    val d = hypot(p.x - tap.x, p.y - tap.y)
                    if (d < bestDist) {
                        bestDist = d
                        bestKey = s.key
                    }
                }
                if (bestKey != null && bestDist <= maxDist) {
                    latestOnSelect.value(bestKey)
                    true
                } else {
                    latestOnSelect.value(null)
                    false
                }
            }
            mapRef = map
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            context.applicationContext.unregisterComponentCallbacks(lowMem)
            if (!destroyed) {
                if (resumed) { resumed = false; mapView.onPause() }
                if (started) { started = false; mapView.onStop() }
                destroyed = true
                mapRef = null
                loadedStyle = null
                mapView.onDestroy()
            }
        }
    }

    LaunchedEffect(mapRef, styleJson) {
        val map = mapRef ?: return@LaunchedEffect
        loadedStyle = null
        map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
            if (mapRef !== map || !style.isFullyLoaded) return@setStyle
            installSiteLayers(
                style = style,
                circlesGeo = latestCircles.value,
                markersGeo = latestMarkers.value,
                selectedGeo = latestSelected.value,
                colours = latestColours.value,
            )
            loadedStyle = style
        }
    }

    LaunchedEffect(loadedStyle, circlesGeo, markersGeo, selectedGeo) {
        val style = loadedStyle ?: return@LaunchedEffect
        if (!style.isFullyLoaded) return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>(SRC_CIRCLES)?.setGeoJson(circlesGeo)
        style.getSourceAs<GeoJsonSource>(SRC_MARKERS)?.setGeoJson(markersGeo)
        style.getSourceAs<GeoJsonSource>(SRC_SELECTED)?.setGeoJson(selectedGeo)
    }

    LaunchedEffect(mapRef, sites, viewSize, fitTrigger) {
        val map = mapRef ?: return@LaunchedEffect
        if (viewSize.width <= 0 || viewSize.height <= 0 || sites.isEmpty()) return@LaunchedEffect
        val pad = (36 * density).toInt()
        val initial = if (!focusedInitially && initialFocusKey != null) {
            sites.firstOrNull { it.key == initialFocusKey }?.estimate
        } else null
        if (initial != null) {
            focusedInitially = true
            fitted = false
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(initial.lat, initial.lon), SINGLE_SITE_ZOOM))
        } else if (fitted || fitTrigger > 0) {
            focusedInitially = true
            fitCameraToSites(map, sites, pad)
            fitted = true
        }
    }

    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(mapPalette.background))
            .onSizeChanged { viewSize = it },
    ) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        if (!fitted && sites.isNotEmpty()) {
            FilledTonalButton(
                onClick = { fitted = true; fitTrigger++ },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            ) {
                Text(stringResource(R.string.replay_map_fit))
            }
        }
        Text(
            stringResource(R.string.map_attribution),
            fontSize = 9.sp,
            color = scheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .background(scheme.surface.copy(alpha = 0.78f))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

private data class SiteMapColours(
    val nr: Int,
    val lte: Int,
    val wcdma: Int,
    val accent: Int,
    val labelPrimary: Int,
    val labelHalo: Int,
)

private fun ratColorExpression(colours: SiteMapColours): Expression = Expression.match(
    Expression.get(PROP_RAT),
    Expression.color(colours.accent),
    Expression.stop("NR", Expression.color(colours.nr)),
    Expression.stop("LTE", Expression.color(colours.lte)),
    Expression.stop("WCDMA", Expression.color(colours.wcdma)),
)

private fun installSiteLayers(
    style: Style,
    circlesGeo: FeatureCollection,
    markersGeo: FeatureCollection,
    selectedGeo: FeatureCollection,
    colours: SiteMapColours,
) {
    style.addSource(GeoJsonSource(SRC_CIRCLES, circlesGeo))
    style.addSource(GeoJsonSource(SRC_MARKERS, markersGeo))
    style.addSource(GeoJsonSource(SRC_SELECTED, selectedGeo))

    val ratColor = ratColorExpression(colours)
    style.addLayer(
        FillLayer(LAYER_CIRCLE_FILL, SRC_CIRCLES).withProperties(
            PropertyFactory.fillColor(ratColor),
            PropertyFactory.fillOpacity(0.16f),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_CIRCLE_LINE, SRC_CIRCLES).withProperties(
            PropertyFactory.lineColor(ratColor),
            PropertyFactory.lineWidth(1.5f),
            PropertyFactory.lineOpacity(0.70f),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_MARKERS, SRC_MARKERS).withProperties(
            PropertyFactory.circleRadius(6.5f),
            PropertyFactory.circleColor(ratColor),
            PropertyFactory.circleStrokeWidth(2.0f),
            PropertyFactory.circleStrokeColor(AndroidColor.WHITE),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_SELECTED, SRC_SELECTED).withProperties(
            PropertyFactory.circleRadius(11.0f),
            PropertyFactory.circleOpacity(0f),
            PropertyFactory.circleStrokeWidth(3.0f),
            PropertyFactory.circleStrokeColor(colours.accent),
        ),
    )
    style.addLayer(
        SymbolLayer(LAYER_LABELS, SRC_MARKERS).withProperties(
            PropertyFactory.textField(Expression.get(PROP_LABEL)),
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textSize(11f),
            PropertyFactory.textOffset(arrayOf(0f, 1.35f)),
            PropertyFactory.textColor(colours.labelPrimary),
            PropertyFactory.textHaloColor(colours.labelHalo),
            PropertyFactory.textHaloWidth(1.5f),
        ),
    )
}

private fun buildCirclesGeo(sites: List<SiteSummary>): FeatureCollection {
    val features = sites.mapNotNull { s ->
        val est = s.estimate ?: return@mapNotNull null
        val ring = SiteLocationEstimator.circlePolygon(est.lat, est.lon, est.confidenceRadiusM)
            .map { (lat, lon) -> Point.fromLngLat(lon, lat) }
        Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))).apply {
            addStringProperty(PROP_RAT, s.rat)
        }
    }
    return FeatureCollection.fromFeatures(features)
}

private fun buildMarkersGeo(sites: List<SiteSummary>): FeatureCollection {
    val features = sites.mapNotNull { s ->
        val est = s.estimate ?: return@mapNotNull null
        Feature.fromGeometry(Point.fromLngLat(est.lon, est.lat)).apply {
            addStringProperty(PROP_RAT, s.rat)
            addStringProperty(PROP_LABEL, s.label)
        }
    }
    return FeatureCollection.fromFeatures(features)
}

private fun fitCameraToSites(map: MapLibreMap, sites: List<SiteSummary>, padPx: Int) {
    var minLat = Double.MAX_VALUE
    var maxLat = -Double.MAX_VALUE
    var minLon = Double.MAX_VALUE
    var maxLon = -Double.MAX_VALUE
    for (s in sites) {
        val est = s.estimate ?: continue
        val ring = SiteLocationEstimator.circlePolygon(est.lat, est.lon, est.confidenceRadiusM, segments = 12)
        for ((lat, lon) in ring) {
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lon < minLon) minLon = lon
            if (lon > maxLon) maxLon = lon
        }
    }
    if (minLat > maxLat) return
    if (maxLat - minLat < MIN_SPAN_DEG && maxLon - minLon < MIN_SPAN_DEG) {
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng((minLat + maxLat) / 2, (minLon + maxLon) / 2), SINGLE_SITE_ZOOM))
        return
    }
    val bounds = LatLngBounds.Builder()
        .include(LatLng(minLat, minLon))
        .include(LatLng(maxLat, maxLon))
        .build()
    val fitted = map.getCameraForLatLngBounds(bounds, intArrayOf(padPx, padPx, padPx, padPx))
    if (fitted != null) {
        val clamped = CameraPosition.Builder(fitted)
            .zoom(fitted.zoom.coerceIn(2.0, MAX_SITE_FIT_ZOOM))
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(clamped))
    } else {
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, padPx))
    }
}
