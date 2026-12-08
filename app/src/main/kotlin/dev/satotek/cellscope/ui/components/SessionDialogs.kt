package dev.satotek.cellscope.ui.components

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import dev.satotek.cellscope.data.HistoryStore
import dev.satotek.cellscope.data.storage.RangePreview
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.ui.theme.Mono
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.storage.ExportFormat
import dev.satotek.cellscope.ui.theme.Palette

private val RETROACTIVE_WINDOW_MINUTES = listOf(0, 5, 15, 30, 60)

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun StartRecordingDialog(
    onDismiss: () -> Unit,
    onStart: (retroactiveMinutes: Int) -> Unit,
) {
    var retroMinutes by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_start_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.session_retroactive_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.textDim,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RETROACTIVE_WINDOW_MINUTES.forEach { m ->
                        val label = if (m == 0) {
                            stringResource(R.string.session_retroactive_now)
                        } else {
                            stringResource(R.string.session_retroactive_min, m)
                        }
                        FilterChip(
                            selected = retroMinutes == m,
                            onClick = { retroMinutes = m },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onStart(retroMinutes) },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.session_start_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** A choice of where a "save recent" range starts; it always ends now. */
private sealed interface RangeStart {
    fun startAt(now: Long): Long
    data class Minutes(val minutes: Int) : RangeStart {
        override fun startAt(now: Long) = now - minutes * 60_000L
    }
    data object Today : RangeStart {
        override fun startAt(now: Long): Long = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    data class At(val t: Long) : RangeStart {
        override fun startAt(now: Long) = t
    }
}

private val SHORT_RANGES = listOf(5, 15, 30, 60)

/**
 * Pick a range, check what it holds, then save. Choosing and committing are separate steps because
 * a saved session outlives the dialog, and the preview answers "does this include what I saw?"
 * before it is kept. Ranges beyond the in-memory hour need always-record, which keeps days in SQLite.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SaveRecentDialog(
    alwaysRecord: Boolean,
    loadPreview: suspend (startAt: Long) -> RangePreview,
    onDismiss: () -> Unit,
    onSave: (startAt: Long) -> Unit,
) {
    var choice by remember { mutableStateOf<RangeStart>(RangeStart.Minutes(15)) }
    var picking by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<RangePreview?>(null) }
    // Without always-record only the in-memory hour exists, so nothing older can be saved.
    val earliest = { now: Long -> if (alwaysRecord) Long.MIN_VALUE else now - HistoryStore.RETENTION_MS }
    LaunchedEffect(choice) {
        preview = null
        val now = System.currentTimeMillis()
        preview = loadPreview(choice.startAt(now).coerceAtLeast(earliest(now)))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_save_recent)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SHORT_RANGES.forEach { m ->
                        val label = if (m == 60) stringResource(R.string.save_range_hours, 1) else stringResource(R.string.save_range_min, m)
                        FilterChip(choice == RangeStart.Minutes(m), { choice = RangeStart.Minutes(m) }, { Text(label) })
                    }
                    if (alwaysRecord) {
                        FilterChip(choice == RangeStart.Minutes(180), { choice = RangeStart.Minutes(180) },
                            { Text(stringResource(R.string.save_range_hours, 3)) })
                        FilterChip(choice == RangeStart.Today, { choice = RangeStart.Today },
                            { Text(stringResource(R.string.save_range_today)) })
                    }
                    val at = choice as? RangeStart.At
                    FilterChip(
                        selected = at != null,
                        onClick = { picking = true },
                        label = { Text(at?.let { stringResource(R.string.save_range_from, clockLabel(it.t)) } ?: stringResource(R.string.save_range_pick)) },
                        leadingIcon = { Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)) },
                    )
                }
                RangePreviewGraph(preview)
                Text(
                    preview?.let { p ->
                        if (p.sampleCount == 0) stringResource(R.string.save_range_empty)
                        else stringResource(R.string.save_range_summary, clockLabel(p.fromT), clockLabel(p.toT),
                            NumberFormat.getIntegerInstance().format(p.sampleCount), p.cellChanges)
                    } ?: "…",
                    style = MaterialTheme.typography.bodyMedium, fontFamily = Mono, color = Palette.text,
                )
                if (!alwaysRecord) {
                    Text(stringResource(R.string.save_range_memory_only), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val now = System.currentTimeMillis()
                    val requested = choice.startAt(now).coerceAtLeast(earliest(now))
                    onSave(preview?.fromT?.coerceAtLeast(requested) ?: requested)
                },
                enabled = (preview?.sampleCount ?: 0) > 0,
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.save_range_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )

    if (picking) {
        val initial = Calendar.getInstance().apply { add(Calendar.MINUTE, -30) }
        val state = rememberTimePickerState(initial.get(Calendar.HOUR_OF_DAY), initial.get(Calendar.MINUTE), is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.save_range_pick_title)) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = {
                    picking = false
                    val now = System.currentTimeMillis()
                    val t = Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, state.hour); set(Calendar.MINUTE, state.minute)
                        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        // A time later than now means that time yesterday: the range always ends now.
                        if (timeInMillis > now) add(Calendar.DAY_OF_MONTH, -1)
                    }.timeInMillis
                    choice = RangeStart.At(t)
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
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
                if (v == null) { prev = null; continue }
                val pt = Offset(step * (i + 0.5f), y(v))
                val c = colours?.getOrNull(i) ?: tick
                prev?.let { drawLine(c, it, pt, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
                    ?: drawCircle(c, radius = 1.5.dp.toPx(), center = pt)
                prev = pt
            }
        }
    }
}

/** "21:45", or "12/07 21:45" when the time is not today, so a range over midnight stays readable. */
private fun clockLabel(t: Long): String {
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val pattern = if (day.format(Date(t)) == day.format(Date())) "HH:mm" else "MM/dd HH:mm"
    return SimpleDateFormat(pattern, Locale.US).format(Date(t))
}

/** Toast/snackbar text after a save, naming the range instead of a minute count that "today" would make awkward. */
fun savedRangeMessage(resources: Resources, saved: SessionRecord): String =
    resources.getString(R.string.session_saved_range_toast, clockLabel(saved.startT), clockLabel(saved.endT ?: System.currentTimeMillis()), saved.sampleCount)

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
