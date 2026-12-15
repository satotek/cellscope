package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun SelectedSitePanel(
    s: SiteSummary,
    distanceMeters: Double? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val est = s.estimate ?: return
    val methodText = stringResource(
        if (est.method == EstimationMethod.TA_MULTILATERATION) {
            R.string.visits_method_ta
        } else {
            R.string.visits_method_centroid
        },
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
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = Palette.textDim)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        if (distanceMeters != null) {
            KeyValueRow(
                stringResource(R.string.map_site_distance),
                SiteMapGeoJson.formatDistance(distanceMeters),
            )
        }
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
            KeyValueRow("PLMN / PCI", "${plmnWithCarrier(s.plmn)} · ${s.pcis.joinToString(", ")}")
        } else {
            KeyValueRow("PLMN", plmnWithCarrier(s.plmn))
        }
    }
}
