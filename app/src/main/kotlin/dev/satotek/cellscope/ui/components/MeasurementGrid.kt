package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette

data class MeasurementValue(
    val label: String,
    val value: String,
    val unit: String? = null,
    val color: Color = Color.Unspecified,
    val prominent: Boolean = false,
)

/** Keep complete values visible when accessibility text sizes leave less room per column. */
@Composable
fun MeasurementGrid(values: List<MeasurementValue>, preferredColumns: Int = 4) {
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Column count depends on available space, never on a changing measurement value.
        val minimumWidth = 72f * scale
        val fits = when {
            maxWidth.value >= preferredColumns * minimumWidth + (preferredColumns - 1) * 12 -> preferredColumns
            maxWidth.value >= 2 * minimumWidth + 12 -> 2
            else -> 1
        }
        val columns = balancedColumns(values.size, fits)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            values.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { item ->
                        val color = if (item.color == Color.Unspecified) Palette.text else item.color
                        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                            Text(item.label, style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
                            // Shrink a long value to fit its column rather than wrap it mid-word.
                            val size = if (item.prominent) 36.sp else 16.sp
                            BasicText(
                                item.value,
                                modifier = Modifier.heightIn(min = (if (item.prominent) 48f else 24f).times(scale).dp),
                                style = TextStyle(
                                    fontFamily = Numeric,
                                    fontFeatureSettings = "tnum",
                                    fontWeight = if (item.prominent) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = size,
                                    color = color,
                                ),
                                maxLines = 1,
                                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = size),
                            )
                            item.unit?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * One fewer column when that fills the last row better: five values in four columns left RSSI
 * alone on a second row, while three columns read as 3 + 2.
 */
internal fun balancedColumns(count: Int, fits: Int): Int {
    if (fits <= 2 || count <= fits) return fits
    fun gaps(c: Int) = (c - count % c) % c
    return if (gaps(fits - 1) < gaps(fits)) fits - 1 else fits
}
