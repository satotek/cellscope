package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette

@Composable
internal fun ChartPanel(
    title: String,
    unit: String,
    now: Int?,
    color: Color,
    hasNr: Boolean,
    nrNow: Int?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    servingColor: Color = Palette.lte,
    chart: @Composable () -> Unit,
) {
    Panel(modifier = modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                if (subtitle != null) {
                    Text(subtitle, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.text)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Legend(servingColor, stringResource(R.string.signal_serving))
                        if (hasNr) Legend(Palette.nr, "NR SCC")
                    }
                }
            }
            if (subtitle == null) {
                if (hasNr) {
                    Metric("NR", fmt(nrNow), unit = unit, color = Palette.nr)
                    Spacer(Modifier.width(16.dp))
                }
                Text(fmt(now), fontFamily = Mono, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, color = color)
                Text(" $unit", style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(top = 10.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        chart()
    }
}
