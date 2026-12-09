package dev.satotek.cellscope.ui.components

import java.util.Locale

/** Speed in Mbps with one decimal; an em dash when there is no sample. */
internal fun fmtMbps(bps: Long?): String = bps?.let { String.format(Locale.US, "%.1f", it / 1_000_000.0) } ?: "—"

internal fun fmtMbps(mbps: Double?): String = mbps?.let { String.format(Locale.US, "%.1f", it / 1_000_000.0) } ?: "—"

/** Milliseconds rounded to whole numbers; an em dash when there is no sample. */
internal fun fmtMs(v: Double?): String = v?.let { String.format(Locale.US, "%.0f", it) } ?: "—"

/** A measured duration as "2h 05m", "3m 07s" or "42s"; a clock that ran backwards reads as "0s". */
internal fun fmtDuration(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L)
    return when {
        sec >= 3600 -> String.format(Locale.US, "%dh %02dm", sec / 3600, (sec % 3600) / 60)
        sec >= 60 -> String.format(Locale.US, "%dm %02ds", sec / 60, sec % 60)
        else -> "${sec}s"
    }
}

/** Same layout as [fmtDuration] for a span that is already known not to be negative. */
internal fun fmtSpan(ms: Long): String {
    val sec = ms / 1000L
    return when {
        sec >= 3600 -> String.format(Locale.US, "%dh %02dm", sec / 3600, (sec % 3600) / 60)
        sec >= 60 -> String.format(Locale.US, "%dm %02ds", sec / 60, sec % 60)
        else -> "${sec}s"
    }
}
