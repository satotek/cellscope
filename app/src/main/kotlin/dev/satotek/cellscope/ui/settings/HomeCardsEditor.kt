package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingTextStart
import dev.satotek.cellscope.ui.overview.HomeLayout
import dev.satotek.cellscope.ui.theme.Palette

/**
 * Order and show or hide Home's cards. Arrow buttons rather than drag handles: they work the same
 * with TalkBack and on a small screen, and a list of seven needs few moves.
 */
@Composable
internal fun HomeCardsEditor(vm: MainViewModel) {
    val stored by vm.homeCards.collectAsStateWithLifecycle()
    val slots = remember(stored) { HomeLayout.parse(stored) }
    fun save(next: List<dev.satotek.cellscope.ui.overview.HomeCardSlot>) = vm.setHomeCards(HomeLayout.format(next))
    SettingHeading(stringResource(R.string.home_cards_title), Icons.Outlined.Dashboard)
    Column {
        slots.forEachIndexed { i, slot ->
            val label = stringResource(slot.card.labelRes)
            Row(Modifier.fillMaxWidth().padding(start = SettingTextStart, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (slot.visible) Palette.text else Palette.textDim,
                    modifier = Modifier.weight(1f),
                )
                val up = stringResource(R.string.home_cards_up, label)
                val down = stringResource(R.string.home_cards_down, label)
                IconButton(onClick = { save(HomeLayout.move(slots, i, i - 1)) }, enabled = i > 0) {
                    Icon(Icons.Outlined.KeyboardArrowUp, up)
                }
                IconButton(onClick = { save(HomeLayout.move(slots, i, i + 1)) }, enabled = i < slots.lastIndex) {
                    Icon(Icons.Outlined.KeyboardArrowDown, down)
                }
                if (slot.card.canHide) {
                    Switch(
                        checked = slot.visible,
                        onCheckedChange = { save(HomeLayout.toggle(slots, slot.card)) },
                        modifier = Modifier.semantics { contentDescription = label },
                    )
                } else {
                    // A disabled switch reads as "off"; saying so is clearer for the one card that stays.
                    Text(
                        stringResource(R.string.home_cards_always),
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.textDim,
                        modifier = Modifier.widthIn(min = 52.dp),
                    )
                }
            }
        }
    }
}
