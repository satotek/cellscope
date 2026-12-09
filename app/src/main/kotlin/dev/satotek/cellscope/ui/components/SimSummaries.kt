package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette

/**
 * One compact row of SIM tabs. The selected SIM's details already fill the serving card below, so
 * full cards here only repeated them and pushed that card down; what is left is what tells the
 * SIMs apart at a glance and which one carries data.
 */
@Composable
fun SimSummaries(s: Snapshot, onSelect: (Int) -> Unit) {
    // A connected group, like an M3 Expressive button group: tight inner corners join the SIMs
    // into one control, and the selected one is filled rather than outlined.
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        s.sims.forEachIndexed { i, sim ->
            val outer = 20.dp
            val inner = 6.dp
            val first = i == 0
            val last = i == s.sims.lastIndex
            val summary = s.simSummaries[sim.subId]
            val selected = s.sim?.subId == sim.subId
            val rsrp = summary?.rsrp
            Surface(
                modifier = Modifier.weight(1f).selectable(selected, role = Role.Tab, onClick = { onSelect(sim.subId) }),
                shape = RoundedCornerShape(
                    topStart = if (first) outer else inner,
                    bottomStart = if (first) outer else inner,
                    topEnd = if (last) outer else inner,
                    bottomEnd = if (last) outer else inner,
                ),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else Palette.surface,
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            sim.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) Palette.text else Palette.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (sim.isDds) {
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.accent))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.sim_data_badge), style = MaterialTheme.typography.labelSmall, color = Palette.accent)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            // The band comes from the registration, so a standby SIM shows where it is camped too.
                            listOfNotNull(
                                summary?.rat?.takeUnless { it == "UNKNOWN" },
                                summary?.cell?.bandLabel?.takeUnless { it == "—" },
                            ).joinToString(" ").ifEmpty { "—" },
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.textDim,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            rsrp?.let { "$it dBm" } ?: stringResource(R.string.cell_pending_short),
                            fontFamily = Numeric,
                            style = MaterialTheme.typography.labelLarge,
                            color = rsrp?.let { Palette.rsrp(it) } ?: Palette.textDim,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
