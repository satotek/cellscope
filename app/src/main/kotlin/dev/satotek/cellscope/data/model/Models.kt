package dev.satotek.cellscope.data.model

import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSummary

/** Radio access technology of a cell. */
enum class Rat(val label: String) { NR("5G NR"), LTE("LTE"), WCDMA("WCDMA"), GSM("GSM"), TDSCDMA("TD-SCDMA"), UNKNOWN("?") }

/**
 * One measured cell (serving or neighbour). All values are nullable because
 * Android reports CellInfo.UNAVAILABLE (Int.MAX_VALUE) for anything the modem
 * did not fill in – we normalise those to null at the boundary.
 */
data class CellEntry(
    val rat: Rat,
    val registered: Boolean,
    val isPrimary: Boolean, // CONNECTION_PRIMARY_SERVING on API 28+
    val isSecondary: Boolean, // CONNECTION_SECONDARY_SERVING (SCC in CA)
    val mcc: String?,
    val mnc: String?,
    val operator: String?,
    val cellId: Long?, // LTE ECI / NR NCI / WCDMA CID
    val gnbOrEnb: Long?, // derived: eNB id (ECI >> 8) / gNB id
    val sectorId: Int?, // derived: ECI & 0xFF
    val pci: Int?, // LTE/NR physical cell id, WCDMA PSC
    val tac: Int?, // TAC / LAC
    val arfcn: Int?, // EARFCN / NRARFCN / UARFCN / ARFCN
    val bands: List<Int>,
    val bandwidthKhz: Int?,
    val dlMhz: Double?, // derived from ARFCN
    val ulMhz: Double?,
    // Signal
    val rssi: Int?,
    val rsrp: Int?,
    val rsrq: Int?,
    val sinr: Int?,
    val cqi: Int?,
    val ta: Int?, // timing advance (LTE) / micros (NR)
    val csiRsrp: Int?,
    val csiRsrq: Int?,
    val csiSinr: Int?,
    val level: Int, // 0..4
    val asuLevel: Int?,
    val timestampNanos: Long,
) {
    val bandLabel: String get() = when {
        bands.isEmpty() -> "—"
        rat == Rat.NR -> bands.joinToString("/") { "n$it" }
        rat == Rat.LTE -> bands.joinToString("/") { "B$it" }
        else -> bands.joinToString("/")
    }

    /** Estimated distance from TA: LTE TA unit = 78.12 m; GSM bit period ≈ 553.85 m; NR reports microseconds (c/2 ≈ 150 m/µs). */
    val taDistanceMeters: Double? get() = ta?.let {
        when (rat) {
            Rat.NR -> it * 150.0
            Rat.LTE -> it * 78.12
            Rat.GSM -> it * 553.85
            else -> null
        }
    }
}

/** One carrier component reported through PhysicalChannelConfig (privileged / dumpsys). */
data class CarrierComponent(
    val status: String, // PrimaryServing / SecondaryServing / Unknown
    val rat: Rat,
    val band: Int?,
    val dlArfcn: Int?,
    val ulArfcn: Int?,
    val dlKhz: Int?,
    val ulKhz: Int?, // cell bandwidth
    val dlFreqKhz: Int?,
    val ulFreqKhz: Int?,
    val pci: Int?,
    val frequencyRange: String?, // LOW / MID / HIGH / MMWAVE (NR)
    val contextIds: List<Int>,
) {
    val isPrimary get() = status.startsWith("Primary")
    val bandLabel get() = band?.let { if (rat == Rat.NR) "n$it" else "B$it" } ?: "—"
}

/** Non-cell state that comes from ServiceState / TelephonyDisplayInfo. */
data class NetworkState(
    val serviceState: String = "—",
    val dataNetworkType: String = "—",
    val overrideNetworkType: String = "NONE", // NR_NSA / NR_ADVANCED / LTE_CA / LTE_ADVANCED_PRO
    val nrState: String = "—", // live radio evidence or advertised availability
    val nrStateSource: String = "",
    val nrAnchorPci: Int? = null,
    val nrFrequencyRange: String = "—",
    val isEnDcAvailable: Boolean? = null,
    val isNrAvailable: Boolean? = null,
    val isDcNrRestricted: Boolean? = null,
    val vopsSupported: Boolean? = null,
    val usingCarrierAggregation: Boolean? = null,
    val cellBandwidthsKhz: List<Int> = emptyList(),
    val roaming: Boolean = false,
    val operatorName: String = "—",
    val simOperator: String = "—",
    val plmn: String = "—",
    val dataState: String = "—",
    val dataActivity: String = "—",
    val imsRegistered: Boolean? = null,
    val imsTransport: String? = null,
    val voNrEnabled: Boolean? = null,
    val callState: String = "IDLE",
    val rawServiceState: String = "",
) {
    /**
     * Why no serving cell can appear, when the modem has said so. Without it an out-of-service
     * phone reads as "still loading", and for a measurement app "no coverage here" is a result.
     */
    val noService: NoService? get() = when (serviceState) {
        "OUT_OF_SERVICE" -> NoService.OUT_OF_SERVICE
        "EMERGENCY_ONLY" -> NoService.EMERGENCY_ONLY
        "POWER_OFF" -> NoService.RADIO_OFF
        else -> null
    }
}

enum class NoService { OUT_OF_SERVICE, EMERGENCY_ONLY, RADIO_OFF }

/** Time-series sample for the chart. Serving-cell metrics plus the NR SCC (NSA) and throughput. */
data class SignalSample(
    val t: Long,
    val rat: Rat,
    val band: String,
    val pci: Int?,
    val rsrp: Int?,
    val rsrq: Int?,
    val sinr: Int?,
    val nrRsrp: Int? = null,
    val nrRsrq: Int? = null,
    val nrSinr: Int? = null,
    val nrPci: Int? = null,
    val rxBps: Long? = null,
    val txBps: Long? = null,
    val ccCount: Int = 1, // total component carriers (LTE + NR), kept for statistics
    val ccLte: Int = 0,
    val ccNr: Int = 0,
    val neighbours: List<NbSample> = emptyList(),
    val rttMs: Double? = null, // null = no probe yet, -1.0 = timeout / loss
    /** Standby SIM: signal from passive callbacks only, so no PCI, band, neighbours or CA. */
    val passive: Boolean = false,
    /** Where the device was; null without a location fix. Lets the live history be drawn on a map. */
    val lat: Double? = null,
    val lon: Double? = null,
    /** The fix's horizontal accuracy in metres; a Wi-Fi or cell fix indoors is often 100 m or worse. */
    val accM: Float? = null,
)

/** Compact per-neighbour measurement kept in every sample for the neighbour time-series. */
data class NbSample(val rat: Rat, val band: String, val pci: Int?, val arfcn: Int?, val rsrp: Int?, val rsrq: Int?, val sinr: Int?) {
    val key get() = "$band/$pci"
}

/** One PDN / data call parsed from dumpsys telephony.registry (root). */
data class DataCall(
    val apnName: String,
    val apn: String,
    val types: String,
    val state: String,
    val transport: String,
    val networkType: String,
    val iface: String?,
    val addresses: List<String>,
    val dns: List<String>,
    val pcscf: List<String>,
    val mtu: Int?,
    val qos: String?,
    val failCause: String?,
    val netId: Int?,
)

/** Rolling latency statistics over the visible window. */
data class PingStats(val sent: Int, val lost: Int, val min: Double?, val avg: Double?, val max: Double?, val jitter: Double?) {
    val lossPct get() = if (sent == 0) 0.0 else lost * 100.0 / sent
}

/** A serving-cell change detected between two consecutive samples. */
data class CellEvent(val t: Long, val from: SignalSample, val to: SignalSample) {
    val kind: CellEventKind get() = when {
        from.rat != to.rat -> CellEventKind.RAT
        from.band != to.band -> CellEventKind.BAND
        else -> CellEventKind.HANDOVER
    }
}

/** What changed between two samples. [code] is the text stored and exported. */
enum class CellEventKind(val code: String) { HANDOVER("HO"), BAND("BAND"), RAT("RAT") }

/**
 * Immutable view of one SIM's retained chart history and cell-change events.
 * Equality uses [version] (strictly monotonic per store mutation) so StateFlow conflation and
 * Compose `remember` keys run in O(1) instead of comparing thousands of samples element-by-element.
 */
class HistoryWindow(
    val samples: List<SignalSample> = emptyList(),
    val events: List<CellEvent> = emptyList(),
    val version: Long = 0L,
) {
    val lastSample: SignalSample? get() = samples.lastOrNull()

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is HistoryWindow &&
                version == other.version &&
                samples.size == other.samples.size &&
                events.size == other.events.size &&
                (version != 0L || (samples == other.samples && events == other.events))
            )

    override fun hashCode(): Int =
        if (version != 0L) {
            version.hashCode()
        } else {
            31 * samples.hashCode() + events.hashCode()
        }

    override fun toString(): String =
        "HistoryWindow(samples=${samples.size}, events=${events.size}, version=$version)"

    companion object {
        val EMPTY = HistoryWindow()
    }
}

/** Everything that requires root. */
data class RootState(
    val available: Boolean? = null, // null = not probed yet
    val enabled: Boolean = false,
    val physicalChannels: List<CarrierComponent> = emptyList(),
    val physicalChannelsRaw: String = "",
    val radioLog: List<String> = emptyList(),
    val modemProps: Map<String, String> = emptyMap(),
    val dataCalls: List<DataCall> = emptyList(),
    val lastError: String? = null,
    val physicalChannelsSource: String = "",
    val physicalChannelsReadAt: Long = 0L,
)

enum class PrivilegeLevel { NORMAL, ROOT, PRIV_APP }

data class Snapshot(
    val cells: List<CellEntry> = emptyList(),
    val network: NetworkState = NetworkState(),
    val root: RootState = RootState(),
    val privilege: PrivilegeLevel = PrivilegeLevel.NORMAL,
    val permissionsGranted: Boolean = false,
    val lastUpdate: Long = 0L,
    val updateCount: Long = 0L,
    val location: Pair<Double, Double>? = null,
    val locationAccuracyM: Float? = null,
    val locationAltitudeM: Double? = null,
    val locationSpeedMps: Float? = null,
    val locationBearing: Float? = null,
    val locationHasBearing: Boolean = false,
    /** Subscription currently being observed. Null until the active-SIM list has been read. */
    val sim: SimInfo? = null,
    val sims: List<SimInfo> = emptyList(),
    val simSummaries: Map<Int, SimSummary> = emptyMap(),
) {
    val serving: CellEntry? get() = cells.firstOrNull { it.isPrimary } ?: cells.firstOrNull { it.registered }

    private val scc by lazy { SecondaryCells.match(cells, root.physicalChannels) }
    val secondaries: List<CellEntry> get() = scc.cells

    /** Secondaries picked by strength among several cells on the carrier's ARFCN, not by PCI. */
    val guessedSecondaries: Set<CellEntry> get() = scc.guessed
    val neighbours: List<CellEntry> get() = cells.filter { !it.registered && it !in scc.cells }
}

/**
 * Finds the cells serving as SCCs. CellInfo rarely flags them, so they are correlated with
 * PhysicalChannelConfig: by (PCI, ARFCN) when the modem fills the PCI in, which some (Pixel among
 * them) never do. Then the ARFCN alone has to do. One scanned cell on it is the SCC; with several,
 * the strongest is taken, since the network adds the cell the UE reports best, but it is marked as
 * a guess.
 */
internal object SecondaryCells {
    data class Match(val cells: List<CellEntry>, val guessed: Set<CellEntry>)

    fun match(cells: List<CellEntry>, channels: List<CarrierComponent>): Match {
        val picked = LinkedHashSet<CellEntry>()
        val guessed = HashSet<CellEntry>()
        cells.filterTo(picked) { it.isSecondary }
        for (cc in channels) {
            if (cc.isPrimary || cc.dlArfcn == null) continue
            val onCarrier = cells.filter { it.rat == cc.rat && it.arfcn == cc.dlArfcn && !(it.registered && !it.isSecondary) }
            if (cc.pci != null) {
                onCarrier.filterTo(picked) { it.pci == cc.pci }
                continue
            }
            if (onCarrier.any { it in picked }) continue
            val best = onCarrier.maxByOrNull { it.rsrp ?: Int.MIN_VALUE } ?: continue
            picked += best
            if (onCarrier.size > 1) guessed += best
        }
        return Match(cells.filter { it in picked }, guessed)
    }
}

/**
 * CC count labels. EN-DC has two independent aggregations (LTE side + NR side), so "6CC" for
 * LTE 4CC + NR 2CC is meaningless — show them separately.
 */
fun ccShort(lte: Int, nr: Int): String = if (lte > 0 && nr > 0) "$lte+${nr}CC" else "${lte + nr}CC"
fun ccLong(lte: Int, nr: Int): String = when {
    lte > 0 && nr > 0 -> "LTE ${lte}CC + NR ${nr}CC"
    nr > 0 -> "NR ${nr}CC"
    else -> "LTE ${lte}CC"
}

/** Split a PhysicalChannelConfig list (or fallback cell list) into (lte, nr) carrier counts. */
fun ccSplit(components: List<CarrierComponent>): Pair<Int, Int> =
    components.count { it.rat != Rat.NR } to components.count { it.rat == Rat.NR }
