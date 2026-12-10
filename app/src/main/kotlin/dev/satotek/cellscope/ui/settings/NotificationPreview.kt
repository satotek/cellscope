package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.monitor.BodyField
import dev.satotek.cellscope.monitor.MetricField
import dev.satotek.cellscope.monitor.MonitorFormatter
import dev.satotek.cellscope.monitor.NotificationFields
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.monitor.monitorLabels
import dev.satotek.cellscope.ui.components.SettingTextStart
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette

/**
 * The ongoing notification as it would look now, built by the same formatter the service uses from
 * the live reading, so what is chosen below is exactly what appears in the shade. It is a sketch of
 * the system's layout, not a pixel copy: the shade's look belongs to the phone's maker.
 */
@Composable
internal fun NotificationPreview(vm: MainViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val fields by vm.notificationFields.collectAsStateWithLifecycle()
    val metric by vm.statusBarMetric.collectAsStateWithLifecycle()
    val style by vm.statusBarStyle.collectAsStateWithLifecycle()
    val appearance by vm.appearance.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val res = LocalResources.current
    val labels = remember(res) { monitorLabels(res) }
    val rx = history.lastSample?.rxBps
    val content = MonitorFormatter.format(s, recording = false, recordingStartedAtMs = null, monitoring = true, metric = metric, labels = labels, thresholds = appearance.thresholds, rxBps = rx, fields = fields)
    val icon = MonitorFormatter.formatIconSpec(s.serving, metric, rx)

    Column(Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The status bar: what the chip or the icon says.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.notif_preview_status_bar), style = MaterialTheme.typography.labelSmall, color = Palette.textDim, modifier = Modifier.width(88.dp))
            if (style == StatusBarStyle.CHIP) {
                Row(
                    Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.SignalCellularAlt, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(4.dp))
                    Text(content.shortCriticalText ?: "—", color = MaterialTheme.colorScheme.onPrimary, fontFamily = Numeric, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Column(Modifier.size(28.dp).clip(RoundedCornerShape(4.dp)).background(Palette.surface), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(icon?.top ?: "—", fontSize = 9.sp, lineHeight = 10.sp, fontFamily = Numeric, color = Palette.text, maxLines = 1)
                    icon?.bottom?.let { Text(it, fontSize = 9.sp, lineHeight = 10.sp, fontFamily = Numeric, color = Palette.text, maxLines = 1) }
                }
            }
        }
        // The notification itself.
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Palette.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(18.dp).clip(CircleShape).background(Palette.accent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.SignalCellularAlt, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimary)
                }
                Spacer(Modifier.width(8.dp))
                Text("${labels.appName} · ${content.subText}", style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            }
            Spacer(Modifier.size(4.dp))
            Text(content.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (content.text.isNotEmpty()) {
                Text(content.text, style = MaterialTheme.typography.bodySmall, color = Palette.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (content.metrics.isNotEmpty()) {
                Spacer(Modifier.size(6.dp))
                Row(Modifier.fillMaxWidth()) {
                    for (m in content.metrics) {
                        Column(Modifier.weight(1f)) {
                            Text(m.label, style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
                            Text(
                                m.intValue?.let { MonitorFormatter.fmtSigned(it) + (m.unit?.let { u -> " $u" } ?: "") } ?: m.text.orEmpty(),
                                fontFamily = Numeric,
                                style = MaterialTheme.typography.titleMedium,
                                color = Palette.text,
                            )
                        }
                    }
                }
            }
        }
        Text(stringResource(R.string.notif_preview_hint), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}

/** The text line's figures and the lock screen's, as chips numbered in the order they will appear. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotificationFieldsEditor(fields: NotificationFields, onChange: (NotificationFields) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.notif_fields_body), style = MaterialTheme.typography.labelLarge, color = Palette.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in BodyField.entries) {
                OrderedChip(bodyLabel(f), fields.body.indexOf(f)) { onChange(fields.toggle(f)) }
            }
        }
        Text(stringResource(R.string.notif_fields_metrics), style = MaterialTheme.typography.labelLarge, color = Palette.text, modifier = Modifier.padding(top = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in MetricField.entries) {
                OrderedChip(metricLabel(f), fields.metrics.indexOf(f)) {
                    val next = fields.toggle(f)
                    // A fourth pick is refused; say so by touch rather than silently doing nothing.
                    if (next == fields) haptics.performHapticFeedback(HapticFeedbackType.Reject)
                    onChange(next)
                }
            }
        }
        Text(stringResource(R.string.notif_fields_hint, NotificationFields.MAX_METRICS), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}

@Composable
private fun OrderedChip(label: String, index: Int, onClick: () -> Unit) {
    val on = index >= 0
    FilterChip(
        selected = on,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (on) {
            {
                Box(Modifier.size(18.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text("${index + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun bodyLabel(f: BodyField): String = when (f) {
    BodyField.PCI -> "PCI"
    BodyField.SINR -> "SINR"
    BodyField.RSRQ -> "RSRQ"
    BodyField.DOWNLINK -> stringResource(R.string.status_bar_downlink)
    BodyField.CELL_ID -> stringResource(R.string.notif_field_cell_id)
    BodyField.TAC -> "TAC"
    BodyField.ARFCN -> "ARFCN"
    BodyField.OTHER_SIM -> stringResource(R.string.notif_field_other_sim)
}

@Composable
private fun metricLabel(f: MetricField): String = when (f) {
    MetricField.RSRP -> "RSRP"
    MetricField.SINR -> "SINR"
    MetricField.RSRQ -> "RSRQ"
    MetricField.BAND -> stringResource(R.string.status_bar_band)
    MetricField.PCI -> "PCI"
    MetricField.DOWNLINK -> stringResource(R.string.status_bar_downlink)
}
