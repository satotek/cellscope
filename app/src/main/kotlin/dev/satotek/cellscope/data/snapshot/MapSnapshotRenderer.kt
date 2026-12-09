package dev.satotek.cellscope.data.snapshot

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.ui.graphics.lerp
import dev.satotek.cellscope.data.map.MapLibreInit
import dev.satotek.cellscope.data.map.MapPalette
import dev.satotek.cellscope.data.map.MapStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import kotlin.coroutines.resume

/**
 * Offscreen MapLibre vector map for the snapshot card, styled with the card's dark palette and the
 * app language. The card gives the map whatever height its optional rows leave, so this renders
 * the card's full inner width at the tallest height it can get and the card centre-crops it,
 * which keeps the pin over the location.
 */
object MapSnapshotRenderer {
    private const val WIDTH_DP = 492
    private const val HEIGHT_DP = 360
    private const val PIXEL_RATIO = 2f
    private const val ZOOM = 14.5

    /**
     * The on-screen map sits on near-black so the drive track pops; on the card there is no track,
     * and the same palette reads as an empty black box next to the card's tiles. Shifting every
     * tone one step up puts the ground at the tiles' colour and makes the streets visible.
     */
    private fun liftedForCard(s: ColorScheme): ColorScheme = s.copy(
        surfaceContainerLowest = s.surfaceContainer,
        surfaceContainerLow = s.surfaceContainerHigh,
        surfaceContainer = s.surfaceContainerHighest,
        surfaceContainerHigh = s.outlineVariant,
        surfaceContainerHighest = lerp(s.outlineVariant, s.outline, 0.5f),
    )

    suspend fun render(context: Context, lat: Double, lon: Double): Bitmap? =
        withContext(Dispatchers.Main) {
            val app = context.applicationContext
            val styleJson = runCatching {
                MapLibreInit.ensure(app)
                val palette = MapPalette.from(liftedForCard(dynamicDarkColorScheme(app)))
                val language = MapPalette.appLanguage(app)
                MapStyle.buildJson(palette, language)
            }.getOrNull() ?: return@withContext null

            val options = MapSnapshotter.Options(WIDTH_DP, HEIGHT_DP)
                .withPixelRatio(PIXEL_RATIO)
                .withStyleBuilder(Style.Builder().fromJson(styleJson))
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
                    val _ = runCatching { snapshotter.cancel() }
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
                    val _ = runCatching { snapshotter.cancel() }
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
}
