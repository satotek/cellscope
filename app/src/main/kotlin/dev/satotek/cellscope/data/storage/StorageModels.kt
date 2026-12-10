package dev.satotek.cellscope.data.storage

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.model.Snapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One persisted measurement row in `samples`, together with its `neighbours` rows. */
data class SampleRecord(
    val id: Long = 0L,
    val t: Long,
    val subId: Int? = null,
    val slot: Int? = null,
    val simLabel: String? = null,
    val passive: Boolean = false,
    val rat: Rat = Rat.UNKNOWN,
    val overrideType: String? = null,
    val nrState: String? = null,
    val mcc: String? = null,
    val mnc: String? = null,
    val operator: String? = null,
    val cellId: Long? = null,
    val siteId: Long? = null,
    val sectorId: Int? = null,
    val pci: Int? = null,
    val tac: Int? = null,
    val arfcn: Int? = null,
    val band: String = "—",
    val dlMhz: Double? = null,
    val bwKhz: Int? = null,
    val rsrp: Int? = null,
    val rsrq: Int? = null,
    val sinr: Int? = null,
    val cqi: Int? = null,
    val ta: Int? = null,
    val level: Int? = null,
    val nrRsrp: Int? = null,
    val nrRsrq: Int? = null,
    val nrSinr: Int? = null,
    val nrPci: Int? = null,
    val ccLte: Int = 0,
    val ccNr: Int = 0,
    val rxBps: Long? = null,
    val txBps: Long? = null,
    val rttMs: Double? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val accM: Float? = null,
    val neighbours: List<NbSample> = emptyList(),
) {
    val ccCount: Int get() = (ccLte + ccNr).coerceAtLeast(1)

    fun toSignalSample(): SignalSample = SignalSample(
        t = t,
        rat = rat,
        band = band.ifEmpty { "—" },
        pci = pci,
        rsrp = rsrp,
        rsrq = rsrq,
        sinr = sinr,
        nrRsrp = nrRsrp,
        nrRsrq = nrRsrq,
        nrSinr = nrSinr,
        nrPci = nrPci,
        rxBps = rxBps,
        txBps = txBps,
        ccCount = ccCount,
        ccLte = ccLte,
        ccNr = ccNr,
        neighbours = neighbours,
        rttMs = rttMs,
        passive = passive,
        lat = lat,
        lon = lon,
        accM = accM,
    )

    companion object {
        fun fromSnapshot(
            snapshot: Snapshot,
            sample: SignalSample,
            subId: Int?,
            slot: Int?,
            simLabel: String?,
        ): SampleRecord {
            val c = snapshot.serving
            return SampleRecord(
                t = sample.t,
                subId = subId,
                slot = slot,
                simLabel = simLabel,
                passive = sample.passive,
                rat = c?.rat ?: sample.rat,
                overrideType = snapshot.network.overrideNetworkType,
                nrState = snapshot.network.nrState,
                mcc = c?.mcc,
                mnc = c?.mnc,
                operator = c?.operator ?: snapshot.network.operatorName.takeIf { it != "—" },
                cellId = c?.cellId,
                siteId = c?.gnbOrEnb,
                sectorId = c?.sectorId,
                pci = c?.pci ?: sample.pci,
                tac = c?.tac,
                arfcn = c?.arfcn,
                band = c?.bandLabel ?: sample.band,
                dlMhz = c?.dlMhz?.takeIf { it.isFinite() },
                bwKhz = c?.bandwidthKhz,
                rsrp = c?.rsrp ?: sample.rsrp,
                rsrq = c?.rsrq ?: sample.rsrq,
                sinr = c?.sinr ?: sample.sinr,
                cqi = c?.cqi,
                ta = c?.ta,
                level = c?.level,
                nrRsrp = sample.nrRsrp,
                nrRsrq = sample.nrRsrq,
                nrSinr = sample.nrSinr,
                nrPci = sample.nrPci,
                ccLte = sample.ccLte,
                ccNr = sample.ccNr,
                rxBps = sample.rxBps,
                txBps = sample.txBps,
                rttMs = sample.rttMs?.takeIf { it.isFinite() },
                lat = sample.lat?.takeIf { it.isFinite() },
                lon = sample.lon?.takeIf { it.isFinite() },
                accM = snapshot.locationAccuracyM?.takeIf { it.isFinite() },
                neighbours = sample.neighbours,
            )
        }

        fun fromPassive(
            sample: SignalSample,
            subId: Int,
            slot: Int?,
            simLabel: String?,
            accM: Float? = null,
            cell: CellEntry? = null,
            overrideType: String? = null,
            nrState: String? = null,
        ): SampleRecord = SampleRecord(
            t = sample.t,
            subId = subId,
            slot = slot,
            simLabel = simLabel,
            passive = true,
            rat = sample.rat,
            overrideType = overrideType,
            nrState = nrState,
            // A scanned standby cell carries TA and bandwidth; an identity-only one leaves them null.
            mcc = cell?.mcc,
            mnc = cell?.mnc,
            operator = cell?.operator,
            cellId = cell?.cellId,
            siteId = cell?.gnbOrEnb,
            sectorId = cell?.sectorId,
            tac = cell?.tac,
            arfcn = cell?.arfcn,
            dlMhz = cell?.dlMhz?.takeIf { it.isFinite() },
            bwKhz = cell?.bandwidthKhz,
            band = sample.band,
            pci = sample.pci,
            ta = cell?.ta,
            rsrp = sample.rsrp,
            rsrq = sample.rsrq,
            sinr = sample.sinr,
            nrRsrp = sample.nrRsrp,
            nrRsrq = sample.nrRsrq,
            nrSinr = sample.nrSinr,
            nrPci = sample.nrPci,
            ccLte = sample.ccLte,
            ccNr = sample.ccNr,
            rxBps = sample.rxBps,
            txBps = sample.txBps,
            rttMs = sample.rttMs?.takeIf { it.isFinite() },
            lat = sample.lat?.takeIf { it.isFinite() },
            lon = sample.lon?.takeIf { it.isFinite() },
            accM = accM?.takeIf { it.isFinite() },
            neighbours = sample.neighbours,
        )

        fun fromSignalSample(subId: Int, sample: SignalSample): SampleRecord = SampleRecord(
            t = sample.t,
            subId = subId,
            passive = sample.passive,
            rat = sample.rat,
            band = sample.band,
            pci = sample.pci,
            rsrp = sample.rsrp,
            rsrq = sample.rsrq,
            sinr = sample.sinr,
            nrRsrp = sample.nrRsrp,
            nrRsrq = sample.nrRsrq,
            nrSinr = sample.nrSinr,
            nrPci = sample.nrPci,
            ccLte = sample.ccLte,
            ccNr = sample.ccNr,
            rxBps = sample.rxBps,
            txBps = sample.txBps,
            rttMs = sample.rttMs?.takeIf { it.isFinite() },
            lat = sample.lat?.takeIf { it.isFinite() },
            lon = sample.lon?.takeIf { it.isFinite() },
            accM = sample.accM?.takeIf { it.isFinite() },
            neighbours = sample.neighbours,
        )
    }
}

/** One persisted row in `events`. */
data class EventRecord(
    val id: Long = 0L,
    val t: Long,
    val subId: Int? = null,
    val kind: String,
    val detail: String? = null,
) {
    companion object {
        const val KIND_CELL_CHANGE = "cell_change"
        const val KIND_RAT_CHANGE = "rat_change"

        fun fromCellEvent(subId: Int, event: CellEvent): EventRecord {
            val dbKind = if (event.from.rat != event.to.rat) KIND_RAT_CHANGE else KIND_CELL_CHANGE
            val detail = buildString {
                append("""{"change":"${escapeJson(event.kind.code)}","from":""")
                appendEndpoint(event.from)
                append(""","to":""")
                appendEndpoint(event.to)
                append('}')
            }
            return EventRecord(t = event.t, subId = subId, kind = dbKind, detail = detail)
        }

        private fun StringBuilder.appendEndpoint(s: SignalSample) {
            append("""{"rat":"${escapeJson(s.rat.name)}","band":"${escapeJson(s.band)}"""")
            s.pci?.let { append(""","pci":$it""") }
            s.rsrp?.let { append(""","rsrp":$it""") }
            append('}')
        }
    }
}

enum class SessionKind(val dbValue: String) {
    RECORD("record"),
    SAVED("saved"),
    AUTO("auto"),
    ;

    companion object {
        fun fromDb(value: String?): SessionKind = entries.firstOrNull { it.dbValue == value } ?: RECORD
    }
}

/** One time-range marker in `sessions`. */
data class SessionRecord(
    val id: Long = 0L,
    val startT: Long,
    val endT: Long?,
    val kind: SessionKind,
    val name: String,
    val subId: Int? = null,
    val sampleCount: Int = 0,
) {
    val active: Boolean get() = endT == null

    fun durationMs(nowMs: Long = System.currentTimeMillis()): Long =
        ((endT ?: nowMs) - startT).coerceAtLeast(0L)

    companion object {
        fun defaultName(startT: Long, tz: TimeZone = TimeZone.getDefault()): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = tz }
            return fmt.format(Date(startT))
        }
    }
}

/** One user-placed measurement marker in `marks`. */
data class MarkRecord(
    val id: Long = 0L,
    val t: Long,
    val subId: Int? = null,
    val label: String,
    val lat: Double? = null,
    val lon: Double? = null,
)

/** One catalogued snapshot in `snapshots`; the PNG image remains on disk at [filePath]. */
data class SnapshotRecord(
    val id: Long = 0L,
    val t: Long,
    val filePath: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val subId: Int? = null,
    val simLabel: String? = null,
    val rat: String? = null,
    val band: String? = null,
    val pci: Int? = null,
    val cellId: Long? = null,
    val rsrp: Int? = null,
    val sinr: Int? = null,
    val servingSummary: String = "",
    val sessionId: Long? = null,
    val detailJson: String? = null,
)

/** Outcome of merging visited cells and sites into SQLite. */
data class VisitMergeResult(
    val cellsImported: Int = 0,
    val cellsSkipped: Int = 0,
    val sitesImported: Int = 0,
    val sitesSkipped: Int = 0,
)

/** Snapshot of on-disk storage usage and retention state for the storage settings screen. */
data class StorageUsage(
    val totalBytes: Long = 0L,
    val oldestSampleT: Long? = null,
    val sizeCapBytes: Long = RetentionPolicy.DEFAULT_SIZE_CAP_BYTES,
    val sessionsExceedCap: Boolean = false,
    val dbBytes: Long = totalBytes,
    val snapshotImagesBytes: Long = 0L,
)

internal fun escapeJson(s: String): String = buildString(s.length) {
    for (ch in s) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append(String.format(Locale.US, "\\u%04x", ch.code)) else append(ch)
        }
    }
}

internal fun parseRat(name: String?): Rat =
    if (name == null) Rat.UNKNOWN else Rat.entries.firstOrNull { it.name == name } ?: Rat.UNKNOWN

/** Where and when GPS last fixed, as recorded with a sample. */
data class LastFix(val t: Long, val lat: Double, val lon: Double)
