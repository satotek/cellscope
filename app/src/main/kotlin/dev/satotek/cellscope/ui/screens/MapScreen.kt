package dev.satotek.cellscope.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.replay.Track
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.TrackMap
import dev.satotek.cellscope.ui.snapshot.formatLocation
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette

/** Windows offered on the map. Longer than the charts' default: the map answers "where", not "when". */
private val MapWindows = listOf(5, 15, 60)

/**
 * The map as a screen of its own: the whole tab is the map, so one finger pans and pinches zoom
 * without fighting a scrolling page. What is being measured and where sits in a card on top.
 */
@Composable
fun MapScreen(vm: MainViewModel, s: Snapshot) {
    var minutes by rememberSaveable { mutableIntStateOf(MapWindows.last()) }
    var selectedT by remember { mutableStateOf<Long?>(null) }
    var showSites by rememberSaveable { mutableStateOf(false) }
    var overlayHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    val h = s.history
    val windowMs = minutes * 60_000L
    val latest = h.lastOrNull()?.t ?: 0L
    val vis = remember(h, windowMs) { h.filter { it.t >= latest - windowMs } }
    val points = remember(vis) { Track.points(vis) }
    val events = remember(s.events, vis) { s.events.filter { it.t >= (vis.firstOrNull()?.t ?: 0L) } }

    val visited by vm.visitedCells.collectAsStateWithLifecycle()
    val rawSites by vm.visitedSites.collectAsStateWithLifecycle()
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()
    val estimated = remember(visited, rawSites, gnbBits) { SiteSummaries.build(visited, rawSites, gnbBits).filter { it.estimate != null } }

    Box(Modifier.fillMaxSize()) {
        TrackMap(
            points, events, selectedT, onSelect = { selectedT = it },
            modifier = Modifier.fillMaxSize(),
            resetKey = s.sim?.subId to minutes,
            live = true,
            panWithOneFinger = true,
            topInset = overlayHeight,
        )
        Column(Modifier.fillMaxWidth().padding(12.dp).onSizeChanged { overlayHeight = with(density) { it.height.toDp() } }) {
            HeaderCard(s)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapWindows.forEach { m ->
                    FilterChip(selected = minutes == m, onClick = { minutes = m },
                        label = { Text(stringResource(R.string.signal_minutes, m)) }, colors = overlayChipColors())
                }
                if (estimated.isNotEmpty()) {
                    AssistChip(
                        onClick = { showSites = true },
                        label = { Text(stringResource(R.string.map_sites, estimated.size)) },
                        leadingIcon = { Icon(Icons.Outlined.CellTower, null) },
                        colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                }
            }
            if (points.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Panel { Text(stringResource(R.string.signal_map_empty), style = MaterialTheme.typography.bodySmall, color = Palette.textDim) }
            }
        }
    }

    selectedT?.let { t -> if (h.isNotEmpty()) SampleSheet(h, s.events, t, onDismiss = { selectedT = null }, live = true, liveEdgeMs = windowMs / 30) }
    if (showSites) SitesMapDialog(sites = estimated, onDismiss = { showSites = false })
}

/** Chips float on the map, so they need a filled ground to stay readable over any tile colour. */
@Composable
private fun overlayChipColors() = androidx.compose.material3.FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)

@Composable
private fun HeaderCard(s: Snapshot) {
    val c = s.serving
    Panel(padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    listOfNotNull(
                        s.network.operatorName.takeIf { it != "—" },
                        c?.let { it.rat.name.replace("NR", "5G NR") },
                        c?.bandLabel?.takeIf { it != "—" },
                        c?.pci?.let { "PCI $it" },
                    ).joinToString(" · ").ifEmpty { "—" },
                    style = MaterialTheme.typography.titleSmall, color = Palette.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(formatLocation(s.location, s.locationAccuracyM), fontFamily = Mono,
                    style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            Spacer(Modifier.width(12.dp))
            val rsrp = c?.rsrp
            Text(rsrp?.toString() ?: "—", fontFamily = Mono, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineMedium, color = Palette.rsrp(rsrp))
            Text(" dBm", style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        }
    }
}
