package dev.satotek.cellscope.monitor

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.NoService
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalQuality
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.model.Snapshot

/** Primary stop action presented on the ongoing notification. */
enum class StopAction {
    STOP_RECORDING,
    STOP_MONITORING,
    CLOSE_HUD,
}

/**
 * One or two short lines drawn into a 24x24 dp monochrome status-bar icon when Live Updates
 * are unavailable (Android 14–15, or Android 16+ when promotion is disabled).
 */
data class StatusBarIconSpec(
    val top: String,
    val bottom: String? = null,
)

/** Localised labels supplied by the service so [MonitorFormatter] stays pure JVM and unit-testable. */
data class MonitorLabels(
    val appName: String,
    val recording: String,
    val monitoring: String,
    val hud: String,
    val waiting: String,
    val good: String,
    val fair: String,
    val poor: String,
    val band: String = "Band",
    val outOfService: String = "Out of service",
    val emergencyOnly: String = "Emergency only",
    val radioOff: String = "Radio off",
    /** Status chips allow about seven characters, too few for [outOfService] in English. */
    val noServiceChip: String = "No svc",
)

/**
 * One value for Android 17's MetricStyle, which lays out up to three figures where a progress bar
 * would go, including on the lock screen and always-on display. Either [intValue] or [text] is set.
 */
data class MetricSpec(val label: String, val intValue: Int? = null, val text: String? = null, val unit: String? = null)

/** The RAT badge drawn as the notification's large icon, tinted by how good the signal is. */
data class BadgeSpec(val rat: String, val quality: SignalQuality?)

/**
 * RSRP placed on a meter whose bands are the active thresholds. Carries the thresholds rather
 * than finished segments so the formatter stays free of Android types.
 */
data class MeterSpec(val rsrp: Int, val thresholds: SignalThresholds) {
    companion object {
        /** Outer ends of the meter: the reporting range Android allows for RSRP. */
        const val MIN_DBM = -140
        const val MAX_DBM = -44
    }
}

/**
 * Snapshot of everything visible in the ongoing notification. Comparing successive values lets
 * the service skip NotificationManager.notify() whenever the displayed text did not change.
 */
data class MonitorNotificationContent(
    val title: String,
    val text: String,
    val subText: String,
    val badge: BadgeSpec?,
    val meter: MeterSpec?,
    val shortCriticalText: String?,
    val iconSpec: StatusBarIconSpec?,
    /** 1–4 bars for the chip's icon, 0 without a reading; the chip text itself cannot be coloured. */
    val signalLevel: Int,
    val metrics: List<MetricSpec>,
    val recordingStartedAtMs: Long?,
    val stopAction: StopAction,
    val requestLiveUpdate: Boolean,
)

object MonitorFormatter {
    /** Android 16 Live Update status chips target at most 7 characters to avoid truncation. */
    private const val MAX_CRITICAL_TEXT_LEN = 7

    fun format(
        snapshot: Snapshot,
        recording: Boolean,
        recordingStartedAtMs: Long?,
        monitoring: Boolean,
        metric: StatusBarMetric,
        labels: MonitorLabels,
        thresholds: SignalThresholds = SignalThresholds.STANDARD,
        rxBps: Long? = null,
        fields: NotificationFields = NotificationFields.DEFAULT,
    ): MonitorNotificationContent {
        val cell = snapshot.serving
        val sessionActive = recording || monitoring
        val quality = cell?.rsrp?.let(thresholds::rsrpQuality)
        // ServiceState and CellInfo arrive separately, so they briefly disagree around attach and
        // detach; a reported cell is the stronger evidence and wins.
        val noService = snapshot.network.noService.takeIf { cell == null }
        val title = noService?.let { formatNoServiceTitle(it, snapshot.network.operatorName, labels) }
            ?: formatTitle(cell, snapshot.network.operatorName, quality, labels)
        val text = if (noService != null) "" else formatBody(cell, rxBps, recording, monitoring, labels, fields.body, otherSim(snapshot))
        val shortCriticalText = when {
            !sessionActive -> null
            noService != null -> labels.noServiceChip
            else -> formatShortCriticalText(cell, metric, rxBps)
        }
        val iconSpec = if (sessionActive) formatIconSpec(cell, metric, rxBps) else null
        val stopAction = when {
            recording -> StopAction.STOP_RECORDING
            monitoring -> StopAction.STOP_MONITORING
            else -> StopAction.CLOSE_HUD
        }
        return MonitorNotificationContent(
            title = title,
            text = text,
            subText = when {
                recording -> labels.recording
                monitoring -> labels.monitoring
                else -> labels.hud
            },
            badge = cell?.let { BadgeSpec(compactRat(it.rat), quality) },
            meter = cell?.rsrp?.let { MeterSpec(it.coerceIn(MeterSpec.MIN_DBM, MeterSpec.MAX_DBM), thresholds) },
            shortCriticalText = shortCriticalText,
            iconSpec = iconSpec,
            signalLevel = signalLevel(cell?.rsrp, thresholds),
            metrics = formatMetrics(cell, labels, fields.metrics, rxBps),
            recordingStartedAtMs = if (recording) recordingStartedAtMs else null,
            stopAction = stopAction,
            requestLiveUpdate = sessionActive,
        )
    }

    internal fun compactRat(rat: Rat): String = when (rat) {
        Rat.NR -> "5G"
        Rat.LTE -> "4G"
        Rat.WCDMA, Rat.TDSCDMA -> "3G"
        Rat.GSM -> "2G"
        Rat.UNKNOWN -> "?"
    }

    /** Uses a true minus sign (U+2212) to match the rest of the UI and stay legible at small sizes. */
    internal fun fmtSigned(value: Int): String = if (value < 0) "−${-value}" else "$value"

    private fun formatNoServiceTitle(reason: NoService, operator: String, labels: MonitorLabels): String {
        val state = when (reason) {
            NoService.OUT_OF_SERVICE -> labels.outOfService
            NoService.EMERGENCY_ONLY -> labels.emergencyOnly
            NoService.RADIO_OFF -> labels.radioOff
        }
        return listOfNotNull(operator.takeIf { it.isNotBlank() && it != "—" }, state).joinToString(" · ")
    }

    /** Carrier, band and RSRP with its verdict: what someone glancing at the shade wants first. */
    private fun formatTitle(cell: CellEntry?, operator: String, quality: SignalQuality?, labels: MonitorLabels): String {
        if (cell == null) return labels.appName
        val rsrp = cell.rsrp?.let { v ->
            val verdict = when (quality) {
                SignalQuality.GOOD -> labels.good
                SignalQuality.FAIR -> labels.fair
                SignalQuality.POOR -> labels.poor
                null -> null
            }
            listOfNotNull("${fmtSigned(v)} dBm", verdict).joinToString(" ")
        }
        return listOfNotNull(
            operator.takeIf { it.isNotBlank() && it != "—" },
            cell.bandLabel.takeIf { it != "—" } ?: cell.rat.label,
            rsrp,
        ).joinToString(" · ").ifEmpty { labels.appName }
    }

    /** The supporting numbers; anything the modem did not report is left out rather than shown as "—". */
    private fun formatBody(
        cell: CellEntry?,
        rxBps: Long?,
        recording: Boolean,
        monitoring: Boolean,
        labels: MonitorLabels,
        fields: List<BodyField>,
        otherSim: String?,
    ): String {
        if (cell == null) {
            return if (recording || monitoring) labels.waiting else labels.hud
        }
        return fields.mapNotNull { f ->
            when (f) {
                BodyField.PCI -> cell.pci?.let { "PCI $it" }
                BodyField.SINR -> cell.sinr?.let { "SINR ${fmtSigned(it)} dB" }
                BodyField.RSRQ -> cell.rsrq?.let { "RSRQ ${fmtSigned(it)} dB" }
                BodyField.DOWNLINK -> rxBps?.takeIf { it > 0 }?.let { "↓ ${String.format(java.util.Locale.US, "%.1f", it / 1_000_000.0)} Mbps" }
                BodyField.CELL_ID -> cell.cellId?.let { "CID $it" }
                BodyField.TAC -> cell.tac?.let { "TAC $it" }
                BodyField.ARFCN -> cell.arfcn?.let { "ARFCN $it" }
                BodyField.OTHER_SIM -> otherSim
            }
        }.joinToString(" · ")
    }

    /** The SIM not on show, as "operator band RSRP", for a dual-SIM phone; null with one SIM. */
    internal fun otherSim(snapshot: Snapshot): String? {
        val other = snapshot.sims.firstOrNull { it.subId != snapshot.sim?.subId } ?: return null
        val sum = snapshot.simSummaries[other.subId] ?: return null
        return listOfNotNull(
            other.label,
            sum.cell?.bandLabel?.takeIf { it != "—" },
            sum.rsrp?.let { "${fmtSigned(it)} dBm" },
        ).joinToString(" ").takeIf { sum.rsrp != null || sum.cell != null }
    }

    /** The chosen figures for the lock screen, RSRP, SINR and band unless changed. */
    internal fun formatMetrics(
        cell: CellEntry?,
        labels: MonitorLabels,
        fields: List<MetricField> = NotificationFields.DEFAULT.metrics,
        rxBps: Long? = null,
    ): List<MetricSpec> {
        if (cell == null) return emptyList()
        return fields.mapNotNull { f ->
            when (f) {
                MetricField.RSRP -> cell.rsrp?.let { MetricSpec("RSRP", intValue = it, unit = "dBm") }
                MetricField.SINR -> cell.sinr?.let { MetricSpec("SINR", intValue = it, unit = "dB") }
                MetricField.RSRQ -> cell.rsrq?.let { MetricSpec("RSRQ", intValue = it, unit = "dB") }
                MetricField.BAND -> primaryBand(cell)?.let { MetricSpec(labels.band, text = it) }
                MetricField.PCI -> cell.pci?.let { MetricSpec("PCI", text = "$it") }
                MetricField.DOWNLINK -> MetricSpec("↓", text = compactRate(rxBps) + "bps")
            }
        }
    }

    /** Splits the fair band in half so four bars carry more than the three quality colours do. */
    internal fun signalLevel(rsrp: Int?, thresholds: SignalThresholds): Int = when {
        rsrp == null -> 0
        rsrp >= thresholds.rsrpGood -> 4
        rsrp >= (thresholds.rsrpGood + thresholds.rsrpFair) / 2 -> 3
        rsrp >= thresholds.rsrpFair -> 2
        else -> 1
    }

    internal fun formatShortCriticalText(cell: CellEntry?, metric: StatusBarMetric, rxBps: Long? = null): String? {
        if (cell == null) return null
        val raw = when (metric) {
            StatusBarMetric.RAT_RSRP -> {
                val rat = compactRat(cell.rat)
                val rsrp = cell.rsrp?.let(::fmtSigned)
                if (rsrp != null) "$rat $rsrp" else rat
            }

            StatusBarMetric.RSRP -> cell.rsrp?.let(::fmtSigned) ?: compactRat(cell.rat)

            StatusBarMetric.BAND -> compactBand(cell, MAX_CRITICAL_TEXT_LEN) ?: compactRat(cell.rat)

            StatusBarMetric.BAND_RSRP -> {
                val band = primaryBand(cell)
                val rsrp = cell.rsrp?.let(::fmtSigned)
                when {
                    band == null -> rsrp ?: compactRat(cell.rat)
                    rsrp == null -> band
                    else -> fitPair(band, rsrp) ?: band
                }
            }

            StatusBarMetric.SINR -> cell.sinr?.let { fitPair("SINR", fmtSigned(it)) } ?: compactRat(cell.rat)

            StatusBarMetric.DOWNLINK -> "↓" + compactRate(rxBps)

            StatusBarMetric.PCI -> cell.pci?.let { fitPair("PCI", "$it") } ?: compactRat(cell.rat)
        }
        return raw.take(MAX_CRITICAL_TEXT_LEN)
    }

    internal fun formatIconSpec(cell: CellEntry?, metric: StatusBarMetric, rxBps: Long? = null): StatusBarIconSpec? {
        if (cell == null) return null
        return when (metric) {
            StatusBarMetric.RAT_RSRP -> {
                val rat = compactRat(cell.rat)
                val rsrp = cell.rsrp?.let(::fmtSigned)
                if (rsrp != null) StatusBarIconSpec(top = rat, bottom = rsrp) else StatusBarIconSpec(top = rat)
            }

            StatusBarMetric.RSRP -> {
                StatusBarIconSpec(top = cell.rsrp?.let(::fmtSigned) ?: compactRat(cell.rat))
            }

            StatusBarMetric.BAND -> {
                // Multi-band labels like "B1/B3" shrink too much in 24 dp; render the primary band.
                StatusBarIconSpec(top = primaryBand(cell) ?: compactRat(cell.rat))
            }

            StatusBarMetric.BAND_RSRP -> StatusBarIconSpec(
                top = primaryBand(cell) ?: compactRat(cell.rat),
                bottom = cell.rsrp?.let(::fmtSigned),
            )

            StatusBarMetric.SINR -> StatusBarIconSpec(top = "SNR", bottom = cell.sinr?.let(::fmtSigned))

            StatusBarMetric.DOWNLINK -> StatusBarIconSpec(top = "↓", bottom = compactRate(rxBps))

            StatusBarMetric.PCI -> StatusBarIconSpec(top = "PCI", bottom = cell.pci?.toString())
        }
    }

    private fun primaryBand(cell: CellEntry): String? = cell.bandLabel.takeIf { it != "—" }?.substringBefore("/")

    /** "label value" when it fits the chip, else without the space, else null. */
    private fun fitPair(label: String, value: String): String? = when {
        label.length + 1 + value.length <= MAX_CRITICAL_TEXT_LEN -> "$label $value"
        label.length + value.length <= MAX_CRITICAL_TEXT_LEN -> "$label$value"
        else -> null
    }

    /** "850k", "1.2M", "12.3M", "123M": three significant figures at most, to stay inside the chip. */
    internal fun compactRate(bps: Long?): String {
        val b = bps?.takeIf { it > 0 } ?: return "0"
        val mbps = b / 1_000_000.0
        return when {
            b < 1_000_000 -> "${b / 1_000}k"
            mbps < 100 -> String.format(java.util.Locale.US, "%.1fM", mbps)
            else -> "${mbps.toInt()}M"
        }
    }

    private fun compactBand(cell: CellEntry, maxLen: Int): String? {
        val label = cell.bandLabel.takeIf { it != "—" } ?: return null
        if (label.length <= maxLen) return label
        return label.substringBefore("/").take(maxLen)
    }
}
