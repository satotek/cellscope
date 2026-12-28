package dev.satotek.cellscope.ui.cells

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.telephony.Carrier
import dev.satotek.cellscope.data.telephony.Carriers
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.ui.LocalFabClearance
import dev.satotek.cellscope.ui.components.StructuredMigrationWarningPanel
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.components.groupItemShape
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val DISCOVERY_DAYS = 14

/** What the reader has set on one of the two lists; kept while a site's page or the map is open. */
internal class LedgerState(
    val list: LazyListState,
    val filter: MutableState<LedgerFilter>,
    val sort: MutableState<LedgerSort>,
    /** Null while the search field is closed. */
    val query: MutableState<String?>,
)

@Composable
internal fun ratColour(rat: String): Color = when (rat) {
    "NR" -> Palette.nr
    "LTE" -> Palette.lte
    "WCDMA" -> Palette.wcdma
    "GSM" -> Palette.gsm
    else -> Palette.textDim
}

/** The time for today, the date before that: enough to place a visit without a full timestamp. */
internal fun shortWhen(t: Long, now: Long = System.currentTimeMillis()): String {
    val at = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    val pattern = when {
        at.toLocalDate() == today.toLocalDate() -> "H:mm"
        at.year == today.year -> "M/d"
        else -> "yyyy/M/d"
    }
    return at.format(DateTimeFormatter.ofPattern(pattern))
}

internal fun clockTime(t: Long): String =
    Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("H:mm"))

/** Every site or cell ever connected to, to search, narrow and order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LedgerScreen(
    vm: MainViewModel,
    section: CellsSection,
    state: LedgerState,
    rows: List<LedgerRow>,
    hasPlace: Boolean,
    carriersReady: Boolean,
    switcher: @Composable () -> Unit,
    onOpenSite: (String) -> Unit,
    onOpen: (LedgerRow) -> Unit,
) {
    val isSites = section == CellsSection.SITES
    var filter by state.filter
    var sort by state.sort
    var query by state.query
    var showFilter by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showExport by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showMap by rememberSaveable { mutableStateOf(false) }
    val failed by vm.visitStoreFailed.collectAsStateWithLifecycle()
    val migration by vm.structuredMigrationState.collectAsStateWithLifecycle()

    val today = CellDay.dayOf(System.currentTimeMillis())
    // Without a position the order would be arbitrary, whatever the chip says.
    val effectiveSort = if (sort == LedgerSort.NEAR && !hasPlace) LedgerSort.RECENT else sort
    val shown = remember(rows, filter, query, effectiveSort, carriersReady) {
        Ledger.sort(Ledger.filter(rows, filter, query.orEmpty(), Carriers::peek), effectiveSort)
    }
    val sections = remember(shown, effectiveSort) { Ledger.sections(shown, effectiveSort) }
    val foundOpen by vm.ledgerFindsOpen.collectAsStateWithLifecycle()
    val found = remember(rows, today) { Ledger.discoveries(rows, today, DISCOVERY_DAYS) }
    // A new order or filter is read from its top.
    var settled by remember { mutableStateOf(Triple(filter, effectiveSort, query)) }
    LaunchedEffect(filter, effectiveSort, query) {
        val now = Triple(filter, effectiveSort, query)
        if (settled != now) state.list.scrollToItem(0)
        settled = now
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        state = state.list,
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalFabClearance.current),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.tab_cells), style = MaterialTheme.typography.headlineLarge, color = Palette.text)
                    Text(
                        if (isSites) {
                            pluralStringResource(R.plurals.visits_sites_count, rows.size, shown.size, rows.size, rows.count { it.site?.estimate != null })
                        } else {
                            pluralStringResource(R.plurals.cells_count, rows.size, shown.size, rows.size)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.textDim,
                    )
                }
                IconButton(onClick = { query = if (query == null) "" else null }) {
                    Icon(if (query != null) Icons.Filled.Close else Icons.Filled.Search, stringResource(R.string.visits_search), tint = Palette.textDim)
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.MoreVert, stringResource(R.string.ledger_menu), tint = Palette.textDim)
                    }
                    DropdownMenu(showMenu, onDismissRequest = { showMenu = false }) {
                        if (isSites) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.visits_site_map)) },
                                leadingIcon = { Icon(Icons.Outlined.Map, null) },
                                enabled = shown.any { it.site?.estimate != null },
                                onClick = {
                                    showMenu = false
                                    showMap = true
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.visits_export_sites)) },
                            leadingIcon = { Icon(Icons.Outlined.FileDownload, null) },
                            enabled = shown.isNotEmpty(),
                            onClick = {
                                showMenu = false
                                showExport = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.ledger_about)) },
                            leadingIcon = { Icon(Icons.Outlined.Info, null) },
                            onClick = {
                                showMenu = false
                                showAbout = true
                            },
                        )
                    }
                }
            }
        }
        item(key = "switcher") { switcher() }
        if (query != null) {
            item(key = "search") {
                OutlinedTextField(
                    query.orEmpty(),
                    { query = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.visits_search)) },
                )
            }
        }
        if (failed) item(key = "failed") { Text(stringResource(R.string.visits_failed), color = Palette.poor) }
        if (migration.failedVisits.isNotEmpty()) item(key = "migration") { StructuredMigrationWarningPanel(migration.failedVisits) }
        if (rows.isNotEmpty()) {
            item(key = "found") {
                DiscoveryCard(found, today, isSites, foundOpen, onFold = { vm.setLedgerFindsOpen(!foundOpen) }, selected = filter.foundOn) { filter = filter.copy(foundOn = it.takeIf { d -> d != filter.foundOn }) }
            }
            item(key = "filters") {
                FilterRow(filter, sort, hasPlace, onFilter = { filter = it }, onSort = { sort = it }, onOpenSheet = { showFilter = true })
            }
        }
        sections.forEach { (day, part) ->
            if (day != null) {
                stickyHeader(key = "day:$day") {
                    Text(
                        "${dayHeading(day, today)} · ${part.size}",
                        style = MaterialTheme.typography.titleSmall,
                        color = Palette.textDim,
                        modifier = Modifier.fillMaxWidth().background(Palette.bg).padding(top = 12.dp, bottom = 6.dp),
                    )
                }
            }
            itemsIndexed(part, key = { _, r -> r.key }) { i, r ->
                LedgerRowItem(r, effectiveSort, CellDay.dayOf(r.firstSeen) == today, groupItemShape(i, part.size)) { onOpen(r) }
            }
        }
        if (shown.isEmpty()) {
            item(key = "empty") {
                Column {
                    Text(
                        stringResource(
                            when {
                                rows.isEmpty() -> R.string.visits_empty
                                isSites -> R.string.visits_sites_empty
                                else -> R.string.cells_filter_empty
                            },
                        ),
                        color = Palette.textDim,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    if (filter.active) TextButton(onClick = { filter = LedgerFilter() }) { Text(stringResource(R.string.ledger_clear)) }
                }
            }
        }
    }

    if (showFilter) {
        ModalBottomSheet(
            onDismissRequest = { showFilter = false },
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
            containerColor = Palette.bg,
        ) { FilterSheet(rows, filter, matching = shown.size) { filter = it } }
    }
    if (showExport) ExportDialog(shown, isSites, onDismiss = { showExport = false })
    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text(stringResource(R.string.ledger_about)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.visits_scope))
                    Text(stringResource(R.string.visits_sites_disclaimer))
                }
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text(stringResource(R.string.close)) } },
        )
    }
    if (showMap) {
        SitesMapDialog(
            sites = shown.mapNotNull { it.site },
            onOpenSite = {
                showMap = false
                onOpenSite(it)
            },
            onDismiss = { showMap = false },
        )
    }
}

@Composable
private fun dayHeading(day: Long, today: Long): String = when (day) {
    today -> stringResource(R.string.map_period_today)

    today - 1 -> stringResource(R.string.map_period_yesterday)

    else -> {
        val date = LocalDate.ofEpochDay(day)
        val pattern = if (date.year == LocalDate.ofEpochDay(today).year) "M/d (E)" else "yyyy/M/d (E)"
        date.format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
    }
}

/**
 * New finds a day over the last two weeks; a bar narrows the list to that day's. Folded, only the
 * counts stay.
 */
@Composable
private fun DiscoveryCard(
    found: List<Int>,
    today: Long,
    isSites: Boolean,
    open: Boolean,
    onFold: () -> Unit,
    selected: Long?,
    onPick: (Long) -> Unit,
) {
    val date = remember { DateTimeFormatter.ofPattern("M/d") }
    val max = found.max().coerceAtLeast(1)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(20.dp)).background(Palette.surface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.clickable(
                role = Role.Button,
                onClickLabel = stringResource(if (open) R.string.panel_fold else R.string.panel_unfold),
                onClick = onFold,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (isSites) R.string.ledger_found_sites else R.string.ledger_found_cells),
                style = MaterialTheme.typography.titleSmall,
                color = Palette.text,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.ledger_found_counts, found.last(), found.takeLast(7).sum()),
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.textDim,
            )
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.padding(start = 6.dp).size(20.dp), tint = Palette.textDim)
        }
        if (!open) return@Column
        Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            found.forEachIndexed { i, n ->
                val day = today - (found.size - 1 - i)
                val label = stringResource(R.string.ledger_found_day, LocalDate.ofEpochDay(day).format(date), n)
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .clickable(enabled = n > 0 || selected == day, role = Role.Button) { onPick(day) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight(if (n == 0) 0.04f else (n / max.toFloat()).coerceAtLeast(0.1f))
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                when {
                                    n == 0 -> Palette.outline
                                    selected == null || selected == day -> Palette.accent
                                    else -> Palette.accent.copy(alpha = 0.35f)
                                },
                            ),
                    )
                }
            }
        }
        Row {
            Text(
                LocalDate.ofEpochDay(today - (found.size - 1)).format(date),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.textDim,
                modifier = Modifier.weight(1f),
            )
            Text(stringResource(R.string.map_period_today), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
        }
    }
}

private val LedgerSort.label: Int
    get() = when (this) {
        LedgerSort.RECENT -> R.string.ledger_sort_recent
        LedgerSort.NEAR -> R.string.ledger_sort_near
        LedgerSort.STRONGEST -> R.string.ledger_sort_strongest
        LedgerSort.VISITS -> R.string.ledger_sort_visits
        LedgerSort.NEWEST -> R.string.ledger_sort_newest
    }

private val LedgerStatus.label: Int
    get() = when (this) {
        LedgerStatus.ESTIMATED -> R.string.ledger_estimated
        LedgerStatus.ALMOST -> R.string.ledger_almost
        LedgerStatus.NOTED -> R.string.ledger_noted
    }

@Composable
private fun FilterRow(
    filter: LedgerFilter,
    sort: LedgerSort,
    hasPlace: Boolean,
    onFilter: (LedgerFilter) -> Unit,
    onSort: (LedgerSort) -> Unit,
    onOpenSheet: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SortChip(
            current = sort,
            choices = LedgerSort.entries.map { it to stringResource(it.label) },
            enabled = { it != LedgerSort.NEAR || hasPlace },
            onPick = onSort,
        )
        filter.foundOn?.let { day ->
            FilterChip(
                selected = true,
                onClick = { onFilter(filter.copy(foundOn = null)) },
                label = { Text(stringResource(R.string.ledger_found_on, LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("M/d")))) },
                trailingIcon = { Icon(Icons.Filled.Close, null, Modifier.size(16.dp)) },
            )
        }
        FilterChip(
            selected = filter.sheetCount > 0,
            onClick = onOpenSheet,
            label = { Text(if (filter.sheetCount > 0) stringResource(R.string.ledger_filter_count, filter.sheetCount) else stringResource(R.string.ledger_filter)) },
        )
        LedgerStatus.entries.forEach {
            FilterChip(
                selected = it in filter.status,
                onClick = { onFilter(filter.copy(status = filter.status.toggled(it))) },
                label = { Text(stringResource(it.label)) },
            )
        }
    }
}

/** The order of a list, at the head of its chips; it opens a menu, unlike the filters after it. */
@Composable
internal fun <T> SortChip(current: T, choices: List<Pair<T, String>>, enabled: (T) -> Boolean = { true }, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = false,
            onClick = { open = true },
            label = { Text(choices.first { it.first == current }.second) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) },
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            choices.forEach { (value, name) ->
                DropdownMenuItem(
                    text = { Text(name, color = if (value == current) Palette.accent else Palette.text) },
                    enabled = enabled(value),
                    onClick = {
                        open = false
                        onPick(value)
                    },
                )
            }
        }
    }
}

private fun <T> Set<T>.toggled(v: T): Set<T> = if (v in this) this - v else this + v

@Composable
private fun FilterSheet(rows: List<LedgerRow>, filter: LedgerFilter, matching: Int, onFilter: (LedgerFilter) -> Unit) {
    val carriers = remember(rows) {
        val named = rows.groupingBy { it.plmn }.eachCount().entries.groupBy { Carriers.peek(it.key) ?: Carrier.unknown(it.key) }
        named.map { (carrier, plmns) -> carrier to plmns.sumOf { it.value } }.sortedByDescending { it.second }
    }
    val rats = remember(rows) { Ledger.counts(rows) { listOf(it.rat) } }
    val bands = remember(rows) { Ledger.counts(rows) { r -> r.bands.filter { it.isNotBlank() && it != "—" } } }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ledger_filter), style = MaterialTheme.typography.titleLarge, color = Palette.text)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.ledger_matching, matching), color = Palette.textDim, modifier = Modifier.weight(1f))
            TextButton(onClick = { onFilter(filter.copy(carriers = emptySet(), rats = emptySet(), bands = emptySet())) }, enabled = filter.sheetCount > 0) {
                Text(stringResource(R.string.ledger_clear))
            }
        }
        FilterGroup(R.string.map_site_carriers, carriers.map { (c, n) -> Triple(c.key, "${c.flag} ${c.name}".trim(), n) }, filter.carriers) {
            onFilter(filter.copy(carriers = filter.carriers.toggled(it)))
        }
        FilterGroup(R.string.map_site_rats, rats.map { (r, n) -> Triple(r, r, n) }, filter.rats) { onFilter(filter.copy(rats = filter.rats.toggled(it))) }
        FilterGroup(R.string.ledger_bands, bands.map { (b, n) -> Triple(b, b, n) }, filter.bands) { onFilter(filter.copy(bands = filter.bands.toggled(it))) }
    }
}

@Composable
private fun FilterGroup(title: Int, choices: List<Triple<String, String, Int>>, selected: Set<String>, onToggle: (String) -> Unit) {
    if (choices.isEmpty()) return
    Text(stringResource(title), style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (key, name, n) ->
            FilterChip(selected = key in selected, onClick = { onToggle(key) }, label = { Text("$name  $n") })
        }
    }
}

/** Two lines a row; the small figure under the RSRP is the one the list is ordered by. */
@Composable
private fun LedgerRowItem(r: LedgerRow, sort: LedgerSort, isNew: Boolean, shape: Shape, onOpen: () -> Unit) {
    val colour = ratColour(r.rat)
    val cell = r.cell
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Palette.surface)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.cells_open_details), onClick = onOpen)
            .padding(end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(32.dp).clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp)).background(colour))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (cell != null) "${cell.band} · PCI ${fmt(cell.pci)}" else r.site?.title.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isNew) Tag("NEW", Palette.accent)
            }
            val site = r.site
            val sub = if (cell != null) {
                listOfNotNull(Carriers.peek(r.plmn)?.name ?: r.plmn, site?.title, cell.note.takeIf { it.isNotBlank() })
            } else {
                val progress = site?.takeIf { it.estimate == null && it.observationCount > 0 }
                    ?.let { stringResource(R.string.ledger_progress, it.observationCount, SiteLocationEstimator.MIN_OBSERVATIONS) }
                listOfNotNull(
                    Carriers.peek(r.plmn)?.name ?: r.plmn,
                    r.bands.joinToString("/").takeIf { it.isNotEmpty() },
                    progress,
                    site?.note?.takeIf { it.isNotBlank() },
                )
            }
            Text(sub.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Palette.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(fmt(r.bestRsrp), fontFamily = Numeric, fontWeight = FontWeight.SemiBold, color = Palette.rsrp(r.bestRsrp))
            Text(
                when (sort) {
                    // Without an estimate it is the way to where the site was strongest, not to the site.
                    LedgerSort.NEAR -> r.distanceM?.let {
                        val d = SiteMapGeoJson.formatDistance(it)
                        if (r.site?.estimate != null) d else stringResource(R.string.ledger_about_distance, d)
                    } ?: "—"

                    LedgerSort.VISITS -> stringResource(R.string.ledger_visits, r.visits)

                    // The date is in the heading above.
                    LedgerSort.NEWEST -> clockTime(r.firstSeen)

                    LedgerSort.RECENT -> clockTime(r.lastSeen)

                    else -> shortWhen(r.lastSeen)
                },
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
        }
    }
}
