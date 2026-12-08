package dev.satotek.cellscope.monitor

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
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
)

/**
 * Snapshot of everything visible in the ongoing notification. Comparing successive values lets
 * the service skip NotificationManager.notify() whenever the displayed text did not change.
 */
data class MonitorNotificationContent(
    val title: String,
    val text: String,
    val shortCriticalText: String?,
    val iconSpec: StatusBarIconSpec?,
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
    ): MonitorNotificationContent {
        val cell = snapshot.serving
        val sessionActive = recording || monitoring
        val title = formatTitle(cell, labels.appName)
        val text = formatBody(cell, recording, monitoring, labels)
        val shortCriticalText = if (sessionActive) formatShortCriticalText(cell, metric) else null
        val iconSpec = if (sessionActive) formatIconSpec(cell, metric) else null
        val stopAction = when {
            recording -> StopAction.STOP_RECORDING
            monitoring -> StopAction.STOP_MONITORING
            else -> StopAction.CLOSE_HUD
        }
        return MonitorNotificationContent(
            title = title,
            text = text,
            shortCriticalText = shortCriticalText,
            iconSpec = iconSpec,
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

    private fun formatTitle(cell: CellEntry?, appName: String): String {
        if (cell == null) return appName
        val left = listOfNotNull(
            cell.rat.label,
            cell.bandLabel.takeIf { it != "—" },
        ).joinToString(" ")
        val right = cell.rsrp?.let { "${fmtSigned(it)} dBm" }
        return listOfNotNull(left.takeIf { it.isNotEmpty() }, right).joinToString(" · ")
            .ifEmpty { appName }
    }

    private fun formatBody(
        cell: CellEntry?,
        recording: Boolean,
        monitoring: Boolean,
        labels: MonitorLabels,
    ): String {
        val mode = when {
            recording -> labels.recording
            monitoring -> labels.monitoring
            else -> labels.hud
        }
        if (cell == null) {
            return if (recording || monitoring) "$mode · ${labels.waiting}" else labels.hud
        }
        return listOfNotNull(
            cell.pci?.let { "PCI $it" },
            mode,
        ).joinToString(" · ")
    }

    internal fun formatShortCriticalText(cell: CellEntry?, metric: StatusBarMetric): String? {
        if (cell == null) return null
        val raw = when (metric) {
            StatusBarMetric.RAT_RSRP -> {
                val rat = compactRat(cell.rat)
                val rsrp = cell.rsrp?.let(::fmtSigned)
                if (rsrp != null) "$rat $rsrp" else rat
            }
            StatusBarMetric.RSRP -> cell.rsrp?.let(::fmtSigned) ?: compactRat(cell.rat)
            StatusBarMetric.BAND -> compactBand(cell, MAX_CRITICAL_TEXT_LEN) ?: compactRat(cell.rat)
        }
        return raw.take(MAX_CRITICAL_TEXT_LEN)
    }

    internal fun formatIconSpec(cell: CellEntry?, metric: StatusBarMetric): StatusBarIconSpec? {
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
                val band = cell.bandLabel.takeIf { it != "—" }?.substringBefore("/")
                StatusBarIconSpec(top = band ?: compactRat(cell.rat))
            }
        }
    }

    private fun compactBand(cell: CellEntry, maxLen: Int): String? {
        val label = cell.bandLabel.takeIf { it != "—" } ?: return null
        if (label.length <= maxLen) return label
        return label.substringBefore("/").take(maxLen)
    }
}
