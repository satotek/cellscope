package dev.satotek.cellscope.ui.overview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.CarrierComponent
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.model.ccLong
import dev.satotek.cellscope.data.model.ccSplit
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.LocalFabClearance
import dev.satotek.cellscope.ui.components.CellFreshness
import dev.satotek.cellscope.ui.components.LevelBar
import dev.satotek.cellscope.ui.components.MeasurementGrid
import dev.satotek.cellscope.ui.components.MeasurementValue
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.RatChip
import dev.satotek.cellscope.ui.components.RecRed
import dev.satotek.cellscope.ui.components.SimSummaries
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.fmt
import dev.satotek.cellscope.ui.components.fmtBw
import dev.satotek.cellscope.ui.components.fmtMhz
import dev.satotek.cellscope.ui.components.nrStatusLabel
import dev.satotek.cellscope.ui.components.tickingState
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.delay
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun OverviewScreen(
    s: Snapshot,
    history: HistoryWindow = HistoryWindow.EMPTY,
    /** The faint drawing behind the serving reading; some find it busy, so it can be turned off. */
    pattern: Boolean = true,
    capturing: Boolean = false,
    onShowAllCells: () -> Unit = {},
    onSelectSub: (Int) -> Unit = {},
    onEnterPip: () -> Unit = {},
    onTakeSnapshot: () -> Unit = {},
    recording: Boolean = false,
    /** Start of the active session, for the elapsed time on the record button. */
    recordingSince: Long? = null,
    onToggleRecording: () -> Unit = {},
    onSaveRecent: () -> Unit = {},
    /** Fixed wall-clock time for deterministic previews/tests; null reads the system clock. */
    nowMillis: Long? = null,
    layout: List<HomeCardSlot> = HomeLayout.DEFAULT,
    /** The serving cell's located site, for the compass; null until the site has an estimate. */
    site: SiteSummary? = null,
    /** Where the phone is, or was last seen when [hereFromLastFix]. */
    here: Pair<Double, Double>? = null,
    hereFromLastFix: Boolean = false,
    /** Home is being arranged: cards get grips and hide buttons, and the header becomes a Done bar. */
    editing: Boolean = false,
    onEditingChange: (Boolean) -> Unit = {},
    onLayoutChange: (List<HomeCardSlot>) -> Unit = {},
    options: HomeCardOptions = HomeCardOptions.DEFAULT,
    onOptionsChange: (HomeCardOptions) -> Unit = {},
) {
    val serving = s.serving
    val cc = s.root.physicalChannels

    // Whether each card has something to show now; a card without stays out of Home but keeps its
    // place in the editor.
    fun available(card: HomeCard): Boolean = when (card) {
        HomeCard.SIMS -> s.sims.size >= 2

        HomeCard.SERVING -> true

        HomeCard.STANDBY -> s.sims.size >= 2

        HomeCard.NETWORK -> true

        HomeCard.TICKER -> history.events.isNotEmpty()

        HomeCard.SITE -> site?.estimate != null && here != null

        // With nothing to list, the "CA" field under network details already says enough.
        HomeCard.CA -> cc.isNotEmpty() || s.secondaries.isNotEmpty()

        HomeCard.NEIGHBOURS -> serving != null
    }

    val body: @Composable (HomeCard, HomeCardOptions) -> Unit = { card, opts ->
        when (card) {
            HomeCard.SIMS -> SimSummaries(s, onSelectSub)
            HomeCard.SERVING -> ServingHero(serving, s, history, pattern, opts)
            HomeCard.STANDBY -> StandbySimCard(s, onSelectSub)
            HomeCard.NETWORK -> NetworkChips(s, opts.networkChips)
            HomeCard.TICKER -> EventTicker(history)
            HomeCard.SITE -> if (site != null && here != null) SiteCompassCard(site, here, hereFromLastFix)
            HomeCard.CA -> if (cc.isNotEmpty()) CarrierAggregationCard(cc, s.privilege, listOfNotNull(s.serving) + s.secondaries, s.guessedSecondaries) else SecondaryCard(s.secondaries)
            HomeCard.NEIGHBOURS -> NeighboursCard(s, onShowAllCells, opts.neighbourCount)
        }
    }

    val padding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalFabClearance.current)
    if (editing) {
        HomeEditList(layout, options, padding, ::available, body, onSave = { l, o ->
            onLayoutChange(l)
            onOptionsChange(o)
        }) { onEditingChange(false) }
        return
    }
    val haptics = LocalHapticFeedback.current
    val startEditing = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onEditingChange(true)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "header") { Header(s, capturing, onEnterPip, onTakeSnapshot, recording, recordingSince, onToggleRecording, onSaveRecent, nowMillis, onEdit = { onEditingChange(true) }) }
        for (slot in layout) {
            if (!slot.visible || !available(slot.card)) continue
            // CA and the ticker come and go with load and events; animating keeps the cards below from jumping.
            item(key = slot.card.id) { Box(Modifier.animateItem().onLongPressAnywhere(startEditing)) { body(slot.card, options) } }
        }
    }
}

/**
 * Home's cards as a reorderable list. Edits apply to a draft and are saved on Done (or back), so a
 * card dragged by mistake halfway down the page can be put back without Home redrawing under it.
 */
@Composable
private fun HomeEditList(
    layout: List<HomeCardSlot>,
    options: HomeCardOptions,
    padding: androidx.compose.foundation.layout.PaddingValues,
    available: (HomeCard) -> Boolean,
    body: @Composable (HomeCard, HomeCardOptions) -> Unit,
    onSave: (List<HomeCardSlot>, HomeCardOptions) -> Unit,
    onClose: () -> Unit,
) {
    var draft by remember { mutableStateOf(layout) }
    var draftOptions by remember { mutableStateOf(options) }
    var configuring by remember { mutableStateOf<HomeCard?>(null) }
    val finish = {
        onSave(draft, draftOptions)
        onClose()
    }
    BackHandler(onBack = finish)
    val list = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(list) { from, to ->
        val a = draft.indexOfFirst { it.card.id == from.key }
        val b = draft.indexOfFirst { it.card.id == to.key }
        if (a >= 0 && b >= 0) draft = HomeLayout.move(draft, a, b)
    }
    val shown = draft.filter { it.visible }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "edit_bar") {
            HomeEditBar(onReset = {
                draft = HomeLayout.DEFAULT
                draftOptions = HomeCardOptions.DEFAULT
            }, onDone = finish)
        }
        itemsIndexed(shown, key = { _, slot -> slot.card.id }) { i, slot ->
            ReorderableItem(reorder, key = slot.card.id) { dragging ->
                fun moveTo(j: Int) {
                    draft = HomeLayout.move(draft, draft.indexOf(slot), draft.indexOf(shown[j]))
                }
                EditableCard(
                    card = slot.card,
                    dragging = dragging,
                    onHide = { draft = HomeLayout.toggle(draft, slot.card) },
                    onConfigure = if (slot.card.configurable) ({ configuring = slot.card }) else null,
                    onMoveUp = if (i > 0) ({ moveTo(i - 1) }) else null,
                    onMoveDown = if (i < shown.lastIndex) ({ moveTo(i + 1) }) else null,
                    content = if (available(slot.card)) ({ body(slot.card, draftOptions) }) else null,
                )
            }
        }
        item(key = "hidden") {
            HiddenCards(draft.filterNot { it.visible }.map { it.card }) { card ->
                // Back at the end of the page, where it is easy to see and drag up.
                draft = draft.filterNot { it.card == card } + HomeCardSlot(card, true)
            }
        }
    }
    configuring?.let { card ->
        // Changes show at once on the card behind the sheet; like the layout, they save on Done.
        CardOptionsSheet(card, draftOptions, onChange = { draftOptions = it }) { configuring = null }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Header(s: Snapshot, capturing: Boolean, onEnterPip: () -> Unit, onTakeSnapshot: () -> Unit, recording: Boolean, recordingSince: Long?, onToggleRecording: () -> Unit, onSaveRecent: () -> Unit, nowMillis: Long?, onEdit: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    s.network.operatorName,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.text,
                )
                // The SIM label usually repeats the operator shown just above; only keep it when it differs.
                Text(
                    listOfNotNull(
                        (s.sim?.label ?: s.network.simOperator).takeIf { it != s.network.operatorName },
                        if (s.sim?.isDds == true) stringResource(R.string.sim_data_badge) else null,
                        s.network.plmn.takeIf { it != "—" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.textDim,
                )
            }
            Spacer(Modifier.width(8.dp))
            RecordButton(recording, recordingSince, onToggleRecording, nowMillis)
            if (recording) Spacer(Modifier.width(4.dp))
            IconButton(onClick = onTakeSnapshot, enabled = !capturing) {
                if (capturing) {
                    LoadingIndicator(Modifier.size(24.dp))
                } else {
                    Icon(Icons.Outlined.PhotoCamera, stringResource(R.string.snapshot_take), tint = Palette.textDim)
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.dashboard_actions), tint = Palette.textDim)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.dashboard_save_recent)) },
                        onClick = {
                            menuOpen = false
                            onSaveRecent()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Save, null) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pip_enter)) },
                        onClick = {
                            menuOpen = false
                            onEnterPip()
                        },
                        leadingIcon = { Icon(Icons.Outlined.PictureInPictureAlt, null) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.home_edit_title)) },
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Dashboard, null) },
                    )
                }
            }
        }
        UpdatedAgo(s.lastUpdate, nowMillis)
    }
}

/**
 * Recording is the one stateful action here, so it lives outside the overflow menu. Idle it is a
 * bare icon like its neighbours; only while recording does it gain a filled red container, so the
 * presence of a container itself reads as "recording" without relying on the screen frame alone.
 */
@Composable
private fun RecordButton(recording: Boolean, since: Long?, onToggle: () -> Unit, nowMillis: Long?) {
    if (!recording) {
        IconButton(onClick = onToggle) {
            Icon(Icons.Filled.FiberManualRecord, stringResource(R.string.dashboard_start_recording), tint = RecRed)
        }
        return
    }
    val elapsedMs = if (nowMillis != null && since != null) {
        (nowMillis - since).coerceAtLeast(0L)
    } else {
        tickingState(since, nextDelayMs = { 1_000L - it % 1_000L }) {
            since?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) } ?: 0L
        }.value
    }
    val stopLabel = stringResource(R.string.dashboard_stop_recording)
    Button(
        onClick = onToggle,
        modifier = Modifier.height(40.dp).semantics { contentDescription = stopLabel },
        colors = ButtonDefaults.buttonColors(containerColor = RecRed, contentColor = Color.White),
        contentPadding = PaddingValues(start = 14.dp, end = 16.dp),
    ) {
        Icon(Icons.Filled.Stop, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (since != null) formatElapsed(elapsedMs) else "REC", fontFamily = Numeric, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatElapsed(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val sec = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Age rather than a clock time: the timestamp changed every second and said less than "2 s ago". */
@Composable
private fun UpdatedAgo(lastUpdate: Long, nowMillis: Long?) {
    val now = nowMillis ?: tickingState { System.currentTimeMillis() }.value
    if (lastUpdate <= 0) return
    val age = ((now - lastUpdate) / 1000).coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (age < 10) Palette.good else Palette.fair))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.home_updated_ago, age.toInt()), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}

@Composable
fun CarrierAggregationCard(
    cc: List<CarrierComponent>,
    priv: PrivilegeLevel,
    serving: List<CellEntry> = emptyList(),
    guessed: Set<CellEntry> = emptySet(),
) {
    val total = cc.sumOf { it.dlKhz ?: 0 }
    val (nLte, nNr) = ccSplit(cc)
    Panel(title = "${stringResource(R.string.ca_title)} · ${ccLong(nLte, nNr)} · ${fmtBw(total)}", accent = Palette.lte) {
        CarrierStrip(cc)
        Spacer(Modifier.height(10.dp))
        // Two lines per carrier: identity on the first, numbers underneath. On one line a long NR
        // ARFCN pushed the details into the band label.
        cc.sortedByDescending { it.isPrimary }.forEachIndexed { i, c ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tag(if (c.isPrimary) "PCC" else "SCC$i", if (c.isPrimary) Palette.nr else Palette.lte)
                    Spacer(Modifier.width(8.dp))
                    RatChip(c.rat, c.rat.name, filled = false)
                    Spacer(Modifier.width(8.dp))
                    // The band gives way first on a narrow screen; the bandwidth is the figure people compare.
                    Text(
                        c.bandLabel,
                        fontFamily = Numeric,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Palette.rat(c.rat),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        // "100↓ 100↑ MHz" rather than repeating the unit, so n77 keeps room at 320dp.
                        listOfNotNull(c.dlKhz?.let { "${fmtBw(it).removeSuffix(" MHz")}↓" }, c.ulKhz?.let { "${fmtBw(it).removeSuffix(" MHz")}↑" })
                            .joinToString(" ", postfix = " MHz"),
                        modifier = Modifier.padding(start = 8.dp),
                        fontFamily = Numeric,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.text,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    listOfNotNull(caPci(c, serving, guessed), "ARFCN ${fmt(c.dlArfcn)}", c.dlFreqKhz?.let { "${it / 1000} MHz" } ?: c.frequencyRange).joinToString(" · "),
                    fontFamily = Numeric,
                    fontSize = 12.sp,
                    color = Palette.textDim,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The carriers side by side in frequency order, each as wide as its bandwidth, so the aggregate
 * reads at a glance. Spacing is by order, not to scale: LTE and NR sit gigahertz apart and a true
 * axis would shrink every carrier to a sliver.
 */
@Composable
private fun CarrierStrip(cc: List<CarrierComponent>) {
    val carriers = cc.filter { (it.dlKhz ?: 0) > 0 }.sortedBy { it.dlFreqKhz ?: Int.MAX_VALUE }
    if (carriers.isEmpty()) return
    Row(Modifier.fillMaxWidth().height(28.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        carriers.forEach { c ->
            val color = Palette.rat(c.rat)
            Box(
                Modifier.weight(c.dlKhz!!.toFloat()).fillMaxHeight().clip(RoundedCornerShape(50))
                    .background(color.copy(alpha = if (c.isPrimary) 0.55f else 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(c.bandLabel, fontFamily = Numeric, style = MaterialTheme.typography.labelSmall, color = if (c.isPrimary) Palette.bg else color, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
    }
}

@Composable
private fun SecondaryCard(cells: List<CellEntry>) {
    Panel(title = stringResource(R.string.dashboard_secondary), accent = Palette.lte) {
        cells.forEach { NeighbourRow(it) }
    }
}

/** Band, PCI and strength only; frequencies and quality figures live on the Cells tab. */
@Composable
fun NeighbourRow(c: CellEntry, delta: Int? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RatChip(c.rat, c.rat.name, filled = false)
            Spacer(Modifier.width(10.dp))
            Text(c.bandLabel, fontFamily = Numeric, fontWeight = FontWeight.Bold, color = Palette.rat(c.rat))
            Spacer(Modifier.width(10.dp))
            Text("PCI ${fmt(c.pci)}", fontFamily = Numeric, fontSize = 13.sp, color = Palette.textDim)
            Spacer(Modifier.weight(1f))
            Text(fmt(c.rsrp), fontFamily = Numeric, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge, color = Palette.rsrp(c.rsrp))
            Text(" dBm", style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            delta?.let { DeltaPill(it) }
        }
        Spacer(Modifier.height(6.dp))
        LevelBar(c.rsrp, -140, -44, Palette.rsrp(c.rsrp), Modifier.fillMaxWidth())
    }
}

/**
 * How far a neighbour is from the serving cell. A neighbour at or above serving is a handover
 * candidate, so that case gets the accent instead of the dim grey.
 */
@Composable
private fun DeltaPill(db: Int) {
    val color = if (db >= 0) Palette.accent else Palette.textDim
    Text(
        if (db > 0) "+$db" else "$db",
        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 1.dp),
        fontFamily = Numeric,
        style = MaterialTheme.typography.labelMedium,
        color = color,
    )
}

/** Some modems leave PCI out of PhysicalChannelConfig; the scanned cell matched to the carrier fills it in. */
private fun caPci(c: CarrierComponent, serving: List<CellEntry>, guessed: Set<CellEntry>): String {
    if (c.pci != null) return "PCI ${c.pci}"
    val cell = serving.firstOrNull { it.rat == c.rat && it.arfcn == c.dlArfcn && it.pci != null } ?: return "PCI —"
    return "PCI ${cell.pci}" + if (cell in guessed) "?" else ""
}
