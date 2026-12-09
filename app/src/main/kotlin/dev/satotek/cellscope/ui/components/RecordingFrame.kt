package dev.satotek.cellscope.ui.components

import android.view.RoundedCorner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Camera-style REC outline around the whole window while a session records.
 *
 * Kept apart from [dev.satotek.cellscope.ui.theme.Palette.poor]: that red already means a weak
 * signal, so the frame uses a more saturated red and stays thin enough not to compete with values.
 * It flashes wide once when recording starts and then settles, because a bold frame held for hours
 * of recording becomes tiring rather than informative.
 */
@Composable
fun RecordingFrame(visible: Boolean, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val settledPx = with(density) { 3.dp.toPx() }
    val flashPx = with(density) { 10.dp.toPx() }
    val width = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible) {
            coroutineScope {
                launch {
                    width.snapTo(flashPx)
                    width.animateTo(settledPx, tween(durationMillis = 900, delayMillis = 300, easing = FastOutSlowInEasing))
                }
                launch {
                    alpha.animateTo(
                        1f,
                        keyframes {
                            durationMillis = 900
                            1f at 0
                            0.3f at 250
                            1f at 500
                            0.3f at 700
                            1f at 900
                        },
                    )
                }
            }
        } else {
            alpha.animateTo(0f, tween(250))
            width.snapTo(0f)
        }
    }

    // The frame follows the display's own rounded corners; a square frame would be clipped at the
    // corners of most phones and read as a rendering glitch rather than an outline.
    // Read at draw time: the insets are null until the view is attached, which can be after the
    // first composition.
    val view = LocalView.current

    // Canvas installs no pointer input, so taps pass straight through to the app underneath.
    Canvas(modifier.fillMaxSize()) {
        val w = width.value
        val a = alpha.value
        if (w <= 0f || a <= 0f) return@Canvas
        val cornerPx = view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
        val half = w / 2f
        val r = (cornerPx - half).coerceAtLeast(0f)
        drawRoundRect(
            color = RecRed.copy(alpha = a),
            topLeft = Offset(half, half),
            size = Size(size.width - w, size.height - w),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = w),
        )
    }
}

internal val RecRed = Color(0xFFFF3B30)
