package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The site picked on a map. With [compact] it opens as two lines, leaving the map and its controls
 * in sight, and a tap unfolds the rest.
 */
@Composable
internal fun SelectedSitePanel(
    s: SiteSummary,
    distanceMeters: Double? = null,
    onDismiss: (() -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val est = s.estimate ?: return
    var expanded by rememberSaveable { mutableStateOf(!compact) }
    val methodText = stringResource(
        if (est.method == EstimationMethod.TA_MULTILATERATION) {
            R.string.visits_method_ta
        } else {
            R.string.visits_method_centroid
        },
    )
    val radius = "±${est.confidenceRadiusM.roundToInt()} m"
    val fold = if (compact) {
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = stringResource(if (expanded) R.string.panel_fold else R.string.panel_unfold),
        ) { expanded = !expanded }
    } else {
        Modifier
    }
    Panel(padding = 14.dp) {
        Row(fold.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.title, style = MaterialTheme.typography.titleSmall, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        s.bands.ifEmpty { listOf(s.rat) }.joinToString("/"),
                        distanceMeters?.let { SiteMapGeoJson.formatDistance(it) },
                        radius,
                    ).joinToString(" · "),
                    fontFamily = Numeric,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (compact) {
                Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess, null, tint = Palette.textDim)
            }
            if (onOpen != null) TextButton(onClick = onOpen) { Text(stringResource(R.string.site_open_short)) }
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = Palette.textDim)
                }
            }
        }
        if (!expanded) return@Panel
        Spacer(Modifier.height(4.dp))
        if (distanceMeters != null) {
            KeyValueRow(stringResource(R.string.map_site_distance), SiteMapGeoJson.formatDistance(distanceMeters))
        }
        KeyValueRow(stringResource(R.string.visits_site_coords), String.format(Locale.US, "%.5f, %.5f", est.lat, est.lon))
        KeyValueRow(stringResource(R.string.visits_site_method), "$methodText · $radius")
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
