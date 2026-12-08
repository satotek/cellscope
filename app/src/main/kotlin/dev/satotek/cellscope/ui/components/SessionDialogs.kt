package dev.satotek.cellscope.ui.components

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

val RECENT_WINDOW_MINUTES = listOf(5, 15, 30, 60)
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SaveRecentDialog(
    onDismiss: () -> Unit,
    onSave: (minutes: Int) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.session_save_recent)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.session_save_recent_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.textDim,
                )
                RECENT_WINDOW_MINUTES.forEachIndexed { idx, m ->
                    val label = stringResource(R.string.session_recent_min, m)
                    if (idx == 0) {
                        Button(
                            onClick = { onSave(m) },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label) }
                    } else {
                        OutlinedButton(
                            onClick = { onSave(m) },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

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
