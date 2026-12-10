package dev.satotek.cellscope.engine

import android.net.TrafficStats
import android.os.SystemClock
import dev.satotek.cellscope.data.Pinger
import dev.satotek.cellscope.data.location.LocationSource
import dev.satotek.cellscope.data.location.MotionTrigger
import dev.satotek.cellscope.data.location.StillnessGate
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.model.ccSplit
import dev.satotek.cellscope.data.model.withNrConnection
import dev.satotek.cellscope.data.root.RootProbe
import dev.satotek.cellscope.data.root.RootShell
import dev.satotek.cellscope.data.storage.MeasurementRepository
import dev.satotek.cellscope.data.storage.SampleRecord
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSource
import dev.satotek.cellscope.data.telephony.SimSummarySource
import dev.satotek.cellscope.data.telephony.TelephonySource
import dev.satotek.cellscope.data.visits.VisitedCellsSink
import dev.satotek.cellscope.engine.HistoryStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** The SIM list is event-driven; this is only the fallback re-read interval for a DDS switch. */
private const val SIM_REFRESH_MS = 10_000L

/**
 * How often standby SIMs are rescanned. Each scan wakes the modem for that SIM, so they are spaced
 * further apart than the selected SIM's; a camped standby SIM rarely changes faster than this.
 */
private const val STANDBY_SCAN_MS = 5_000L

/**
 * Root re-read with no screen open. It only feeds carrier counts and the NR state, whose
 * physical-channel evidence counts as current for 30 s, so a third of that keeps it fresh.
 */
private const val ROOT_BACKGROUND_MS = 10_000L

/**
 * Process-wide measurement engine owning telephony subscriptions, polling, traffic deltas, ping,
 * root probing, GPS updates, and the live [Snapshot] flow independently of the ViewModel layer.
 */
class SamplingEngine(
    private val simsRepo: SimSource,
    private val summaryMonitor: SimSummarySource,
    private val telephonyFactory: (Int) -> TelephonySource,
    private val locationSource: LocationSource,
    private val storage: MeasurementRepository,
    private val historyStore: HistoryStore,
    private val defaultDataSubId: () -> Int,
    private val defaultDataSlot: () -> Int?,
    private val pollIntervalMs: () -> Long,
    private val pingHost: () -> String,
    private val pingEnabled: () -> Boolean,
    private val gpsEnabled: () -> Boolean,
    private val gpsPauseWhenStill: () -> Boolean = { false },
    private val motionTrigger: MotionTrigger? = null,
    private val rootEnabled: () -> Boolean?,
    private val setRootEnabledPref: (Boolean) -> Unit,
    private val visits: VisitedCellsSink? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    private val mobileBytes: () -> Pair<Long, Long> = ::readMobileBytes,
    private val pingProbe: suspend (String) -> Double? = Pinger::probe,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    // Only the selected SIM requests scans; summary listeners are passive on all active SIMs.
    // subId is transient, so every process starts on the default data SIM.
    private val _selectedSub = MutableStateFlow(defaultDataSubId())
    val selectedSub: StateFlow<Int> = _selectedSub

    @Volatile private var repo = telephonyFactory(_selectedSub.value)

    // Whether an activity is on screen. Root probing reads display-only detail only while it is.
    private val uiVisible = MutableStateFlow(false)

    fun setUiVisible(visible: Boolean) {
        uiVisible.value = visible
    }

    // Someone looking at the map wants their position now, so stillness does not pause GPS then.
    @Volatile private var mapVisible = false

    fun setMapVisible(visible: Boolean) {
        mapVisible = visible
    }
    private val repoJobs = ArrayList<Job>()

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state

    private val _history = MutableStateFlow(historyStore.window(_selectedSub.value))
    val history: StateFlow<HistoryWindow> = _history

    private val visitSamples = Channel<Snapshot>(Channel.CONFLATED)

    private var pollJob: Job? = null
    private var rootJob: Job? = null
    private var pingJob: Job? = null
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastTrafficT = 0L
    private var lastSimRefresh = 0L
    private var lastStandbyScan = 0L

    @Volatile private var lastRtt: Double? = null

    private val stillness = StillnessGate()
    private var gpsRunning = false
    private var gpsPaused = false

    // The NR check compares cell timestamps with "now"; taking it from the injected clock keeps it testable.
    private fun Snapshot.nrChecked() = withNrConnection(elapsedRealtime() * 1_000_000L)

    /** Set once the user touches the selector: their pick then outranks a data-SIM change. */
    private var subPickedByUser = false

    init {
        historyStore.attach(storage::enqueue)
        bindRepoFlows()
        scope.launch { simsRepo.sims.collect { onSims(it) } }
        scope.launch { summaryMonitor.summaries.collect { summaries -> _state.update { it.copy(simSummaries = summaries) } } }
        if (visits != null) {
            scope.launch {
                visits.reload()
                for (sample in visitSamples) visits.observe(sample)
            }
        }
    }

    /** Starts persistent storage background jobs and hydrates the in-memory cache before [afterHydrate]. */
    fun startStorage(afterHydrate: (suspend () -> Unit)? = null) {
        storage.start {
            hydrateHistory()
            afterHydrate?.invoke()
        }
    }

    /** Loads the recent window from SQLite into [historyStore] and publishes it on [history]. */
    suspend fun hydrateHistory() {
        historyStore.hydrate(storage, nowMs = clock())
        _history.value = historyStore.window(_selectedSub.value)
    }

    fun hasPermissions(): Boolean = repo.hasPermissions()
    fun isPrivileged(): Boolean = repo.isPrivileged()
    fun allowedNetworkTypes(): Long? = repo.allowedNetworkTypes()
    fun setRatLock(mode: RatLock.Mode): String? = repo.setRatLock(mode)
    fun refreshTelephony() {
        scope.launch { repo.refresh() }
    }

    /** Not persisted. Ignored when [subId] is not in the active list. */
    fun setSelectedSub(subId: Int) {
        if (subId == _selectedSub.value) return
        if (_state.value.sims.none { it.subId == subId }) return
        subPickedByUser = true
        applySub(subId)
    }

    private fun onSims(list: List<SimInfo>) {
        if (repo.hasPermissions()) summaryMonitor.sync(list)
        // An empty list is also what arrives before permissions; keep history until a real list says otherwise.
        if (list.isNotEmpty()) historyStore.retain(list.map { it.subId }.toSet())
        val selected = _selectedSub.value
        // Switching the data SIM in Settings does not restart this process, so an app the user has
        // not steered would otherwise keep watching the SIM that was default when it launched.
        val dds = list.firstOrNull { it.isDds }
        if (!subPickedByUser && dds != null && dds.subId != selected) {
            _state.update { it.copy(sims = list) }
            applySub(dds.subId)
            return
        }
        val current = list.firstOrNull { it.subId == selected }
        if (current != null) {
            _state.update { it.copy(sims = list, sim = current) }
            return
        }
        val fallback = list.firstOrNull { it.isDds }?.subId
            ?: list.firstOrNull()?.subId
            ?: defaultDataSubId()
        _state.update { it.copy(sims = list) }
        if (fallback != repo.subId) {
            applySub(fallback)
        } else {
            _state.update { it.copy(sim = list.firstOrNull { s -> s.subId == fallback }) }
            _history.value = historyStore.window(fallback)
        }
    }

    private fun applySub(subId: Int) {
        val changed = repo.subId != subId
        val sim = _state.value.sims.firstOrNull { it.subId == subId }
        if (!changed) {
            _selectedSub.value = subId
            _state.update { it.copy(sim = sim) }
            return
        }
        // Rebind before emitting selectedSub so observers reacting to the change query the new repo.
        rebindRepo(subId)
        _selectedSub.value = subId
        // Each SIM keeps its own history, so the chart never stitches two SIMs into a fake handover.
        _history.value = historyStore.window(subId)
        _state.update {
            it.copy(
                cells = emptyList(),
                network = NetworkState(),
                sim = sim,
                root = it.root.copy(physicalChannels = emptyList(), physicalChannelsRaw = "", physicalChannelsSource = "", physicalChannelsReadAt = 0L, dataCalls = emptyList()),
            )
        }
        if (repo.hasPermissions()) repo.start()
    }

    private fun rebindRepo(subId: Int) {
        repo.stop()
        repoJobs.forEach { it.cancel() }
        repoJobs.clear()
        repo = telephonyFactory(subId)
        bindRepoFlows()
    }

    private fun bindRepoFlows() {
        val r = repo
        repoJobs += scope.launch { r.cells.collect { cells -> _state.update { it.copy(cells = cells).nrChecked() } } }
        repoJobs += scope.launch {
            r.network.collect { n ->
                _state.update {
                    val previous = it.network
                    val sameRadio = previous.dataNetworkType == n.dataNetworkType &&
                        previous.overrideNetworkType == n.overrideNetworkType
                    // Public callbacks do not carry the fields supplied by the root probe.
                    it.copy(
                        network = n.copy(
                            imsRegistered = n.imsRegistered ?: previous.imsRegistered,
                            imsTransport = n.imsTransport ?: previous.imsTransport,
                            nrAnchorPci = if (sameRadio) previous.nrAnchorPci else n.nrAnchorPci,
                        ),
                    ).nrChecked()
                }
            }
        }
        repoJobs += scope.launch {
            r.physicalChannels.collect { pcc ->
                if (r.physicalChannelCallbackActive) {
                    _state.update {
                        it.copy(root = it.root.copy(physicalChannels = pcc, physicalChannelsSource = "callback", physicalChannelsReadAt = elapsedRealtime()), privilege = PrivilegeLevel.PRIV_APP).nrChecked()
                    }
                }
            }
        }
    }

    /**
     * Phone 0 is the wrong guess on a device whose only active SIM sits in slot 1 (an eSIM keeps
     * its own phone), so fall back to the data SIM's slot rather than to zero.
     */
    private fun phoneId(): Int = _state.value.sim?.slotIndex
        ?: defaultDataSlot()
        ?: 0

    fun onPermissionsResult() {
        val ok = repo.hasPermissions()
        _state.update { it.copy(permissionsGranted = ok, privilege = if (repo.isPrivileged()) PrivilegeLevel.PRIV_APP else it.privilege) }
        if (ok) {
            simsRepo.start()
            summaryMonitor.sync(simsRepo.sims.value)
            repo.start()
            startPolling()
            if (gpsEnabled()) startLocation(fresh = true) else stopLocation()
            if (pingEnabled() && pingJob == null) startPing()
        }
    }

    /**
     * The HUD can start from a Quick Settings tile with no activity, which is what normally starts sampling.
     * Returns true when this call initiated sampling.
     */
    fun ensureSampling(): Boolean {
        if (pollJob != null) return false
        onPermissionsResult()
        return true
    }

    fun onPollIntervalChanged() {
        startPolling()
    }

    fun onPingEnabledChanged(on: Boolean) {
        if (on) {
            startPing()
        } else {
            pingJob?.cancel()
            pingJob = null
            lastRtt = null
        }
    }

    fun onGpsEnabledChanged(on: Boolean) {
        if (on) {
            if (repo.hasPermissions()) startLocation(fresh = true)
        } else {
            stopLocation()
            _state.update {
                it.copy(
                    location = null,
                    locationAccuracyM = null,
                    locationAltitudeM = null,
                    locationSpeedMps = null,
                    locationBearing = null,
                    locationHasBearing = false,
                )
            }
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            // Sample on a fixed clock, not on change events – StateFlow dedups identical cell lists.
            // Deadlines advance by the interval rather than sleeping a full interval after the work,
            // which stretched a 1 s cadence to 1.1–1.6 s whenever refresh or the main thread was slow.
            var deadline = elapsedRealtime()
            while (isActive) {
                // OnSubscriptionsChangedListener covers add/remove; this slow re-read only catches a
                // default-data-SIM switch, which the listener does not always report.
                val now = clock()
                if (now - lastSimRefresh >= SIM_REFRESH_MS) {
                    lastSimRefresh = now
                    simsRepo.refresh()
                }
                repo.refresh()
                if (_state.value.sims.size > 1 && now - lastStandbyScan >= maxOf(STANDBY_SCAN_MS, pollIntervalMs())) {
                    lastStandbyScan = now
                    summaryMonitor.refreshCells(except = repo.subId)
                }
                deadline += pollIntervalMs()
                val wait = deadline - elapsedRealtime()
                // Behind schedule (Doze, a long stall): restart the cadence instead of firing a burst.
                if (wait < 0) deadline = elapsedRealtime()
                delay(wait.coerceAtLeast(0L))
                onTick()
                gateGps()
            }
        }
    }

    private fun startPing() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                val t0 = clock()
                lastRtt = pingProbe(pingHost())
                delay((pollIntervalMs() - (clock() - t0)).coerceAtLeast(200L))
            }
        }
    }

    private fun onTick() {
        val s = _state.value
        val c = s.serving
        val now = clock()
        // NR SCC in NSA: the strongest NR cell that isn't the serving one.
        val nr = if (c?.rat == Rat.NR) {
            null
        } else {
            (s.secondaries + s.neighbours).filter { it.rat == Rat.NR }
                .let { l -> l.firstOrNull { it in s.secondaries } ?: l.firstOrNull() }
        }
        // Mobile throughput from TrafficStats deltas.
        val (rx, tx) = mobileBytes()
        var rxBps: Long? = null
        var txBps: Long? = null
        if (lastRx >= 0 && now > lastTrafficT) {
            val dt = (now - lastTrafficT) / 1000.0
            rxBps = ((rx - lastRx) * 8 / dt).toLong().coerceAtLeast(0)
            txBps = ((tx - lastTx) * 8 / dt).toLong().coerceAtLeast(0)
        }
        lastRx = rx
        lastTx = tx
        lastTrafficT = now
        val (ccLte, ccNr) = if (s.root.physicalChannels.isNotEmpty()) {
            ccSplit(s.root.physicalChannels)
        } else {
            val all = listOfNotNull(c) + s.secondaries
            all.count { it.rat != Rat.NR } to all.count { it.rat == Rat.NR }
        }
        val cc = (ccLte + ccNr).coerceAtLeast(1)
        val sample = SignalSample(
            t = now, rat = c?.rat ?: Rat.UNKNOWN, band = c?.bandLabel ?: "—", pci = c?.pci,
            rsrp = c?.rsrp, rsrq = c?.rsrq, sinr = c?.sinr,
            nrRsrp = nr?.rsrp, nrRsrq = nr?.rsrq, nrSinr = nr?.sinr, nrPci = nr?.pci,
            rxBps = rxBps, txBps = txBps, ccCount = cc, ccLte = ccLte, ccNr = ccNr,
            neighbours = (s.secondaries + s.neighbours).map { NbSample(it.rat, it.bandLabel, it.pci, it.arfcn, it.rsrp, it.rsrq, it.sinr) },
            rttMs = if (pingEnabled()) lastRtt else null,
            lat = s.location?.first, lon = s.location?.second, accM = s.locationAccuracyM,
        )
        val sub = repo.subId
        val record = SampleRecord.fromSnapshot(s, sample, subId = sub, slot = s.sim?.slotIndex, simLabel = s.sim?.label)
        historyStore.addRecord(sub, record, sample)
        // Standby SIMs get a signal-only sample so switching to one shows its recent past.
        // Throughput and ping are device-wide, so they are copied rather than left as gaps.
        s.sims.filter { it.subId != sub }.forEach { sim ->
            val sum = s.simSummaries[sim.subId] ?: return@forEach
            val passiveSample = SignalSample(
                t = now, rat = Rat.entries.firstOrNull { it.name == sum.rat } ?: Rat.UNKNOWN,
                band = sum.cell?.bandLabel ?: "—", pci = sum.cell?.pci, rsrp = sum.rsrp, rsrq = sum.rsrq, sinr = sum.sinr,
                nrRsrp = sum.nrRsrp, nrRsrq = sum.nrRsrq, nrSinr = sum.nrSinr,
                rxBps = rxBps, txBps = txBps, rttMs = sample.rttMs, passive = true, lat = sample.lat, lon = sample.lon, accM = sample.accM,
                neighbours = sum.neighbours.map { NbSample(it.rat, it.bandLabel, it.pci, it.arfcn, it.rsrp, it.rsrq, it.sinr) },
            )
            val passiveRecord = SampleRecord.fromPassive(
                sample = passiveSample,
                subId = sim.subId,
                slot = sim.slotIndex,
                simLabel = sim.label,
                accM = s.locationAccuracyM,
                cell = sum.cell,
                overrideType = sum.override,
                nrState = sum.nrState,
            )
            historyStore.addRecord(sim.subId, passiveRecord, passiveSample)
        }
        _history.value = historyStore.window(sub)
        _state.update { it.copy(lastUpdate = now, updateCount = it.updateCount + 1).nrChecked() }
        if (visits != null) visitSamples.trySend(_state.value)
    }

    fun flushStorage() = storage.flush()

    fun clearHistory() {
        historyStore.clear()
        _history.value = HistoryWindow.EMPTY
        scope.launch { storage.clearUnprotectedHistory() }
    }

    // ---- root -------------------------------------------------------------------------------

    fun probeRoot(onRootAvailable: (() -> Unit)? = null): Job = scope.launch {
        val ok = RootShell.available()
        _state.update { it.copy(root = it.root.copy(available = ok)) }
        if (ok) {
            applyRootEnabled(rootEnabled() != false)
            onRootAvailable?.invoke()
        } else {
            applyRootEnabled(false)
        }
    }

    fun setRootEnabled(on: Boolean) {
        setRootEnabledPref(on)
        applyRootEnabled(on)
    }

    fun applyRootEnabled(on: Boolean) {
        _state.update { it.copy(root = it.root.copy(enabled = on)) }
        rootJob?.cancel()
        if (!on) {
            _state.update {
                it.copy(
                    privilege = if (it.privilege == PrivilegeLevel.ROOT) PrivilegeLevel.NORMAL else it.privilege,
                    root = if (repo.physicalChannelCallbackActive) {
                        it.root
                    } else {
                        it.root.copy(physicalChannels = emptyList(), physicalChannelsSource = "", physicalChannelsReadAt = 0L)
                    },
                ).nrChecked()
            }
            return
        }
        rootJob = scope.launch {
            val props = RootProbe.modemProps()
            _state.update { it.copy(root = it.root.copy(modemProps = props)) }
            var n = 0
            while (isActive) {
                val detailed = uiVisible.value
                // With the privileged callback live, root only adds what the screens show.
                if (detailed || !repo.physicalChannelCallbackActive) probeRootOnce(detailed, readLog = detailed && n % 2 == 0)
                n++
                val wait = if (detailed) (pollIntervalMs() * 2).coerceAtLeast(2000L) else ROOT_BACKGROUND_MS
                // Opening a screen should not wait out a background interval.
                withTimeoutOrNull(wait) { uiVisible.first { it != detailed } }
            }
        }
    }

    private suspend fun probeRootOnce(detailed: Boolean, readLog: Boolean) {
        runCatching {
            val phoneId = phoneId()
            // The dump is hundreds of lines; parsing it on the main thread cost more than sampling.
            val (reg, log) = withContext(parseDispatcher) {
                RootProbe.telephonyRegistry(phoneId, detailed) to if (readLog) RootProbe.radioLog(phoneId = phoneId) else null
            }
            // The shell call outlived a SIM switch. Drop it instead of painting the other phone.
            if (phoneId() != phoneId) return@runCatching
            val updateChannels = !repo.physicalChannelCallbackActive && reg.channelsRaw != null
            _state.update {
                it.copy(
                    root = it.root.copy(
                        physicalChannels = if (updateChannels) reg.components else it.root.physicalChannels,
                        physicalChannelsSource = if (updateChannels) "root" else it.root.physicalChannelsSource,
                        physicalChannelsReadAt = if (updateChannels) elapsedRealtime() else it.root.physicalChannelsReadAt,
                        dataCalls = reg.dataCalls ?: it.root.dataCalls,
                        physicalChannelsRaw = reg.channelsRaw ?: "",
                        radioLog = log?.lines ?: it.root.radioLog,
                        lastError = null,
                    ),
                    network = it.network.copy(
                        imsRegistered = log?.imsTech?.let { t -> t >= 0 } ?: it.network.imsRegistered,
                        imsTransport = RootProbe.imsTechName(log?.imsTech) ?: it.network.imsTransport,
                        nrAnchorPci = log?.anchorNrPci ?: it.network.nrAnchorPci,
                    ),
                    privilege = if (it.privilege == PrivilegeLevel.PRIV_APP) it.privilege else PrivilegeLevel.ROOT,
                ).nrChecked()
            }
        }.onFailure { e -> _state.update { it.copy(root = it.root.copy(lastError = e.message)) } }
    }

    private fun startLocation(fresh: Boolean) {
        motionTrigger?.disarm()
        val now = elapsedRealtime()
        if (fresh) stillness.clear(now) else stillness.restart(now)
        gpsPaused = false
        gpsRunning = true
        locationSource.start { location ->
            stillness.onFix(location, elapsedRealtime())
            _state.update {
                it.copy(
                    location = location.coordinates,
                    locationAccuracyM = location.accuracyM,
                    locationAltitudeM = location.altitudeM,
                    locationSpeedMps = location.speedMps,
                    locationBearing = location.bearing,
                    locationHasBearing = location.hasBearing,
                )
            }
        }
    }

    private fun stopLocation() {
        motionTrigger?.disarm()
        locationSource.stop()
        gpsRunning = false
        gpsPaused = false
    }

    /**
     * Pauses GPS once the phone has stayed put (or found no fix) for a while, and resumes it on
     * motion or on a serving cell not seen at this spot. The motion sensor can miss a smooth ride,
     * and the cell is already read every tick, so it is a free second hint. The last fix stays on
     * the snapshot while paused: the phone has not left it.
     */
    private fun gateGps() {
        val trigger = motionTrigger ?: return
        val cell = _state.value.serving?.cellId
        when {
            gpsPaused -> if (mapVisible || !gpsPauseWhenStill() || stillness.isNewCell(cell)) startLocation(fresh = false)

            gpsRunning -> {
                stillness.onServingCell(cell)
                if (!mapVisible && gpsPauseWhenStill() && trigger.available && stillness.isStill(elapsedRealtime())) {
                    locationSource.stop()
                    gpsRunning = false
                    gpsPaused = true
                    trigger.arm { scope.launch { if (gpsPaused) startLocation(fresh = false) } }
                }
            }
        }
    }

    /** Stops all sampling loops, listeners, and flushes pending storage writes. */
    fun shutdown() {
        pollJob?.cancel()
        rootJob?.cancel()
        pingJob?.cancel()
        pollJob = null
        rootJob = null
        pingJob = null
        repoJobs.forEach { it.cancel() }
        repoJobs.clear()
        stopLocation()
        simsRepo.stop()
        summaryMonitor.stop()
        repo.stop()
        storage.shutdownAsync()
        scope.cancel()
    }
}

private fun readMobileBytes(): Pair<Long, Long> {
    val rx = TrafficStats.getMobileRxBytes()
    val tx = TrafficStats.getMobileTxBytes()
    return if (rx <= 0L) sysfsMobileBytes() else rx to tx
}

/** Fallback when TrafficStats reports nothing for mobile: sum the modem netdevs (Tensor = wwanN, others = rmnetN/ccmniN). */
private fun sysfsMobileBytes(): Pair<Long, Long> {
    var rx = 0L
    var tx = 0L
    File("/sys/class/net").listFiles()?.filter { it.name.startsWith("wwan") || it.name.startsWith("rmnet") || it.name.startsWith("ccmni") }?.forEach { d ->
        rx += runCatching { File(d, "statistics/rx_bytes").readText().trim().toLong() }.getOrDefault(0L)
        tx += runCatching { File(d, "statistics/tx_bytes").readText().trim().toLong() }.getOrDefault(0L)
    }
    return rx to tx
}
