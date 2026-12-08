package dev.satotek.cellscope.data.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToInt

data class MapShareCaption(
    val place: String,
    val period: String,
    val timestampLabel: String,
    val metricLabel: String,
    val legendItems: List<TrackLegendItem>,
    val overflowLabel: String?,
    val attribution: String,
    val surfaceColor: Int,
    val dividerColor: Int,
    val textColor: Int,
    val dimTextColor: Int,
)

/**
 * Composites a captured MapLibre [Bitmap] with a themed caption bar (place, period, metric legend,
 * and tile attribution) and writes a shareable PNG into `cacheDir/exports/`.
 */
object MapShareRenderer {
    private const val EXPORTS_DIR = "exports"
    private const val WATERMARK = "CellScope"

    fun fileName(takenAtMs: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = tz }
        return "cellscope-map-${fmt.format(Date(takenAtMs))}.png"
    }

    fun formatTimestamp(takenAtMs: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = tz }
        return fmt.format(Date(takenAtMs))
    }

    fun formatSubtitle(period: String, timestampLabel: String): String =
        listOf(period, timestampLabel).filter { it.isNotBlank() }.joinToString(" · ")

    /**
     * Packs legend item widths into wrapped rows so categorical legends (bands / PCIs) never
     * clip past the right edge of the exported image.
     */
    internal fun wrapTokenWidths(widths: List<Float>, maxWidth: Float, gap: Float): List<List<Int>> {
        if (widths.isEmpty()) return emptyList()
        val rows = ArrayList<MutableList<Int>>()
        var current = ArrayList<Int>()
        var used = 0f
        for (i in widths.indices) {
            val w = widths[i]
            val needed = if (current.isEmpty()) w else used + gap + w
            if (current.isNotEmpty() && needed > maxWidth) {
                rows.add(current)
                current = ArrayList()
                current.add(i)
                used = w
            } else {
                current.add(i)
                used = needed
            }
        }
        if (current.isNotEmpty()) rows.add(current)
        return rows
    }

    fun composeBitmap(mapBitmap: Bitmap, caption: MapShareCaption): Bitmap {
        val width = mapBitmap.width.coerceAtLeast(1)
        val mapHeight = mapBitmap.height.coerceAtLeast(1)
        // Scale typography relative to bitmap width (~360dp phone width baseline) so captions look
        // balanced across screen densities and aspect ratios.
        val s = (width / 360f).coerceIn(1f, 4f)
        val padH = 14f * s
        val padTop = 12f * s
        val padBottom = 10f * s
        val contentWidth = (width - padH * 2f).coerceAtLeast(64f)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = caption.textColor
            textSize = 15f * s
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = caption.dimTextColor
            textSize = 11f * s
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = caption.dimTextColor
            textSize = 11.5f * s
            typeface = Typeface.SANS_SERIF
        }
        val metricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = caption.textColor
            textSize = 11f * s
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val legendPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = caption.dimTextColor
            textSize = 11f * s
            typeface = Typeface.SANS_SERIF
        }
        val attrPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = caption.dimTextColor
            textSize = 8.5f * s
            typeface = Typeface.SANS_SERIF
        }

        val dotRadius = 3.5f * s
        val dotGap = 4f * s
        val itemGap = 10f * s

        // Build legend tokens: index 0 is metric title (no dot), followed by coloured items and optional overflow.
        data class Token(val color: Int?, val text: String, val bold: Boolean)
        val tokens = ArrayList<Token>()
        tokens.add(Token(null, caption.metricLabel, bold = true))
        caption.legendItems.forEach { tokens.add(Token(it.colorArgb, it.label, bold = false)) }
        caption.overflowLabel?.let { tokens.add(Token(null, it, bold = false)) }

        val tokenWidths = tokens.map { tok ->
            val paint = if (tok.bold) metricPaint else legendPaint
            val dotSpace = if (tok.color != null) dotRadius * 2f + dotGap else 0f
            dotSpace + paint.measureText(tok.text)
        }
        val legendRows = wrapTokenWidths(tokenWidths, contentWidth, itemGap)

        val titleLineH = lineHeight(titlePaint)
        val subLineH = lineHeight(subPaint)
        val legendLineH = lineHeight(legendPaint)
        val attrLineH = lineHeight(attrPaint)
        val rowGap = 4f * s
        val legendRowGap = 3f * s

        val subtitle = formatSubtitle(caption.period, caption.timestampLabel)
        val footerHeight = ceil(
            padTop +
                titleLineH +
                (if (subtitle.isNotEmpty()) rowGap + subLineH else 0f) +
                (if (legendRows.isNotEmpty()) 6f * s + legendRows.size * legendLineH + (legendRows.size - 1) * legendRowGap else 0f) +
                6f * s + attrLineH +
                padBottom,
        ).roundToInt()

        val out = createBitmap(width, mapHeight + footerHeight)
        val canvas = Canvas(out)
        canvas.drawBitmap(mapBitmap, 0f, 0f, null)

        val bgPaint = Paint().apply { color = caption.surfaceColor }
        canvas.drawRect(0f, mapHeight.toFloat(), width.toFloat(), (mapHeight + footerHeight).toFloat(), bgPaint)

        val dividerPaint = Paint().apply { color = caption.dividerColor }
        canvas.drawRect(0f, mapHeight.toFloat(), width.toFloat(), mapHeight + (1f * s).coerceAtLeast(1f), dividerPaint)

        var y = mapHeight.toFloat() + padTop

        // Title + right-aligned app mark.
        val brandW = brandPaint.measureText(WATERMARK)
        val maxTitleW = (contentWidth - brandW - 10f * s).coerceAtLeast(40f)
        val ellipsizedTitle = TextUtils.ellipsize(caption.place, titlePaint, maxTitleW, TextUtils.TruncateAt.END).toString()
        val titleBaseline = y - titlePaint.ascent()
        canvas.drawText(ellipsizedTitle, padH, titleBaseline, titlePaint)
        canvas.drawText(WATERMARK, width - padH - brandW, titleBaseline, brandPaint)
        y += titleLineH

        if (subtitle.isNotEmpty()) {
            y += rowGap
            val ellipsizedSub = TextUtils.ellipsize(subtitle, subPaint, contentWidth, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipsizedSub, padH, y - subPaint.ascent(), subPaint)
            y += subLineH
        }

        if (legendRows.isNotEmpty()) {
            y += 6f * s
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            legendRows.forEachIndexed { rowIdx, indices ->
                if (rowIdx > 0) y += legendRowGap
                var x = padH
                val baseline = y - legendPaint.ascent()
                val centerY = y + legendLineH * 0.5f
                for (tokIdx in indices) {
                    val tok = tokens[tokIdx]
                    if (tok.color != null) {
                        dotPaint.color = tok.color
                        canvas.drawCircle(x + dotRadius, centerY, dotRadius, dotPaint)
                        x += dotRadius * 2f + dotGap
                    }
                    val paint = if (tok.bold) metricPaint else legendPaint
                    canvas.drawText(tok.text, x, baseline, paint)
                    x += paint.measureText(tok.text) + itemGap
                }
                y += legendLineH
            }
        }

        y += 6f * s
        val ellipsizedAttr = TextUtils.ellipsize(caption.attribution, attrPaint, contentWidth, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedAttr, padH, y - attrPaint.ascent(), attrPaint)

        return out
    }

    /** Composites [mapBitmap] with [caption] and saves it as a PNG under `cacheDir/exports/`. */
    fun writeSharePng(
        cacheDir: File,
        mapBitmap: Bitmap,
        caption: MapShareCaption,
        takenAtMs: Long = System.currentTimeMillis(),
    ): File {
        val dir = File(cacheDir, EXPORTS_DIR).apply { mkdirs() }
        val file = File(dir, fileName(takenAtMs))
        val composed = composeBitmap(mapBitmap, caption)
        try {
            file.outputStream().use { out ->
                check(composed.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG compression failed" }
            }
        } finally {
            composed.recycle()
        }
        return file
    }

    private fun lineHeight(paint: Paint): Float = paint.descent() - paint.ascent()
}
