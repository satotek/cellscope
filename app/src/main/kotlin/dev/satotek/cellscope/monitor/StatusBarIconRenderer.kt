package dev.satotek.cellscope.monitor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.drawable.IconCompat
import kotlin.math.roundToInt

/**
 * Renders short radio text into a 24x24 dp monochrome bitmap icon for the status bar on Android
 * 14–15 (and Android 16+ when Live Update promotion is unavailable). Caches the most recent icon
 * so steady readings avoid repeated bitmap allocations.
 */
class StatusBarIconRenderer(private val context: Context) {
    private var lastKey: Pair<StatusBarIconSpec, Int>? = null
    private var lastIcon: IconCompat? = null

    private val typeface: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

    fun render(spec: StatusBarIconSpec): IconCompat {
        val sizePx = (ICON_SIZE_DP * context.resources.displayMetrics.density)
            .roundToInt()
            .coerceIn(MIN_SIZE_PX, MAX_SIZE_PX)
        val key = spec to sizePx
        lastIcon?.takeIf { lastKey == key }?.let { return it }

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            this.typeface = this@StatusBarIconRenderer.typeface
            isSubpixelText = true
        }
        val maxWidth = sizePx * 0.96f
        val cx = sizePx / 2f

        if (spec.bottom == null) {
            drawFitted(canvas, paint, spec.top, cx, topY = 0f, bandHeight = sizePx.toFloat(), initialSize = sizePx * 0.60f, maxWidth = maxWidth)
        } else {
            // Stack RAT over RSRP so each line keeps ~10–12 dp height inside the 24 dp square.
            drawFitted(canvas, paint, spec.top, cx, topY = 0f, bandHeight = sizePx * 0.44f, initialSize = sizePx * 0.46f, maxWidth = maxWidth)
            drawFitted(canvas, paint, spec.bottom, cx, topY = sizePx * 0.44f, bandHeight = sizePx * 0.56f, initialSize = sizePx * 0.56f, maxWidth = maxWidth)
        }

        val icon = IconCompat.createWithBitmap(bitmap)
        lastKey = key
        lastIcon = icon
        return icon
    }

    private fun drawFitted(
        canvas: Canvas,
        paint: Paint,
        text: String,
        cx: Float,
        topY: Float,
        bandHeight: Float,
        initialSize: Float,
        maxWidth: Float,
    ) {
        paint.textSize = initialSize
        val measured = paint.measureText(text)
        if (measured > maxWidth && measured > 0f) {
            paint.textSize = initialSize * (maxWidth / measured)
        }
        val fm = paint.fontMetrics
        val baseline = topY + (bandHeight - (fm.descent + fm.ascent)) / 2f
        canvas.drawText(text, cx, baseline, paint)
    }

    companion object {
        private const val ICON_SIZE_DP = 24f
        private const val MIN_SIZE_PX = 48
        private const val MAX_SIZE_PX = 128
    }
}
