package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.satotek.cellscope.MainViewModel
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.components.SettingHeading
import dev.satotek.cellscope.ui.components.SettingRow
import dev.satotek.cellscope.ui.theme.Palette

/**
 * Home's cards are arranged on Home itself, where each card is seen as it will look; this row only
 * opens that editor. The editor carries move-up/down actions for TalkBack, which the arrow buttons
 * here used to provide.
 */
@Composable
internal fun HomeCardsEditor(vm: MainViewModel) {
    Column {
        SettingHeading(stringResource(R.string.home_cards_title), Icons.Outlined.Dashboard)
        SettingRow(
            stringResource(R.string.home_edit_open),
            Icons.Outlined.Edit,
            subtitle = { Text(stringResource(R.string.home_edit_open_summary)) },
            onClick = { vm.setHomeEditing(true) },
            trailing = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim) },
        )
    }
}
