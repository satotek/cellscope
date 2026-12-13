package dev.satotek.cellscope.data.telephony

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.telephony.CellInfo
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.util.Log
import dev.satotek.cellscope.data.model.CellEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * What is known of one SIM without making it the selected one. Signal comes from the SIM's own
 * callbacks; cell detail comes from the scans [SimSummarySource.refreshCells] asks for, since a
 * standby SIM's CellInfo is otherwise refreshed only when some other app happens to ask.
 */
data class SimSummary(
    val subId: Int,
    val operator: String = "—",
    val rat: String = "UNKNOWN",
    val override: String = "NONE",
    val service: String = "—",
    val nrState: String = "UNKNOWN",
    val rsrp: Int? = null,
    val rsrq: Int? = null,
    val sinr: Int? = null,
    /** NSA: the NR leg reported alongside an LTE anchor. */
    val nrRsrp: Int? = null,
    val nrRsrq: Int? = null,
    val nrSinr: Int? = null,
    /**
     * The cell the SIM is registered on: the scanned entry, with PCI, TA and signal, while a recent
     * scan agrees with the registration, otherwise the identity ServiceState gives, without signal.
     * Null when out of service or when the OS withholds it (no location permission).
     */
    val cell: CellEntry? = null,
    /** Other cells from the last scan of this SIM, strongest first; empty until one comes back. */
    val neighbours: List<CellEntry> = emptyList(),
)

/** Passive per-SIM signal summaries the sampling engine stores for standby SIMs. */
interface SimSummarySource {
    val summaries: StateFlow<Map<Int, SimSummary>>
    fun sync(sims: List<SimInfo>)

    /** Asks the modem to rescan every SIM but [except], which the detailed repository already scans. */
    fun refreshCells(except: Int)
    fun stop()
}

class SimSummaryMonitor(
    private val context: Context,
    private val gnbBits: () -> Int = { CellMapper.DEFAULT_GNB_BITS },
) : SimSummarySource {
    private val _summaries = MutableStateFlow<Map<Int, SimSummary>>(emptyMap())
    override val summaries: StateFlow<Map<Int, SimSummary>> = _summaries
    private val listeners = mutableMapOf<Int, Pair<TelephonyManager, Listener>>()

    @SuppressLint("MissingPermission")
    override fun sync(sims: List<SimInfo>) {
        val ids = sims.map { it.subId }.toSet()
        listeners.keys.filter { it !in ids }.forEach { id ->
            listeners.remove(id)?.let { (tm, callback) -> val _ = runCatching { tm.unregisterTelephonyCallback(callback) } }
        }
        _summaries.update { it.filterKeys { id -> id in ids } }
        sims.filter { it.subId !in listeners }.forEach { sim ->
            val tm = context.getSystemService(TelephonyManager::class.java).createForSubscriptionId(sim.subId)
            val listener = Listener(sim.subId)
            _summaries.update { it + (sim.subId to SimSummary(sim.subId)) }
            runCatching {
                tm.registerTelephonyCallback(context.mainExecutor, listener)
                listeners[sim.subId] = tm to listener
                runCatching { tm.serviceState }.getOrNull()?.let(listener::onServiceStateChanged)
                runCatching { tm.signalStrength }.getOrNull()?.let(listener::onSignalStrengthsChanged)
            }.onFailure {
                val _ = runCatching { tm.unregisterTelephonyCallback(listener) }
                listeners.remove(sim.subId)
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun refreshCells(except: Int) {
        for ((subId, entry) in listeners) {
            val (tm, listener) = entry
            if (subId == except) {
                // Its scans now come from the detailed repository; a leftover would outlive its truth.
                listener.measured(emptyList())
                continue
            }
            runCatching {
                tm.requestCellInfoUpdate(
                    context.mainExecutor,
                    object : TelephonyManager.CellInfoCallback() {
                        override fun onCellInfo(cellInfo: MutableList<CellInfo>) = listener.measured(cellInfo.mapNotNull { CellMapper.map(it, gnbBits()) })
                        override fun onError(errorCode: Int, detail: Throwable?) {
                            val _ = Log.w(TAG, "standby requestCellInfoUpdate sub=$subId error=$errorCode", detail)
                        }
                    },
                )
            }.onFailure { val _ = Log.w(TAG, "standby requestCellInfoUpdate sub=$subId failed", it) }
        }
    }

    override fun stop() {
        listeners.values.forEach { (tm, callback) -> val _ = runCatching { tm.unregisterTelephonyCallback(callback) } }
        listeners.clear()
        _summaries.value = emptyMap()
    }

    private inner class Listener(private val subId: Int) :
        TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener,
        TelephonyCallback.ServiceStateListener,
        TelephonyCallback.DisplayInfoListener {
        private var rat = "UNKNOWN"
        private var override = "NONE"
        private var service = "—"
        private var operator = "—"
        private var lte: CellSignalStrengthLte? = null
        private var nr: CellSignalStrengthNr? = null
        private var endc: Boolean? = null
        private var available: Boolean? = null
        private var restricted: Boolean? = null
        private var cell: CellEntry? = null

        /** The registered cell when [lte] and [nr] last arrived. */
        private var signalCell: CellEntry? = null
        private var scanned: List<CellEntry> = emptyList()

        fun measured(cells: List<CellEntry>) {
            scanned = cells
            publish()
        }

        private fun publish() {
            if (listeners[subId]?.second !== this) return
            val inService = service == "IN_SERVICE"
            val lteRsrp = lte?.rsrp?.takeIf { it in -140..-43 }
            val nrRsrp = nr?.ssRsrp?.takeIf { it in -156..-31 }
            val lteRsrq = lte?.rsrq?.takeIf { it in -34..3 }
            val lteSinr = lte?.rssnr?.takeIf { it in -20..30 }
            val nrRsrq = nr?.ssRsrq?.takeIf { it in -43..20 }
            val nrSinr = nr?.ssSinr?.takeIf { it in -23..40 }
            val summary = when {
                !inService -> SimSummary(
                    subId,
                    operator,
                    rat,
                    override,
                    service,
                    NrConnection.state(rat, override, endc, available, restricted, inService = false),
                )

                rat == "NR" -> SimSummary(
                    subId, operator, rat, override, service,
                    NrConnection.state(rat, override, endc, available, restricted, inService = true),
                    nrRsrp, nrRsrq, nrSinr,
                )

                rat == "LTE" -> SimSummary(
                    subId, operator, rat, override, service,
                    NrConnection.state(rat, override, endc, available, restricted, inService = true),
                    lteRsrp, lteRsrq, lteSinr, nrRsrp, nrRsrq, nrSinr,
                )

                else -> SimSummary(
                    subId,
                    operator,
                    rat,
                    override,
                    service,
                    NrConnection.state(rat, override, endc, available, restricted, inService = true),
                )
            }
            val registration = cell.takeIf { inService }
            val (camped, others) = StandbyCells.merge(registration, scanned, SystemClock.elapsedRealtimeNanos())
            val filled = when (StandbyCells.signalSource(camped, registration, signalCell)) {
                StandbyCells.Signal.SCAN -> summary.copy(rsrp = camped?.rsrp, rsrq = camped?.rsrq, sinr = camped?.sinr)
                StandbyCells.Signal.CALLBACK -> summary
                StandbyCells.Signal.NONE -> summary.copy(rsrp = null, rsrq = null, sinr = null)
            }
            _summaries.update { it + (subId to filled.copy(cell = camped, neighbours = others)) }
        }

        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            rat = TelephonyRepository.networkTypeName(info.networkType)
            override = TelephonyRepository.overrideName(info.overrideNetworkType)
            publish()
        }
        override fun onServiceStateChanged(state: ServiceState) {
            service = when (state.state) {
                ServiceState.STATE_IN_SERVICE -> "IN_SERVICE"
                ServiceState.STATE_POWER_OFF -> "POWER_OFF"
                ServiceState.STATE_EMERGENCY_ONLY -> "EMERGENCY_ONLY"
                else -> "OUT_OF_SERVICE"
            }
            operator = try {
                state.operatorAlphaLong?.takeIf { it.isNotBlank() } ?: "—"
            } catch (_: SecurityException) {
                "—"
            }
            val raw = state.toString()
            fun flag(key: String) = Regex("$key\\s*=\\s*(true|false)").find(raw)?.groupValues?.get(1)?.toBoolean()
            endc = flag("isEnDcAvailable")
            available = flag("isNrAvailable")
            restricted = flag("isDcNrRestricted")
            cell = registeredCell(state)
            publish()
        }
        override fun onSignalStrengthsChanged(signal: SignalStrength) {
            lte = signal.cellSignalStrengths.filterIsInstance<CellSignalStrengthLte>().firstOrNull()
            nr = signal.cellSignalStrengths.filterIsInstance<CellSignalStrengthNr>().firstOrNull()
            signalCell = cell
            publish()
        }
    }

    private fun registeredCell(state: ServiceState): CellEntry? =
        state.wwanRegistration()?.cellIdentity?.let { CellMapper.registered(it, gnbBits()) }

    private companion object {
        const val TAG = "CellScope/SimSummary"
    }
}

/** Joins a standby SIM's registration with its latest scan. Pure, so the rules can be tested. */
internal object StandbyCells {
    /** NetMonster's cut-off too: a scan older than this no longer says where the SIM is. */
    const val MAX_AGE_NS = 20_000_000_000L

    /**
     * The scanned serving cell stands in for the registration only while it is the same cell, so a
     * handover since the scan shows the new cell, without signal, rather than the old one's figures.
     * With no registration to compare against (some modems omit it), the scan is taken as is.
     */
    fun merge(registration: CellEntry?, scanned: List<CellEntry>, nowNanos: Long): Pair<CellEntry?, List<CellEntry>> {
        val fresh = scanned.filter { it.timestampNanos <= 0 || nowNanos - it.timestampNanos <= MAX_AGE_NS }
        val serving = fresh.firstOrNull { it.registered && it.isPrimary } ?: fresh.firstOrNull { it.registered }
        val camped = when {
            serving == null -> registration
            registration == null || sameCell(registration, serving) -> serving
            else -> registration
        }
        val others = fresh.filter { it !== serving && !(it.registered && camped === registration) }
            .sortedByDescending { it.rsrp ?: -200 }
        return camped to others
    }

    enum class Signal { SCAN, CALLBACK, NONE }

    /**
     * Where a standby SIM's signal figures come from. A fresh scan of the camped cell is measured
     * now, so it wins. SignalStrength is otherwise all there is, but it only arrives on change and
     * names no cell: on a Pixel it held one figure for hours while the SIM moved through dozens of
     * cells. Once the registration has moved off the cell it arrived on, it is left out.
     */
    fun signalSource(camped: CellEntry?, registration: CellEntry?, signalCell: CellEntry?): Signal = when {
        camped != null && camped !== registration && camped.rsrp != null -> Signal.SCAN
        signalCell == null || registration == null || sameCell(signalCell, registration) -> Signal.CALLBACK
        else -> Signal.NONE
    }

    private fun sameCell(a: CellEntry, b: CellEntry): Boolean = when {
        a.rat != b.rat -> false
        a.cellId != null && b.cellId != null -> a.cellId == b.cellId
        else -> a.pci == b.pci && a.arfcn == b.arfcn
    }
}
