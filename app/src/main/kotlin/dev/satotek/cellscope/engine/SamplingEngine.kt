package dev.satotek.cellscope.engine

import android.net.TrafficStats
import android.os.SystemClock
import dev.satotek.cellscope.data.Pinger
import dev.satotek.cellscope.data.location.LocationReading
import dev.satotek.cellscope.data.location.LocationSource
import dev.satotek.cellscope.data.location.MotionTrigger
import dev.satotek.cellscope.data.location.PoorFixGate
import dev.satotek.cellscope.data.location.StillnessGate
import dev.satotek.cellscope.data.model.CellEntry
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
import kotlinx.coroutines.channels.BufferOverflow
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
import kotlin.math.abs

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
 * How long the platform may hold GPS fixes while the screen is off. The app then wakes once per
 * batch instead of every 2 s; samples wait for the fixes of their moment before they are stored.
 */
internal const val LOCATION_BATCH_MS = 30_000L

/** A sample waits at most this long for a fix after it; a late batch must not stall the history. */
internal const val MAX_PENDING_MS = 2 * LOCATION_BATCH_MS

/**
 * How far in time a fix may lie from a sample and still place it. Beyond this only a serving cell
 * seen at the fix's spot vouches for it; GPS can stop for hours while the phone travels.
 */
internal const val MAX_FIX_GAP_MS = MAX_PENDING_MS

/** Everything one tick measured, kept apart from the location until a fix near its time is known. */
private class Tick(
    val s: Snapshot,
    val wallMs: Long,
    val elapsedMs: Long,
    val subId: Int,
    val nr: CellEntry?,
    val rxBps: Long?,
    val txBps: Long?,
    val ccLte: Int,
    val ccNr: Int,
    val rttMs: Double?,
)

private class Fix(val elapsedMs: Long, val reading: LocationReading)

private class VisitInput(val s: Snapshot, val elapsedNanos: Long, val wallMs: Long)

/** Room for one batch of samples plus slack; visit upserts are quick, so it rarely fills. */
private const val VISIT_QUEUE = 128

/** Stands for the shown SIM before the SIM list has been read; no real subscription id is negative. */
private const val SHOWN_SIM_UNKNOWN = -1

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

    // With the screen off nobody watches the position move, so fixes may come in batches.
    private var screenOn = true

    fun setScreenOn(on: Boolean) {
        if (screenOn == on) return
        screenOn = on
        if (gpsRunning) requestLocation()
        // Whoever turned the screen on may open the history next; it should not lag behind.
        if (on) resolvePending(force = true)
    }

    private val batching: Boolean get() = !screenOn && !mapVisible

    private val pending = ArrayDeque<Tick>()
    private val fixes = ArrayDeque<Fix>()
    private val repoJobs = ArrayList<Job>()

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state

    private val _history = MutableStateFlow(historyStore.window(_selectedSub.value))
    val history: StateFlow<HistoryWindow> = _history

    // A batch resolves many samples at once; each still counts toward the visit ledger.
    private val visitSamples = Channel<VisitInput>(VISIT_QUEUE, BufferOverflow.DROP_OLDEST)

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
    private val fixQuality = PoorFixGate()
    private var gpsRunning = false
    private var gpsPaused = false

    /** When the newest fix was taken, on the elapsed clock; null before the first. */
    private var lastFixAt: Long? = null
    private var gpsLowPower = false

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
                for (v in visitSamples) visits.observe(v.s, v.elapsedNanos, v.wallMs)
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
        // An old fix, whether GPS is paused or just silent, is only stored while some SIM is still on
        // a cell seen at that spot. Otherwise the phone may have left unnoticed, and the samples
        // would put a whole journey at home; no position is better than that one.
        val fixRecent = lastFixAt?.let { elapsedRealtime() - it <= MAX_FIX_GAP_MS } == true
        val sampled = if (fixRecent || stillness.isHere(servingCells(s))) s else s.copy(location = null, locationAccuracyM = null)
        val tick = Tick(sampled, now, elapsedRealtime(), repo.subId, nr, rxBps, txBps, ccLte, ccNr, if (pingEnabled()) lastRtt else null)
        if (batching || pending.isNotEmpty()) {
            pending.addLast(tick)
            resolvePending(force = false)
        } else {
            commit(tick, null)
        }
        _state.update { it.copy(lastUpdate = now, updateCount = it.updateCount + 1).nrChecked() }
    }

    /**
     * Stores [tick] with [fix] as its position, or with the snapshot's own position when no fix
     * was matched. Keeping this separate from [onTick] lets a sample wait for a batched fix.
     */
    private fun commit(tick: Tick, fix: LocationReading?) {
        val s = if (fix == null) tick.s else tick.s.copy(location = fix.coordinates, locationAccuracyM = fix.accuracyM)
        val c = s.serving
        val now = tick.wallMs
        val nr = tick.nr
        val rxBps = tick.rxBps
        val txBps = tick.txBps
        val ccLte = tick.ccLte
        val ccNr = tick.ccNr
        val cc = (ccLte + ccNr).coerceAtLeast(1)
        val sample = SignalSample(
            t = now, rat = c?.rat ?: Rat.UNKNOWN, band = c?.bandLabel ?: "—", pci = c?.pci,
            rsrp = c?.rsrp, rsrq = c?.rsrq, sinr = c?.sinr,
            nrRsrp = nr?.rsrp, nrRsrq = nr?.rsrq, nrSinr = nr?.sinr, nrPci = nr?.pci,
            rxBps = rxBps, txBps = txBps, ccCount = cc, ccLte = ccLte, ccNr = ccNr,
            neighbours = (s.secondaries + s.neighbours).map { NbSample(it.rat, it.bandLabel, it.pci, it.arfcn, it.rsrp, it.rsrq, it.sinr) },
            rttMs = tick.rttMs,
            lat = s.location?.first, lon = s.location?.second, accM = s.locationAccuracyM,
        )
        val sub = tick.subId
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
        _history.value = historyStore.window(repo.subId)
        if (visits != null) visitSamples.trySend(VisitInput(s, tick.elapsedMs * 1_000_000L, now))
    }

    /**
     * Stores waiting samples in order, each with the fix nearest its time. A sample is held until a
     * fix taken after it is known, so the choice is not made on one side only; when GPS is off or
     * the wait runs past [MAX_PENDING_MS], or when [force]d, the closest fix so far is used.
     */
    private fun resolvePending(force: Boolean) {
        val now = elapsedRealtime()
        while (pending.isNotEmpty()) {
            val t = pending.first()
            val after = fixes.firstOrNull { it.elapsedMs >= t.elapsedMs }
            if (after == null && !force && gpsRunning && now - t.elapsedMs < MAX_PENDING_MS) break
            val before = fixes.lastOrNull { it.elapsedMs <= t.elapsedMs }
            // The last fix is kept for the next sample, so with GPS paused it could be hours old;
            // too far off, the sample keeps whatever its own tick decided instead.
            val nearest = listOfNotNull(before, after)
                .filter { abs(it.elapsedMs - t.elapsedMs) <= MAX_FIX_GAP_MS }
                .minByOrNull { abs(it.elapsedMs - t.elapsedMs) }
            commit(pending.removeFirst(), nearest?.reading)
        }
        // Only the last fix before the oldest waiting sample can still be chosen; older ones go.
        val oldest = pending.firstOrNull()?.elapsedMs ?: Long.MAX_VALUE
        while (fixes.size > 1 && fixes[1].elapsedMs <= oldest) fixes.removeFirst()
        if (pending.isEmpty() && !batching) fixes.clear()
    }

    fun flushStorage() {
        resolvePending(force = true)
        storage.flush()
    }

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
        fixQuality.reset(now)
        gpsLowPower = false
        gpsPaused = false
        gpsRunning = true
        requestLocation()
    }

    private fun requestLocation() {
        locationSource.start(if (batching) LOCATION_BATCH_MS else 0L, gpsLowPower) { location ->
            val at = location.atElapsedMs ?: elapsedRealtime()
            lastFixAt = maxOf(lastFixAt ?: at, at)
            stillness.onFix(location, at)
            fixQuality.onFix(location.accuracyM, at)
            if (batching || pending.isNotEmpty()) {
                fixes.addLast(Fix(at, location))
                resolvePending(force = false)
            }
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
        gpsLowPower = false
    }

    /**
     * Pauses GPS once the phone has stayed put (or found no fix) for a while, and resumes it on
     * motion or on a serving cell not seen at this spot. The motion sensor can miss a smooth ride,
     * and the cell is already read every tick, so it is a free second hint. The last fix stays on
     * the snapshot while paused: the phone has not left it.
     *
     * While running, GPS also drops to low power where it yields no usable fix ([PoorFixGate]).
     */
    private fun gateGps() {
        val trigger = motionTrigger
        val cells = servingCells(_state.value)
        when {
            gpsPaused -> if (mapVisible || !gpsPauseWhenStill() || stillness.isNewCell(cells)) startLocation(fresh = false)

            gpsRunning -> {
                stillness.onServingCells(cells)
                val now = elapsedRealtime()
                if (trigger != null && !mapVisible && gpsPauseWhenStill() && trigger.available && stillness.isStill(now)) {
                    locationSource.stop()
                    gpsRunning = false
                    gpsPaused = true
                    trigger.arm { scope.launch { if (gpsPaused) startLocation(fresh = false) } }
                    return
                }
                fixQuality.update(now)
                // Whoever chose "always on" or is watching the map wants GNSS even when it is poor.
                val lowPower = fixQuality.lowPower && !mapVisible && gpsPauseWhenStill()
                if (lowPower != gpsLowPower) {
                    gpsLowPower = lowPower
                    requestLocation()
                }
            }
        }
    }

    /** The serving cell of every SIM: the shown one from its own scan, the others from their summaries. */
    private fun servingCells(s: Snapshot): Map<Int, Long?> {
        val shown = s.sim?.subId ?: SHOWN_SIM_UNKNOWN
        val out = HashMap<Int, Long?>()
        for ((sub, sum) in s.simSummaries) if (sub != shown) out[sub] = sum.cell?.cellId
        out[shown] = s.serving?.cellId
        return out
    }

    /** Stops all sampling loops, listeners, and flushes pending storage writes. */
    fun shutdown() {
        resolvePending(force = true)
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
