package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.components.groupItemShape
import dev.satotek.cellscope.ui.theme.Palette

/**
 * The way into settings: a search field over every setting, and the groups with a line naming what
 * each holds, so the right page is picked from the list rather than found by opening each in turn.
 */
@Composable
fun SettingsHub(onOpen: (SettingsGroup, SettingsEntry?) -> Unit) {
    val resources = LocalResources.current
    var query by rememberSaveable { mutableStateOf("") }
    val hits = remember(query, resources) { searchSettings(query) { resources.getString(it) } }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.settings_search)) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.settings_search_clear)) }
                    }
                },
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Palette.surface, focusedContainerColor = Palette.surface),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
        }
        if (query.isBlank()) {
            itemsIndexed(SettingsGroup.entries, key = { _, g -> g.id }) { i, g ->
                HubRow(
                    title = stringResource(g.title),
                    supporting = stringResource(g.summary),
                    icon = { Icon(g.icon, null, tint = Palette.accent) },
                    index = i,
                    count = SettingsGroup.entries.size,
                ) { onOpen(g, null) }
            }
        } else if (hits.isEmpty()) {
            item(key = "none") {
                Text(
                    stringResource(R.string.settings_search_none),
                    color = Palette.textDim,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            itemsIndexed(hits, key = { _, e -> "hit:${e.title}" }) { i, e ->
                val group = SettingsGroup.of(e.block)
                HubRow(
                    title = stringResource(e.title),
                    supporting = stringResource(group.title),
                    icon = { Icon(group.icon, null, tint = Palette.textDim) },
                    index = i,
                    count = hits.size,
                ) { onOpen(group, e) }
            }
        }
    }
}

@Composable
private fun HubRow(title: String, supporting: String, icon: @Composable () -> Unit, index: Int, count: Int, onClick: () -> Unit) {
    ListItem(
        leadingContent = icon,
        supportingContent = { Text(supporting, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) },
        trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim) },
        modifier = Modifier.clip(groupItemShape(index, count)).clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Palette.surface),
    ) { Text(title) }
}
