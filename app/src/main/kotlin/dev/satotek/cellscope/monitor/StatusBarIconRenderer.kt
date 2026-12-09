package dev.satotek.cellscope.monitor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.drawable.IconCompat
import dev.satotek.cellscope.data.model.SignalQuality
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
        private const val BADGE_SIZE_DP = 48f
        private const val TRACKER_SIZE_DP = 20f
        private const val MIN_SIZE_PX = 48
        private const val MAX_SIZE_PX = 128
    }

    /**
     * The RAT as a filled disc in its quality colour, used as the large icon. Unlike the status-bar
     * icon it keeps its colour, so the verdict is visible before the text is read.
     */
    fun renderBadge(spec: BadgeSpec): Bitmap {
        val sizePx = (BADGE_SIZE_DP * context.resources.displayMetrics.density).roundToInt()
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val r = sizePx / 2f
        canvas.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = QualityColors.of(spec.quality) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = QualityColors.ON_BADGE
            textAlign = Paint.Align.CENTER
            this.typeface = this@StatusBarIconRenderer.typeface
        }
        drawFitted(canvas, paint, spec.rat, r, topY = 0f, bandHeight = sizePx.toFloat(), initialSize = sizePx * 0.42f, maxWidth = sizePx * 0.7f)
        return bitmap
    }

    private var trackerCache: Pair<Int, IconCompat>? = null

    /**
     * The needle on the RSRP meter. Without a tracker icon ProgressStyle draws no marker at all, so
     * the bands show but not where the reading sits. A light rim keeps it visible on its own band.
     */
    fun renderTracker(quality: SignalQuality?): IconCompat {
        val colour = QualityColors.of(quality)
        trackerCache?.takeIf { it.first == colour }?.let { return it.second }
        val sizePx = (TRACKER_SIZE_DP * context.resources.displayMetrics.density).roundToInt()
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val r = sizePx / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawCircle(r, r, r, paint.apply { color = Color.WHITE })
        canvas.drawCircle(r, r, r * 0.78f, paint.apply { color = QualityColors.ON_BADGE })
        canvas.drawCircle(r, r, r * 0.56f, paint.apply { color = colour })
        return IconCompat.createWithBitmap(bitmap).also { trackerCache = colour to it }
    }
}

/** The dark-theme signal colours (see Palette), fixed here because notifications have no Compose theme. */
internal object QualityColors {
    const val GOOD = 0xFF3DDC97.toInt()
    const val FAIR = 0xFFFFC857.toInt()
    const val POOR = 0xFFFF6B6B.toInt()
    const val UNKNOWN = 0xFF9E9E9E.toInt()
    const val ON_BADGE = 0xFF04110B.toInt()
    fun of(q: SignalQuality?) = when (q) {
        SignalQuality.GOOD -> GOOD
        SignalQuality.FAIR -> FAIR
        SignalQuality.POOR -> POOR
        null -> UNKNOWN
    }
}
