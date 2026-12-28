package dev.satotek.cellscope.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.SnapshotState
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.snapshot.SnapshotWriter
import dev.satotek.cellscope.data.storage.LastFix
import dev.satotek.cellscope.ui.cells.CellsSection
import dev.satotek.cellscope.ui.cells.CellsTab
import dev.satotek.cellscope.ui.components.NavBall
import dev.satotek.cellscope.ui.components.NavBallClearance
import dev.satotek.cellscope.ui.components.NavBallItem
import dev.satotek.cellscope.ui.components.RecordingFrame
import dev.satotek.cellscope.ui.components.SaveRecentDialog
import dev.satotek.cellscope.ui.components.StartRecordingDialog
import dev.satotek.cellscope.ui.components.savedRangeMessage
import dev.satotek.cellscope.ui.hud.PipHud
import dev.satotek.cellscope.ui.map.MapScreen
import dev.satotek.cellscope.ui.more.MoreScreen
import dev.satotek.cellscope.ui.overview.HomeCard
import dev.satotek.cellscope.ui.overview.HomeCardOptions
import dev.satotek.cellscope.ui.overview.HomeLayout
import dev.satotek.cellscope.ui.overview.OverviewScreen
import dev.satotek.cellscope.ui.signal.SignalScreen
import dev.satotek.cellscope.ui.snapshot.SnapshotCaptureHost
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

private enum class Tab(@param:StringRes val labelRes: Int, val icon: ImageVector) {
    OVERVIEW(R.string.tab_home, Icons.Filled.CellTower),
    CELLS(R.string.tab_cells, Icons.AutoMirrored.Filled.ViewList),
    SIGNAL(R.string.tab_signal, Icons.AutoMirrored.Filled.ShowChart),
    MAP(R.string.tab_map, Icons.Outlined.Map),
    MORE(R.string.tab_more, Icons.Outlined.MoreHoriz),
}

/**
 * Extra bottom padding a scrolling screen needs so its last item can scroll clear of the floating
 * SIM selector. Zero whenever the selector is not shown, so screens need not know when it is.
 */
val LocalFabClearance = compositionLocalOf { 0.dp }

/** Content wider than this stops growing and centres: past it, cards of numbers only get sparser. */
private val MaxContentWidth = 840.dp

/**
 * Material's fade through for peer destinations: the old tab is gone before the new one grows in,
 * so two screens of similar cards never sit on top of each other. A plain cross-fade on the motion
 * scheme's effects spring settles in about 120ms, too quickly to read as a change of screen.
 */
private fun <S> AnimatedContentTransitionScope<S>.tabFadeThrough(): ContentTransform =
    (
        fadeIn(tween(210, delayMillis = 90, easing = LinearOutSlowInEasing)) +
            scaleIn(tween(210, delayMillis = 90, easing = LinearOutSlowInEasing), initialScale = 0.92f)
        ) togetherWith
        fadeOut(tween(90, easing = FastOutLinearInEasing))

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CellScopeRoot(
    vm: MainViewModel,
    onRequestPermissions: () -> Unit,
    permanentlyDenied: Boolean = false,
    onOpenSettings: () -> Unit = {},
    inPip: Boolean = false,
    onEnterPip: () -> Unit = {},
    onExit: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val recording by vm.recordingFlow.collectAsStateWithLifecycle()
    val activeSession by vm.activeSession.collectAsStateWithLifecycle()
    val recordingFrame by vm.recordingFrame.collectAsStateWithLifecycle()
    val snapshotState by vm.snapshotState.collectAsStateWithLifecycle()
    val snapshotRender by vm.snapshotRender.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var cellsSection by rememberSaveable { mutableStateOf(CellsSection.LIVE) }
    var openSite by rememberSaveable { mutableStateOf<String?>(null) }
    // The tab a site's page was opened from, when that was not the list it belongs to.
    var siteFrom by rememberSaveable { mutableStateOf<Int?>(null) }
    val cellsHolder = rememberSaveableStateHolder()
    // The map opened from a site's page leads back to it; opened from the bar it leaves the app.
    var mapFromCells by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(tab) { if (tab != Tab.MAP.ordinal) mapFromCells = false }
    BackHandler(enabled = mapFromCells && tab == Tab.MAP.ordinal) { tab = Tab.CELLS.ordinal }
    val closeSite = {
        siteFrom?.let {
            // The map forgets its selection when left, so it is told again what was being looked at.
            if (it == Tab.MAP.ordinal) vm.showOnMap(vm.mapPeriod.value, openSite)
            tab = it
        }
        siteFrom = null
        openSite = null
    }
    BackHandler(enabled = siteFrom != null && tab == Tab.CELLS.ordinal) { closeSite() }
    val showSite = { key: String ->
        siteFrom = tab
        openSite = key
        tab = Tab.CELLS.ordinal
    }
    val cellsReselected = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
    val selectTab = { i: Int ->
        if (i == tab && i == Tab.CELLS.ordinal) {
            if (openSite != null) openSite = null else cellsReselected.tryEmit(Unit)
        }
        siteFrom = null
        tab = i
    }
    val homeEditing by vm.homeEditing.collectAsStateWithLifecycle()
    // Settings can ask for the Home editor; follow it there, and drop it if the user leaves Home.
    LaunchedEffect(homeEditing) { if (homeEditing) tab = Tab.OVERVIEW.ordinal }
    LaunchedEffect(tab) { if (tab != Tab.OVERVIEW.ordinal) vm.setHomeEditing(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var switchHintShown by rememberSaveable { mutableStateOf(false) }
    val copyLabel = stringResource(R.string.snapshot_copy_image)
    val haptics = LocalHapticFeedback.current
    var showStartRecordingDialog by remember { mutableStateOf(false) }
    var showSaveRecentDialog by remember { mutableStateOf(false) }
    var pendingStartAt by remember { mutableStateOf<Long?>(null) }
    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        pendingStartAt?.let { startAt ->
            pendingStartAt = null
            vm.startRecordingFrom(startAt)
        }
        vm.onNotificationPermissionChanged()
    }

    val selectSub: (Int) -> Unit = { subId ->
        if (subId != state.sim?.subId) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            vm.setSelectedSub(subId)
            val label = state.sims.firstOrNull { it.subId == subId }?.label.orEmpty()
            val message = resources.getString(if (switchHintShown) R.string.sim_switched else R.string.sim_switched_first, label)
            switchHintShown = true
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        }
    }

    // Probe root once at startup; harmless if su is absent.
    LaunchedEffect(Unit) { vm.probeRoot() }
    LaunchedEffect(snapshotState) {
        when (val st = snapshotState) {
            is SnapshotState.Done -> {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                val result = snackbarHostState.showSnackbar(st.file.name, copyLabel, withDismissAction = true, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) {
                    val message = runCatching { SnapshotWriter.copyImage(context, st.file) }.fold(
                        { resources.getString(R.string.snapshot_copied) },
                        { resources.getString(R.string.snapshot_copy_failed) },
                    )
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                }
                vm.ackSnapshotState()
            }

            is SnapshotState.Error -> {
                haptics.performHapticFeedback(HapticFeedbackType.Reject)
                snackbarHostState.showSnackbar(st.msg)
                vm.ackSnapshotState()
            }

            else -> {}
        }
    }

    if (inPip) {
        val history by vm.history.collectAsStateWithLifecycle()
        val page by vm.hudPage.collectAsStateWithLifecycle()
        PipHud(state, history, page)
        return
    }

    val update by vm.update.collectAsStateWithLifecycle()
    // The installer's confirmation must come from a visible activity, so it is opened here rather
    // than from the broadcast that delivers it.
    val install by vm.install.collectAsStateWithLifecycle()
    val rootContext = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(install) {
        val pending = install as? dev.satotek.cellscope.data.update.InstallState.NeedsConfirmation ?: return@LaunchedEffect
        val _ = runCatching { rootContext.startActivity(pending.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        vm.installConfirmationShown()
    }
    val updateAvailable = update is dev.satotek.cellscope.data.update.UpdateState.Available
    // targetSdk 37 makes the app resizable and rotatable on large screens whatever it asks for, so
    // the bar becomes a rail when the window is wide enough instead of stretching along the bottom.
    val adaptive = currentWindowAdaptiveInfoV2()
    // The default keeps a bottom bar on a phone held sideways, where it takes a fifth of what little
    // height there is. Width is the one thing that window has plenty of.
    val shortAndWide = adaptive.windowSizeClass.let {
        it.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) &&
            !it.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    }
    val navType = if (shortAndWide) {
        NavigationSuiteType.WideNavigationRailCollapsed
    } else {
        NavigationSuiteScaffoldDefaults.navigationSuiteType(adaptive)
    }
    val navStyle by vm.navStyle.collectAsStateWithLifecycle()
    val navBallSide by vm.navBallSide.collectAsStateWithLifecycle()
    val ballAtStart = navBallSide == "start"
    // The ball replaces a bottom bar only; a rail on a wide window already leaves the content whole.
    val ballNav = navStyle == "ball" && navType in listOf(
        NavigationSuiteType.ShortNavigationBarCompact,
        NavigationSuiteType.ShortNavigationBarMedium,
        NavigationSuiteType.NavigationBar,
    )
    // The REC frame sits over every tab, since recording carries on whichever one is open.
    Box(Modifier.fillMaxSize()) {
        NavigationSuiteScaffold(
            containerColor = Palette.bg,
            navigationSuiteType = if (ballNav) NavigationSuiteType.None else navType,
            // The rail neither scrolls nor shrinks, and Top adds a fixed 44dp above the first item; on a
            // short window that is enough to push More off the bottom. Center drops that padding.
            navigationItemVerticalArrangement = if (shortAndWide) Arrangement.Center else Arrangement.Top,
            navigationItems = {
                Tab.entries.forEachIndexed { i, t ->
                    val label = stringResource(t.labelRes)
                    NavigationSuiteItem(
                        selected = tab == i,
                        onClick = { selectTab(i) },
                        // Each item lays itself out for a bar or a rail; it must be told which one it is in.
                        navigationSuiteType = navType,
                        icon = { Icon(t.icon, label) },
                        label = { Text(label) },
                        // A new release is announced on More, so the tab carries the dot that leads there.
                        badge = if (t == Tab.MORE && updateAvailable) ({ androidx.compose.material3.Badge() }) else null,
                    )
                }
            },
        ) {
            val fabShown = state.permissionsGranted && state.sims.size >= 2 &&
                // Home has its own SIM cards, so the selector would only duplicate them there.
                // The ledger covers every SIM, so there is nothing to select on it.
                (Tab.entries[tab] == Tab.SIGNAL || (Tab.entries[tab] == Tab.CELLS && cellsSection == CellsSection.LIVE && openSite == null))
            var fabHeightPx by remember { mutableIntStateOf(0) }
            // The selector's own height (it grows with font scale) plus the scaffold's 16dp FAB margin
            // and a gap, so the last card stops above it rather than under it.
            val simClearance: Dp = if (fabShown) with(LocalDensity.current) { fabHeightPx.toDp() } + 24.dp else 0.dp
            val fabClearance: Dp = if (ballNav) maxOf(simClearance, NavBallClearance) else simClearance
            Scaffold(
                containerColor = Palette.bg,
                // The ball owns one bottom corner, so the SIM selector takes the other.
                floatingActionButtonPosition = if (ballNav && !ballAtStart) FabPosition.Start else FabPosition.End,
                floatingActionButton = {
                    if (fabShown) {
                        Box(Modifier.onSizeChanged { fabHeightPx = it.height }) {
                            dev.satotek.cellscope.ui.components.SimSelector(state.sims, state.sim?.subId, selectSub)
                        }
                    }
                },
                snackbarHost = { SnackbarHost(snackbarHostState) },
            ) { pad ->
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = MaxContentWidth).fillMaxSize()) {
                            if (!state.permissionsGranted) {
                                Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(stringResource(R.string.perm_title), style = MaterialTheme.typography.titleLarge, color = Palette.text, textAlign = TextAlign.Center)
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        stringResource(R.string.perm_body),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Palette.textDim,
                                        textAlign = TextAlign.Center,
                                    )
                                    Spacer(Modifier.height(20.dp))
                                    if (permanentlyDenied) {
                                        Text(stringResource(R.string.perm_denied_forever), style = MaterialTheme.typography.bodySmall, color = Palette.poor, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(12.dp))
                                        Button(onClick = onOpenSettings, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.perm_open_settings)) }
                                    } else {
                                        Button(onClick = onRequestPermissions, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.perm_grant)) }
                                    }
                                }
                            } else {
                                AnimatedContent(
                                    targetState = Tab.entries[tab],
                                    transitionSpec = { tabFadeThrough() },
                                    label = "tab",
                                ) { shown ->
                                    CompositionLocalProvider(LocalFabClearance provides fabClearance) {
                                        when (shown) {
                                            Tab.OVERVIEW -> {
                                                val history by vm.history.collectAsStateWithLifecycle()
                                                val homePattern by vm.homePattern.collectAsStateWithLifecycle()
                                                val homeCards by vm.homeCards.collectAsStateWithLifecycle()
                                                val layout = remember(homeCards) { HomeLayout.parse(homeCards) }
                                                val homeCardOptions by vm.homeCardOptions.collectAsStateWithLifecycle()
                                                val cardOptions = remember(homeCardOptions) { HomeCardOptions.parse(homeCardOptions) }
                                                val siteShown = layout.any { it.card == HomeCard.SITE && it.visible }
                                                val sites by vm.siteSummaries.collectAsStateWithLifecycle()
                                                val servingSite = remember(siteShown, state.serving, sites) {
                                                    if (siteShown) SiteMapGeoJson.findServingSite(state.serving, sites) else null
                                                }
                                                // Indoors GPS may never fix; the last recorded fix still points the needle, flagged as old.
                                                val lastFix by produceState<LastFix?>(null, siteShown && servingSite != null && state.location == null) {
                                                    value = if (siteShown && servingSite != null && state.location == null) vm.latestFix() else null
                                                }
                                                OverviewScreen(
                                                    state,
                                                    history = history,
                                                    pattern = homePattern,
                                                    layout = layout,
                                                    site = servingSite,
                                                    onOpenSite = showSite,
                                                    here = state.location ?: lastFix?.let { it.lat to it.lon },
                                                    hereFromLastFix = state.location == null && lastFix != null,
                                                    capturing = snapshotState is SnapshotState.Capturing,
                                                    onShowAllCells = {
                                                        cellsSection = CellsSection.LIVE
                                                        tab = Tab.CELLS.ordinal
                                                    },
                                                    onSelectSub = selectSub,
                                                    onEnterPip = onEnterPip,
                                                    onTakeSnapshot = { vm.takeSnapshot() },
                                                    recording = recording,
                                                    recordingSince = activeSession?.takeIf { it.active }?.startT,
                                                    onToggleRecording = {
                                                        if (recording) {
                                                            haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                                                            vm.stopRecording()
                                                        } else {
                                                            showStartRecordingDialog = true
                                                        }
                                                    },
                                                    onSaveRecent = { showSaveRecentDialog = true },
                                                    editing = homeEditing,
                                                    onEditingChange = vm::setHomeEditing,
                                                    onLayoutChange = { vm.setHomeCards(HomeLayout.format(it)) },
                                                    options = cardOptions,
                                                    onOptionsChange = { vm.setHomeCardOptions(it.format()) },
                                                )
                                            }

                                            // Its search, filter and open page wait for the reader to come back from the map.
                                            Tab.CELLS -> cellsHolder.SaveableStateProvider("cells") {
                                                CellsTab(
                                                    vm = vm,
                                                    s = state,
                                                    section = cellsSection,
                                                    onSection = { cellsSection = it },
                                                    siteKey = openSite,
                                                    onOpenSite = { openSite = it },
                                                    onCloseSite = closeSite,
                                                    ownsBack = siteFrom == null,
                                                    reselected = cellsReselected,
                                                    onOpenMap = {
                                                        siteFrom = null
                                                        mapFromCells = true
                                                        tab = Tab.MAP.ordinal
                                                    },
                                                )
                                            }

                                            Tab.SIGNAL -> {
                                                val history by vm.history.collectAsStateWithLifecycle()
                                                val panels by vm.stackedPanels.collectAsStateWithLifecycle()
                                                val hintSeen by vm.signalHintSeen.collectAsStateWithLifecycle()
                                                SignalScreen(
                                                    state,
                                                    history,
                                                    panels,
                                                    vm::setStackedPanels,
                                                    showGestureHint = !hintSeen,
                                                    onGestureLearned = vm::markSignalHintSeen,
                                                )
                                            }

                                            Tab.MAP -> {
                                                val history by vm.history.collectAsStateWithLifecycle()
                                                MapScreen(vm, state, history, onOpenSite = showSite)
                                            }

                                            Tab.MORE -> MoreScreen(vm, state, onExit = onExit)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (showStartRecordingDialog) {
                        val alwaysRecord by vm.alwaysRecord.collectAsStateWithLifecycle()
                        StartRecordingDialog(
                            alwaysRecord = alwaysRecord,
                            loadPreview = vm::previewFrom,
                            onDismiss = { showStartRecordingDialog = false },
                            onStart = { startAt ->
                                showStartRecordingDialog = false
                                haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                                if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                                    vm.startRecordingFrom(startAt)
                                } else {
                                    // Start recording even if denied so background FGS still degrades gracefully.
                                    pendingStartAt = startAt
                                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                        )
                    }
                    if (showSaveRecentDialog) {
                        val alwaysRecord by vm.alwaysRecord.collectAsStateWithLifecycle()
                        SaveRecentDialog(
                            alwaysRecord = alwaysRecord,
                            loadPreview = vm::previewFrom,
                            onDismiss = { showSaveRecentDialog = false },
                            onSave = { startAt, endAt ->
                                showSaveRecentDialog = false
                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                scope.launch {
                                    val saved = vm.saveFrom(startAt, endAt)
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar(savedRangeMessage(resources, saved))
                                }
                            },
                        )
                    }
                    snapshotRender?.let { req ->
                        val mapImg = remember(req.map) { req.map?.asImageBitmap() }
                        SnapshotCaptureHost(
                            snapshot = req.snapshot,
                            map = mapImg,
                            takenAt = req.takenAt,
                            includeLocation = req.includeLocation,
                            includeDetails = req.includeDetails,
                            includeDevice = req.includeDevice,
                            lastSample = req.lastSample,
                            onCaptured = { vm.onSnapshotCaptured(it.asAndroidBitmap()) },
                            onFailed = { vm.onSnapshotFailed(it) },
                        )
                    }
                }
            }
        }
        if (ballNav && state.permissionsGranted) {
            NavBall(
                items = Tab.entries.map { NavBallItem(stringResource(it.labelRes), it.icon) },
                selected = tab,
                onSelect = selectTab,
                atStart = ballAtStart,
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
            )
        }
        RecordingFrame(visible = recording && recordingFrame)
    }
}
