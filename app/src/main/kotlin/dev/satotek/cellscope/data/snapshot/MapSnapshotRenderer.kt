package dev.satotek.cellscope.data.snapshot

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.dynamicDarkColorScheme
import dev.satotek.cellscope.data.map.MapLibreInit
import dev.satotek.cellscope.data.map.MapPalette
import dev.satotek.cellscope.data.map.MapStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.snapshotter.MapSnapshotter
import kotlin.coroutines.resume

/**
 * Offscreen MapLibre vector map banner for the snapshot card. Renders 540×260 logical px at 2×
 * pixel ratio (1080×520 px, matching [dev.satotek.cellscope.ui.snapshot.SnapshotCard]'s banner)
 * at zoom 14.5 (the same ~1.5 km geographic span as the former 3-tile z=16 OSM raster crop),
 * styled with the snapshot card's dark Material 3 palette and active app language.
 */
object MapSnapshotRenderer {
    private const val WIDTH_DP = 540
    private const val HEIGHT_DP = 260
    private const val PIXEL_RATIO = 2f
    private const val ZOOM = 14.5

    suspend fun render(context: Context, lat: Double, lon: Double): Bitmap? =
        withContext(Dispatchers.Main) {
            val app = context.applicationContext
            val styleJson = runCatching {
                MapLibreInit.ensure(app)
                val palette = MapPalette.from(dynamicDarkColorScheme(app))
                val language = MapPalette.appLanguage(app)
                MapStyle.buildJson(palette, language)
            }.getOrNull() ?: return@withContext null

            val options = MapSnapshotter.Options(WIDTH_DP, HEIGHT_DP)
                .withPixelRatio(PIXEL_RATIO)
                .withStyleJson(styleJson)
                .withCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(lat, lon))
                        .zoom(ZOOM)
                        .build(),
                )
                .withLogo(false)
                .withAttribution(false)
                .withLocalIdeographFontFamily("sans-serif")

            suspendCancellableCoroutine { cont ->
                val snapshotter = runCatching { MapSnapshotter(app, options) }.getOrNull()
                if (snapshotter == null) {
                    if (cont.isActive) cont.resume(null)
                    return@suspendCancellableCoroutine
                }
                cont.invokeOnCancellation {
                    runCatching { snapshotter.cancel() }
                }
                try {
                    snapshotter.start(
                        { snapshot ->
                            if (cont.isActive) cont.resume(snapshot.bitmap)
                        },
                        { _ ->
                            if (cont.isActive) cont.resume(null)
                        },
                    )
                } catch (_: Exception) {
                    runCatching { snapshotter.cancel() }
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
}
