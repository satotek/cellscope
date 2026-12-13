package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.speed.SpeedKind
import dev.satotek.cellscope.data.speed.SpeedPlan
import dev.satotek.cellscope.ui.comm.SPEED_CAP_CHOICES_MB
import dev.satotek.cellscope.ui.comm.SPEED_SECONDS_CHOICES
import dev.satotek.cellscope.ui.comm.capMb
import dev.satotek.cellscope.ui.comm.seconds
import dev.satotek.cellscope.ui.comm.speedCapLabel
import dev.satotek.cellscope.ui.comm.speedKindLabel
import dev.satotek.cellscope.ui.components.ChoiceChips
import dev.satotek.cellscope.ui.components.InfoButton
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingRow
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.components.UnderRow
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlin.math.roundToLong

@Composable
internal fun MeasureBlock(vm: MainViewModel, host: String, speedServer: String, onTextDialog: (String) -> Unit) {
    val interval by vm.pollIntervalMs.collectAsStateWithLifecycle()
    val pingOn by vm.pingEnabled.collectAsStateWithLifecycle()
    val plan by vm.speedPlan.collectAsStateWithLifecycle()
    Column {
        MeasureSectionContent(
            intervalMs = interval,
            pingEnabled = pingOn,
            host = host,
            speedServer = speedServer,
            onPollIntervalChange = vm::setPollInterval,
            onPingEnabledChange = vm::setPingEnabled,
            onTextDialog = onTextDialog,
        )
        SpeedPlanSettings(plan, vm::setSpeedKind, vm::setSpeedSeconds, vm::setSpeedCapMb)
    }
}

/** The saved defaults for a speed test; the start dialog can still change them for one run. */
@Composable
internal fun SpeedPlanSettings(
    plan: SpeedPlan,
    onKind: (SpeedKind) -> Unit,
    onSeconds: (Int) -> Unit,
    onCapMb: (Int) -> Unit,
) {
    SettingRow(stringResource(R.string.speed_kind), Icons.Outlined.Checklist, subtitle = { Text(stringResource(R.string.speed_kind_summary)) })
    ChoiceChips(SpeedKind.entries.map { it to speedKindLabel(it) }, plan.kind, onKind)
    SettingRow(stringResource(R.string.speed_length), Icons.Outlined.HourglassBottom, subtitle = { Text(stringResource(R.string.speed_length_summary)) })
    ChoiceChips(SPEED_SECONDS_CHOICES.map { it to stringResource(R.string.speed_length_value, it) }, plan.seconds, onSeconds, enabled = plan.kind != SpeedKind.LATENCY)
    SettingRow(stringResource(R.string.speed_cap), Icons.Outlined.DataUsage, subtitle = { Text(stringResource(R.string.speed_cap_summary)) })
    ChoiceChips(SPEED_CAP_CHOICES_MB.map { it to speedCapLabel(it) }, plan.capMb, onCapMb, enabled = plan.kind != SpeedKind.LATENCY)
}

/** How the NR cell identity splits into gNB and sector; only matters for reading 5G cell IDs. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun GnbBlock(vm: MainViewModel) {
    val gnbBits by vm.gnbBits.collectAsStateWithLifecycle()
    Column {
        SettingRow(
            stringResource(R.string.gnb_bits),
            Icons.Outlined.Numbers,
            subtitle = { Text(stringResource(R.string.gnb_bits_summary)) },
            trailing = { InfoButton(stringResource(R.string.gnb_bits), stringResource(R.string.gnb_bits_p1), stringResource(R.string.gnb_bits_p2)) },
        )
        ChoiceChips(listOf(22, 24, 26, 28, 32).map { it to "$it" }, gnbBits, { vm.setGnbBits(it) })
    }
}

/** Stateless body of the Measurement settings page so previews and tests do not need a ViewModel. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MeasureSectionContent(
    intervalMs: Long,
    pingEnabled: Boolean,
    host: String,
    speedServer: String,
    onPollIntervalChange: (Long) -> Unit = {},
    onPingEnabledChange: (Boolean) -> Unit = {},
    onTextDialog: (String) -> Unit = {},
) {
    val sliderState = rememberSliderState(
        value = intervalMs.toFloat(),
        steps = 8,
        trackRange = 500f..5000f,
    )
    LaunchedEffect(intervalMs) { sliderState.value = intervalMs.toFloat() }
    Column {
        SettingRow(
            stringResource(R.string.poll_interval),
            Icons.Outlined.Timer,
            subtitle = { Text(stringResource(R.string.poll_interval_summary)) },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${sliderState.value.roundToLong()} ms", fontFamily = Numeric, style = MaterialTheme.typography.bodyLarge, color = Palette.text)
                    InfoButton(stringResource(R.string.poll_interval), stringResource(R.string.poll_interval_p1), stringResource(R.string.poll_interval_p2))
                }
            },
        )
        UnderRow {
            Slider(
                state = sliderState,
                onValueChange = { sliderState.value = it },
                onValueChangeFinished = {
                    val next = sliderState.value.roundToLong()
                    if (next != intervalMs) onPollIntervalChange(next)
                },
            )
        }
        SwitchRow(
            stringResource(R.string.ping),
            Icons.Outlined.NetworkPing,
            pingEnabled,
            onPingEnabledChange,
            subtitle = stringResource(R.string.ping_summary),
            info = { InfoButton(stringResource(R.string.ping), stringResource(R.string.ping_p1), stringResource(R.string.ping_p2)) },
        )
        SettingRow(
            stringResource(R.string.ping_host),
            Icons.Outlined.Dns,
            subtitle = { Text(host, fontFamily = Numeric) },
            onClick = { onTextDialog("ping") },
            enabled = pingEnabled,
        )
        SettingRow(
            stringResource(R.string.speed_server),
            Icons.Outlined.Speed,
            subtitle = {
                Text(
                    speedServer.ifEmpty { stringResource(R.string.speed_server_auto) },
                    fontFamily = if (speedServer.isEmpty()) null else Numeric,
                )
            },
            onClick = { onTextDialog("speed") },
            trailing = { InfoButton(stringResource(R.string.speed_server), stringResource(R.string.speed_server_p1), stringResource(R.string.speed_server_p2)) },
        )
    }
}
