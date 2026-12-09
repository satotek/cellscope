package dev.satotek.cellscope.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.satotek.cellscope.R
import java.util.Locale

/** Speed in Mbps with one decimal; an em dash when there is no sample. */
internal fun fmtMbps(bps: Long?): String = bps?.let { String.format(Locale.US, "%.1f", it / 1_000_000.0) } ?: "—"

internal fun fmtMbps(mbps: Double?): String = mbps?.let { String.format(Locale.US, "%.1f", it / 1_000_000.0) } ?: "—"

/** Milliseconds rounded to whole numbers; an em dash when there is no sample. */
internal fun fmtMs(v: Double?): String = v?.let { String.format(Locale.US, "%.0f", it) } ?: "—"

/** A measured duration as "2h 05m", "3m 07s" or "42s" in the app language; a clock that ran backwards reads as zero. */
@Composable
internal fun durationText(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L).toInt()
    return when {
        sec >= 3600 -> stringResource(R.string.duration_hm, sec / 3600, (sec % 3600) / 60)
        sec >= 60 -> stringResource(R.string.duration_ms, sec / 60, sec % 60)
        else -> stringResource(R.string.duration_s, sec)
    }
}
