package dev.satotek.cellscope.ui.components

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.data.storage.RangePreview
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.engine.HistoryStore
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A range choice shared by "start recording" and "save recent". Every choice ends now except
 * [Span], which only saving offers: a recording cannot end in the past.
 */
private sealed interface RangeStart {
    fun startAt(now: Long): Long

    /** Null means now. */
    fun endAt(): Long? = null
    data object Now : RangeStart {
        override fun startAt(now: Long) = now
    }
    data class Minutes(val minutes: Int) : RangeStart {
        override fun startAt(now: Long) = now - minutes * 60_000L
    }
    data object Today : RangeStart {
        override fun startAt(now: Long): Long = startOfDay(now)
    }

    /** Everything automatic deletion could still take. The preview resolves where that starts. */
    data object Unsaved : RangeStart {
        override fun startAt(now: Long) = RangePreview.FROM_OLDEST_UNSAVED
    }
    data class At(val t: Long) : RangeStart {
        override fun startAt(now: Long) = t
    }
    data class Span(val start: Long, val end: Long) : RangeStart {
        override fun startAt(now: Long) = start
        override fun endAt() = end
    }
}

private val SHORT_RANGES = listOf(5, 15, 30, 60)

/** Offered only with always-record, since memory holds just the last hour. */
private val LONG_RANGE_HOURS = listOf(3, 24)

private fun startOfDay(t: Long): Long = Calendar.getInstance().apply {
    timeInMillis = t
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

/**
 * Range choice plus its preview, as state: [startAt] is what to hand the caller, already clamped to
 * what exists (the in-memory hour without always-record, and never before the first measurement).
 */
private class RangeState(initial: RangeStart, private val alwaysRecord: Boolean) {
    var choice by mutableStateOf(initial)
    var preview by mutableStateOf<RangePreview?>(null)

    fun requested(now: Long): Long =
        choice.startAt(now).coerceAtLeast(if (alwaysRecord) Long.MIN_VALUE else now - HistoryStore.RETENTION_MS)

    fun startAt(now: Long = System.currentTimeMillis()): Long {
        val requested = requested(now)
        return preview?.fromT?.coerceAtLeast(requested) ?: requested
    }

    /** Null for "now"; a past end is trimmed to the last measurement like the start is. */
    fun endAt(): Long? = choice.endAt()?.let { end -> preview?.toT?.coerceAtMost(end) ?: end }
}

@Composable
private fun rememberRangeState(
    initial: RangeStart,
    alwaysRecord: Boolean,
    loadPreview: suspend (startAt: Long, endAt: Long?) -> RangePreview,
): RangeState {
    val state = remember { RangeState(initial, alwaysRecord) }
    LaunchedEffect(state.choice) {
        state.preview = null
        if (state.choice != RangeStart.Now) state.preview = loadPreview(state.requested(System.currentTimeMillis()), state.choice.endAt())
    }
    return state
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun RangeChips(state: RangeState, alwaysRecord: Boolean, includeNow: Boolean, saving: Boolean = false) {
    var picking by remember { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        @Composable
        fun chip(value: RangeStart, label: String) =
            FilterChip(selected = state.choice == value, onClick = { state.choice = value }, label = { Text(label) })
        if (includeNow) chip(RangeStart.Now, stringResource(R.string.session_retroactive_now))
        SHORT_RANGES.forEach { m ->
            chip(RangeStart.Minutes(m), if (m == 60) stringResource(R.string.save_range_hours, 1) else stringResource(R.string.save_range_min, m))
        }
        if (alwaysRecord) {
            LONG_RANGE_HOURS.forEach { h -> chip(RangeStart.Minutes(h * 60), stringResource(R.string.save_range_hours, h)) }
            chip(RangeStart.Today, stringResource(R.string.save_range_today))
            if (saving) chip(RangeStart.Unsaved, stringResource(R.string.save_range_all))
        }
        val picked = state.choice
        FilterChip(
            selected = picked is RangeStart.At || picked is RangeStart.Span,
            onClick = { picking = true },
            label = {
                Text(
                    when (picked) {
                        is RangeStart.At -> stringResource(R.string.save_range_from, clockLabel(picked.t))
                        is RangeStart.Span -> stringResource(R.string.save_range_span_label, clockLabel(picked.start), clockLabel(picked.end))
                        else -> stringResource(if (saving) R.string.save_range_pick_span else R.string.save_range_pick)
                    },
                )
            },
            leadingIcon = { Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)) },
        )
    }
    if (picking && saving) {
        val current = state.choice as? RangeStart.Span
        val today = startOfDay(System.currentTimeMillis())
        SpanPickerDialog(
            initialStart = current?.start ?: (today - DAY_MS),
            initialEnd = current?.end ?: today,
            onDismiss = { picking = false },
            onPick = { start, end ->
                picking = false
                state.choice = RangeStart.Span(start, end)
            },
        )
    } else if (picking) {
        val initial = Calendar.getInstance().apply { add(Calendar.MINUTE, -30) }
        val picker = rememberTimePickerState(initial.get(Calendar.HOUR_OF_DAY), initial.get(Calendar.MINUTE), is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.save_range_pick_title)) },
            text = { TimePicker(picker) },
            confirmButton = {
                TextButton(onClick = {
                    picking = false
                    val now = System.currentTimeMillis()
                    val t = Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, picker.hour)
                        set(Calendar.MINUTE, picker.minute)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                        // A time later than now means that time yesterday: the range always ends now.
                        if (timeInMillis > now) add(Calendar.DAY_OF_MONTH, -1)
                    }.timeInMillis
                    state.choice = RangeStart.At(t)
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun RangeSummary(preview: RangePreview?) {
    Text(
        preview?.let { p ->
            if (p.sampleCount == 0) {
                stringResource(R.string.save_range_empty)
            } else {
                stringResource(
                    R.string.save_range_summary,
                    clockLabel(p.fromT),
                    clockLabel(p.toT),
                    pluralStringResource(
                        R.plurals.save_range_samples,
                        p.sampleCount,
                        NumberFormat.getIntegerInstance().format(p.sampleCount),
                    ),
                    pluralStringResource(R.plurals.save_range_cell_changes, p.cellChanges, p.cellChanges),
                )
            }
        } ?: "…",
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = Numeric,
        color = Palette.text,
    )
}

@Composable
private fun MemoryOnlyNote(alwaysRecord: Boolean) {
    if (!alwaysRecord) {
        Text(stringResource(R.string.save_range_memory_only), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}

/**
 * Start a session now or from a moment already measured. Same chips and preview as
 * [SaveRecentDialog], so "how far back" reads the same in both places.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StartRecordingDialog(
    alwaysRecord: Boolean,
    loadPreview: suspend (startAt: Long, endAt: Long?) -> RangePreview,
    onDismiss: () -> Unit,
    onStart: (startAt: Long) -> Unit,
) {
    val state = rememberRangeState(RangeStart.Now, alwaysRecord, loadPreview)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_start_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.session_retroactive_desc), style = MaterialTheme.typography.bodyMedium, color = Palette.textDim)
                RangeChips(state, alwaysRecord, includeNow = true)
                if (state.choice != RangeStart.Now) {
                    RangePreviewGraph(state.preview)
                    RangeSummary(state.preview)
                }
                MemoryOnlyNote(alwaysRecord)
            }
        },
        confirmButton = {
            Button(onClick = { onStart(state.startAt()) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.session_start_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Pick a range, check what it holds, then save. Choosing and committing are separate steps because
 * a saved session outlives the dialog, and the preview answers "does this include what I saw?"
 * before it is kept. Ranges beyond the in-memory hour need always-record, which keeps days in SQLite.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SaveRecentDialog(
    alwaysRecord: Boolean,
    loadPreview: suspend (startAt: Long, endAt: Long?) -> RangePreview,
    onDismiss: () -> Unit,
    /** [endAt] is null when the range runs up to now. */
    onSave: (startAt: Long, endAt: Long?) -> Unit,
) {
    val state = rememberRangeState(RangeStart.Minutes(15), alwaysRecord, loadPreview)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_save_recent)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RangeChips(state, alwaysRecord, includeNow = false, saving = true)
                RangePreviewGraph(state.preview)
                RangeSummary(state.preview)
                val days = state.preview?.let { it.toT - it.fromT > DAY_MS } ?: false
                if (state.choice == RangeStart.Unsaved || days) {
                    Text(
                        stringResource(if (state.choice == RangeStart.Unsaved) R.string.save_range_all_note else R.string.save_range_kept_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textDim,
                    )
                }
                MemoryOnlyNote(alwaysRecord)
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(state.startAt(), state.endAt()) },
                enabled = (state.preview?.sampleCount ?: 0) > 0,
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.save_range_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RangePreviewGraph(preview: RangePreview?) {
    // Colours are resolved here because the canvas lambda is not composable.
    val colours = preview?.rsrp?.map { v -> v?.let { Palette.rsrp(it.toInt()) } }
    val tick = Palette.textDim.copy(alpha = 0.6f)
    Box(
        Modifier.fillMaxWidth().height(72.dp).clip(MaterialTheme.shapes.medium).background(Palette.surfaceHi),
        contentAlignment = Alignment.Center,
    ) {
        if (preview == null) {
            LoadingIndicator(Modifier.size(32.dp))
            return@Box
        }
        Canvas(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp)) {
            val n = preview.rsrp.size
            if (n == 0) return@Canvas
            preview.changeAt.forEach { f ->
                val x = f * size.width
                drawLine(tick, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
            }
            // RSRP mostly lives between −130 and −60 dBm; clamping keeps one outlier from flattening the rest.
            fun y(v: Float) = size.height * (1f - ((v.coerceIn(-130f, -60f) + 130f) / 70f))
            val step = size.width / n
            var prev: Offset? = null
            for (i in 0 until n) {
                val v = preview.rsrp[i]
                if (v == null) {
                    prev = null
                    continue
                }
                val pt = Offset(step * (i + 0.5f), y(v))
                val c = colours?.getOrNull(i) ?: tick
                prev?.let { drawLine(c, it, pt, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
                    ?: drawCircle(c, radius = 1.5.dp.toPx(), center = pt)
                prev = pt
            }
        }
    }
}

private const val DAY_MS = 24 * 60 * 60_000L

/**
 * Start and end of a past range, each as a date and a time. Defaults to yesterday, the range most
 * often wanted after the fact; the end is held to now since nothing later has been measured.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpanPickerDialog(initialStart: Long, initialEnd: Long, onDismiss: () -> Unit, onPick: (start: Long, end: Long) -> Unit) {
    var start by remember { mutableStateOf(initialStart) }
    var end by remember { mutableStateOf(initialEnd) }
    // Which field a date or time dialog is open for: true for the start.
    var pickingDate by remember { mutableStateOf<Boolean?>(null) }
    var pickingTime by remember { mutableStateOf<Boolean?>(null) }
    val now = System.currentTimeMillis()
    val valid = end > start && start < now

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.save_range_span_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                @Composable
                fun row(label: Int, t: Long, isStart: Boolean) = Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Palette.text)
                    TextButton(onClick = { pickingDate = isStart }) { Text(dateLabel(t), fontFamily = Numeric) }
                    TextButton(onClick = { pickingTime = isStart }) { Text(timeLabel(t), fontFamily = Numeric) }
                }
                row(R.string.save_range_span_start, start, isStart = true)
                row(R.string.save_range_span_end, end, isStart = false)
                if (!valid) {
                    Text(stringResource(R.string.save_range_span_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(start, end.coerceAtMost(now)) }, enabled = valid) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )

    pickingDate?.let { forStart ->
        val t = if (forStart) start else end
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = localDayAsUtc(t),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= localDayAsUtc(now)
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = null },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { day ->
                        val moved = withLocalDay(t, day)
                        if (forStart) start = moved else end = moved
                    }
                    pickingDate = null
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = null }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(picker) }
    }

    pickingTime?.let { forStart ->
        val t = Calendar.getInstance().apply { timeInMillis = if (forStart) start else end }
        val picker = rememberTimePickerState(t.get(Calendar.HOUR_OF_DAY), t.get(Calendar.MINUTE), is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickingTime = null },
            title = { Text(stringResource(if (forStart) R.string.save_range_pick_title else R.string.save_range_pick_end_title)) },
            text = { TimePicker(picker) },
            confirmButton = {
                TextButton(onClick = {
                    t.set(Calendar.HOUR_OF_DAY, picker.hour)
                    t.set(Calendar.MINUTE, picker.minute)
                    if (forStart) start = t.timeInMillis else end = t.timeInMillis
                    pickingTime = null
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickingTime = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The date picker speaks in UTC midnights; this maps a local time to its day there. */
internal fun localDayAsUtc(t: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = t }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

/** [t] moved to the local day the picker's UTC midnight [utcDay] names, keeping its clock time. */
internal fun withLocalDay(t: Long, utcDay: Long): Long {
    val day = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcDay }
    return Calendar.getInstance().apply {
        timeInMillis = t
        set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

private fun dateLabel(t: Long): String = SimpleDateFormat("M/d (EEE)", Locale.getDefault()).format(Date(t))

private fun timeLabel(t: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(t))

/** "21:45", or "12/07 21:45" when the time is not today, so a range over midnight stays readable. */
private fun clockLabel(t: Long): String {
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val pattern = if (day.format(Date(t)) == day.format(Date())) "HH:mm" else "MM/dd HH:mm"
    return SimpleDateFormat(pattern, Locale.US).format(Date(t))
}

/** Toast/snackbar text after a save, naming the range instead of a minute count that "today" would make awkward. */
fun savedRangeMessage(resources: Resources, saved: SessionRecord): String =
    resources.getQuantityString(
        R.plurals.session_saved_range_toast,
        saved.sampleCount,
        clockLabel(saved.startT),
        clockLabel(saved.endT ?: System.currentTimeMillis()),
        saved.sampleCount,
    )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExportSessionDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    onExport: (ExportFormat) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(body, style = MaterialTheme.typography.bodyMedium, color = Palette.textDim)
                Button(
                    onClick = { onExport(ExportFormat.CSV) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.session_export_csv)) }
                OutlinedButton(
                    onClick = { onExport(ExportFormat.JSONL) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.session_export_jsonl)) }
                OutlinedButton(
                    onClick = { onExport(ExportFormat.GPX) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.session_export_gpx)) }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
