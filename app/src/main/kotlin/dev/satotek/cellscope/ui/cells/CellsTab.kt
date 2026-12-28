package dev.satotek.cellscope.ui.cells

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.TrackDownsampler
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.storage.LastFix
import dev.satotek.cellscope.data.telephony.Carriers
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.ui.components.PagedContent
import dev.satotek.cellscope.ui.map.MapPeriod
import dev.satotek.cellscope.ui.map.SessionTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What the Cells tab lists: the cells in reach now, or everything ever connected to. */
enum class CellsSection { LIVE, SITES, CELLS }

private data class CellsPage(val site: String?)

/**
 * The Cells tab: cells in reach, and the ledger of sites and cells used before, with a page for
 * each site a level below.
 */
@Composable
fun CellsTab(
    vm: MainViewModel,
    s: Snapshot,
    section: CellsSection,
    onSection: (CellsSection) -> Unit,
    /** The site whose page covers the list, if any. */
    siteKey: String?,
    onOpenSite: (String) -> Unit,
    onCloseSite: () -> Unit,
    /** Whether back from a page leads to the list; otherwise the caller takes it elsewhere. */
    ownsBack: Boolean,
    /** The tab was tapped while already open: back to the top. */
    reselected: Flow<Unit>,
    onOpenMap: () -> Unit,
) {
    val sites by vm.siteSummaries.collectAsStateWithLifecycle()
    val cells by vm.visitedCells.collectAsStateWithLifecycle()
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()

    var cellKey by rememberSaveable { mutableStateOf<String?>(null) }
    var siteMap by rememberSaveable { mutableStateOf<String?>(null) }
    // Up here because a site's page takes the list out of composition, and back should find it as it was.
    val siteList = rememberLedgerState()
    val cellList = rememberLedgerState()
    val liveList = rememberLazyListState()
    val currentList by rememberUpdatedState(
        when (section) {
            CellsSection.LIVE -> liveList
            CellsSection.SITES -> siteList.list
            CellsSection.CELLS -> cellList.list
        },
    )
    LaunchedEffect(reselected) { reselected.collect { currentList.scrollToItem(0) } }

    val lastFix by produceState<LastFix?>(null, s.location == null) {
        value = if (s.location == null) vm.latestFix() else null
    }
    // To about 100 m, so distances and their order hold still while the phone does.
    val here = (s.location ?: lastFix?.let { it.lat to it.lon })?.let { (lat, lon) -> (lat * 1_000).roundToInt() / 1_000.0 to (lon * 1_000).roundToInt() / 1_000.0 }
    val appContext = LocalContext.current.applicationContext
    val carriersReady by produceState(Carriers.isLoaded) {
        if (!value) {
            withContext(Dispatchers.IO) { Carriers.of(appContext, "") }
            value = true
        }
    }
    // Days the map still has a track for; older ones are listed but lead nowhere.
    val mapDays by produceState(emptySet<Long>()) { value = vm.recordedDays() }
    val openDay = { t: Long, key: String? ->
        val day = SessionTrack.dayRange(t)
        val period = if (System.currentTimeMillis() in day) MapPeriod.Today else MapPeriod.Range(day.first, day.last)
        vm.showOnMap(period.encode(), key, at = t)
        cellKey = null
        onOpenMap()
    }
    val canOpenDay = { t: Long -> TrackDownsampler.startOfDayMs(t) in mapDays }

    val switcher: @Composable () -> Unit = {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            CellsSection.entries.forEachIndexed { i, it ->
                SegmentedButton(
                    selected = section == it,
                    onClick = { onSection(it) },
                    shape = SegmentedButtonDefaults.itemShape(i, CellsSection.entries.size),
                    icon = {},
                ) {
                    Text(
                        stringResource(
                            when (it) {
                                CellsSection.LIVE -> R.string.cells_section_live
                                CellsSection.SITES -> R.string.cells_section_sites
                                CellsSection.CELLS -> R.string.cells_section_cells
                            },
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    val page = CellsPage(siteKey)
    PagedContent(
        page = page,
        parent = if (siteKey != null && ownsBack) CellsPage(null) else null,
        depthOf = { if (it.site == null) 0 else 1 },
        onBack = onCloseSite,
        label = "cells",
    ) { shown ->
        val key = shown.site
        if (key != null) {
            val site = sites.firstOrNull { it.key == key }
            if (site != null) {
                SitePage(
                    vm = vm,
                    site = site,
                    cells = remember(key, cells, gnbBits) { SiteSummaries.cellsOf(key, cells, gnbBits) },
                    here = here,
                    onBack = onCloseSite,
                    onOpenCell = { cellKey = it },
                    onShowOnSiteMap = { siteMap = key },
                    canOpenDay = canOpenDay,
                    onOpenDay = { openDay(it, key) },
                )
            } else if (sites.isNotEmpty()) {
                // Deleted, or renumbered by a change of the gNB length.
                LaunchedEffect(key) { onCloseSite() }
            }
        } else {
            when (section) {
                CellsSection.LIVE -> {
                    val history by vm.history.collectAsStateWithLifecycle()
                    CellsScreen(s, history, cells, sites, gnbBits, onOpenSite = onOpenSite, switcher = switcher, listState = liveList)
                }

                CellsSection.SITES -> {
                    val rows = remember(sites, here) { Ledger.siteRows(sites, here) }
                    LedgerScreen(vm, section, siteList, rows, here != null, carriersReady, switcher, onOpenSite) { onOpenSite(it.key) }
                }

                CellsSection.CELLS -> {
                    val rows = remember(cells, sites, gnbBits, here) { Ledger.cellRows(cells, sites, gnbBits, here) }
                    LedgerScreen(vm, section, cellList, rows, here != null, carriersReady, switcher, onOpenSite) { cellKey = it.key }
                }
            }
        }
    }

    cellKey?.let { key ->
        val cell = cells.firstOrNull { it.key == key }
        if (cell != null) {
            val site = remember(cell, sites, gnbBits) { Ledger.cellRows(listOf(cell), sites, gnbBits, null).single().site }
            CellRecordSheet(
                vm = vm,
                cell = cell,
                site = site,
                // Already on its page: the button would lead back to where the sheet came from.
                onOpenSite = site?.takeIf { it.key != siteKey }?.let {
                    {
                        cellKey = null
                        onOpenSite(it.key)
                    }
                },
                canOpenDay = canOpenDay,
                onOpenDay = { openDay(it, site?.key) },
                onDismiss = { cellKey = null },
            )
        }
    }
    siteMap?.let { focus ->
        SitesMapDialog(
            sites = sites,
            initialSiteKey = focus,
            onOpenSite = {
                siteMap = null
                onOpenSite(it)
            },
            onDismiss = { siteMap = null },
        )
    }
}

@Composable
private fun rememberLedgerState(): LedgerState {
    val list = rememberLazyListState()
    val filter = rememberSaveable { mutableStateOf(LedgerFilter()) }
    val sort = rememberSaveable { mutableStateOf(LedgerSort.RECENT) }
    val query = rememberSaveable { mutableStateOf<String?>(null) }
    return remember(list, filter, sort, query) { LedgerState(list, filter, sort, query) }
}
