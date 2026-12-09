package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.CellEventKind
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Outer corners of a group of blocks. The seams between blocks stay tight so a group reads as one
 * unit, the way M3 Expressive joins list items and button groups.
 */
val GroupOuter = 28.dp
val GroupInner = 6.dp

fun groupShape(top: Boolean, bottom: Boolean, outer: Dp = GroupOuter) = RoundedCornerShape(
    topStart = if (top) outer else GroupInner,
    topEnd = if (top) outer else GroupInner,
    bottomStart = if (bottom) outer else GroupInner,
    bottomEnd = if (bottom) outer else GroupInner,
)

/** The shape of item [index] in a vertical group of [count]: round at the ends, tight between. */
fun groupItemShape(index: Int, count: Int, outer: Dp = 20.dp) = groupShape(top = index == 0, bottom = index == count - 1, outer = outer)

@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, accent: Color? = null, padding: androidx.compose.ui.unit.Dp = 18.dp, titleTrailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(Palette.surface)
            .padding(padding),
    ) {
        if (title != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = if (padding == 0.dp) 16.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                if (accent != null) Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                if (accent != null) Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.textDim,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (titleTrailing != null) {
                    Spacer(Modifier.width(8.dp))
                    titleTrailing()
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        content()
    }
}

@Composable
fun Metric(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null, color: Color = Palette.text, big: Boolean = false) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontFamily = Numeric, fontWeight = FontWeight.SemiBold, fontSize = if (big) 26.sp else 17.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (unit != null) {
                Spacer(Modifier.width(3.dp))
                Text(unit, style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

@Composable
fun RatChip(rat: Rat, text: String = rat.label, filled: Boolean = true) {
    val c = Palette.rat(rat)
    Box(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .background(if (filled) c else c.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) { Text(text, fontFamily = Numeric, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, color = if (filled) Palette.bg else c) }
}

@Composable
fun Tag(text: String, color: Color = Palette.textDim, onClick: (() -> Unit)? = null) {
    Box(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .background(color.copy(alpha = 0.14f))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, fontFamily = Numeric, fontSize = 11.sp, color = color)
    }
}

/** Horizontal level bar: value mapped into [min,max]. */
@Composable
fun LevelBar(value: Int?, min: Int, max: Int, color: Color, modifier: Modifier = Modifier) {
    val f = if (value == null) 0f else ((value - min).toFloat() / (max - min)).coerceIn(0f, 1f)
    Box(modifier.height(6.dp).clip(RoundedCornerShape(3.dp)).background(Palette.outline)) {
        Box(Modifier.fillMaxWidth(f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
    }
}

@Composable
fun KeyValueRow(k: String, v: String, vColor: Color = Palette.text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(k, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        Text(v, fontFamily = Numeric, fontSize = 13.sp, color = vColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

fun fmt(v: Int?, suffix: String = ""): String = v?.let { "$it$suffix" } ?: "—"
fun fmt(v: Long?): String = v?.toString() ?: "—"
fun fmtMhz(v: Double?): String = v?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
fun fmtBw(khz: Int?): String = khz?.let { if (it % 1000 == 0) "${it / 1000} MHz" else "${it / 1000.0} MHz" } ?: "—"

/** [count] above one marks a run bouncing between the same two cells, shown with ⇄ and the flip count. */
@Composable
fun EventRow(e: CellEvent, count: Int = 1) {
    val fmtT = SimpleDateFormat("HH:mm:ss", Locale.US)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(fmtT.format(Date(e.t)), fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        Spacer(Modifier.width(8.dp))
        Tag(
            e.kind.code,
            when (e.kind) {
                CellEventKind.RAT -> Palette.wcdma
                CellEventKind.BAND -> Palette.lte
                else -> Palette.textDim
            },
        )
        Spacer(Modifier.width(8.dp))
        Text("${e.from.band} PCI ${fmt(e.from.pci)}", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.rat(e.from.rat))
        Text(if (count > 1) "  ⇄  " else "  →  ", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        Text("${e.to.band} PCI ${fmt(e.to.pci)}", fontFamily = Numeric, style = MaterialTheme.typography.bodySmall, color = Palette.rat(e.to.rat), fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        if (count > 1) {
            Tag("×$count", Palette.poor)
        } else {
            Text("${fmt(e.from.rsrp)}→${fmt(e.to.rsrp)}", fontFamily = Numeric, fontSize = 11.sp, color = Palette.textDim)
        }
    }
}
