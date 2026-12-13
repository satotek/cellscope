package dev.satotek.cellscope.ui.comm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.speed.SpeedKind
import dev.satotek.cellscope.data.speed.SpeedPlan
import dev.satotek.cellscope.ui.theme.Palette

/** Per-direction caps offered, in MB; 0 is no cap. */
internal val SPEED_CAP_CHOICES_MB = listOf(0, 50, 100, 250, 500)
internal val SPEED_SECONDS_CHOICES = listOf(10, 5)

@Composable
internal fun speedKindLabel(k: SpeedKind): String = stringResource(
    when (k) {
        SpeedKind.FULL -> R.string.speed_kind_full
        SpeedKind.DOWNLOAD -> R.string.speed_kind_download
        SpeedKind.LATENCY -> R.string.speed_kind_latency
    },
)

@Composable
internal fun speedCapLabel(mb: Int): String = if (mb == 0) stringResource(R.string.speed_cap_off) else "$mb MB"

internal val SpeedPlan.capMb: Int get() = capBytes?.let { (it / 1_000_000L).toInt() } ?: 0
internal val SpeedPlan.seconds: Int get() = (phaseMs / 1_000L).toInt()

/** What the chosen plan will cost, so a test on a metered plan is never a surprise. */
@Composable
internal fun speedPlanDataNote(plan: SpeedPlan): String {
    val directions = when (plan.kind) {
        SpeedKind.FULL -> 2
        SpeedKind.DOWNLOAD -> 1
        SpeedKind.LATENCY -> 0
    }
    return when {
        directions == 0 -> stringResource(R.string.speed_data_latency)
        plan.capBytes != null -> stringResource(R.string.speed_data_capped, plan.capMb * directions)
        else -> stringResource(R.string.speed_confirm_body)
    }
}

/** The saved plan in one line, so the card says what pressing start will do. */
@Composable
internal fun speedPlanLine(plan: SpeedPlan): String =
    if (plan.kind == SpeedKind.LATENCY) {
        speedKindLabel(plan.kind)
    } else {
        stringResource(R.string.speed_plan_line, speedKindLabel(plan.kind), stringResource(R.string.speed_length_value, plan.seconds), speedCapLabel(plan.capMb))
    }

/** The three choices as chip rows, for a one-off change in the start dialog. */
@Composable
internal fun SpeedPlanPicker(plan: SpeedPlan, onChange: (SpeedPlan) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PickerRow(stringResource(R.string.speed_kind), SpeedKind.entries.map { it to speedKindLabel(it) }, plan.kind) { onChange(plan.copy(kind = it)) }
        if (plan.kind != SpeedKind.LATENCY) {
            PickerRow(
                stringResource(R.string.speed_length),
                SPEED_SECONDS_CHOICES.map { it to stringResource(R.string.speed_length_value, it) },
                plan.seconds,
            ) { onChange(plan.copy(phaseMs = it * 1_000L)) }
            PickerRow(stringResource(R.string.speed_cap), SPEED_CAP_CHOICES_MB.map { it to speedCapLabel(it) }, plan.capMb) {
                onChange(plan.copy(capBytes = it.takeIf { mb -> mb > 0 }?.let { mb -> mb * 1_000_000L }))
            }
        }
    }
}

@Composable
private fun <T> PickerRow(label: String, choices: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (id, text) ->
            FilterChip(selected = selected == id, onClick = { onSelect(id) }, label = { Text(text) })
        }
    }
}
