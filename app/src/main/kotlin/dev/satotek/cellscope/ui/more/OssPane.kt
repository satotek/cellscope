package dev.satotek.cellscope.ui.more

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.theme.Code
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun OssPane(libraries: List<OssLibrary>? = null) {
    val context = LocalContext.current
    val resources = LocalResources.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
    val loaded by produceState(libraries.orEmpty(), libraries) {
        if (libraries == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    OssLibraries.parse(resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() })
                }.getOrDefault(emptyList())
            }
        }
    }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Column(Modifier.padding(bottom = 12.dp)) {
                SectionLabel(stringResource(R.string.oss_map))
                Panel(padding = 0.dp) {
                    LinkItem("OpenFreeMap", "openfreemap.org · MIT") { open("https://openfreemap.org") }
                    HorizontalDivider(color = Palette.outline)
                    LinkItem("OpenMapTiles", "© OpenMapTiles · openmaptiles.org") { open("https://www.openmaptiles.org/") }
                    HorizontalDivider(color = Palette.outline)
                    LinkItem("OpenStreetMap", "© OpenStreetMap contributors · ODbL 1.0") { open("https://www.openstreetmap.org/copyright") }
                    HorizontalDivider(color = Palette.outline)
                    LinkItem(stringResource(R.string.oss_tile_policy), "openfreemap.org/tos") { open("https://openfreemap.org/tos/") }
                }
            }
        }
        item {
            Column(Modifier.padding(bottom = 12.dp)) {
                SectionLabel(stringResource(R.string.speed_test))
                Panel(padding = 0.dp) {
                    LinkItem("Measurement Lab (NDT7)", "measurementlab.net") { open("https://www.measurementlab.net/") }
                }
            }
        }
        item {
            Column(Modifier.padding(bottom = 12.dp)) {
                SectionLabel(stringResource(R.string.oss_carriers))
                Panel(padding = 0.dp) {
                    LinkItem("Wikipedia — Mobile network codes", stringResource(R.string.oss_carriers_note)) {
                        open("https://en.wikipedia.org/wiki/Mobile_country_code")
                    }
                    HorizontalDivider(color = Palette.outline)
                    LinkItem("CC BY-SA 4.0", "creativecommons.org/licenses/by-sa/4.0") {
                        open("https://creativecommons.org/licenses/by-sa/4.0/")
                    }
                }
            }
        }
        item { SectionLabel(stringResource(R.string.oss_libraries_count, loaded.size)) }
        // One lazy item per library: the list runs to ~90 rows, too many to compose as one panel.
        itemsIndexed(loaded, key = { _, lib -> lib.id }) { i, lib ->
            Column(Modifier.clip(groupShape(i, loaded.size)).background(Palette.surface)) {
                if (i > 0) HorizontalDivider(color = Palette.outline)
                LibraryItem(lib) { selectedId = lib.id }
            }
        }
    }

    loaded.firstOrNull { it.id == selectedId }?.let { lib ->
        LicenseDialog(lib, onOpen = ::open, onDismiss = { selectedId = null })
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
}

/** Rows of one visual panel split across lazy items: only the ends get the panel's corners. */
@Composable
private fun groupShape(index: Int, count: Int) = MaterialTheme.shapes.extraLarge.let { s ->
    val none = CornerSize(0.dp)
    when {
        count == 1 -> s
        index == 0 -> s.copy(bottomStart = none, bottomEnd = none)
        index == count - 1 -> s.copy(topStart = none, topEnd = none)
        else -> s.copy(all = none)
    }
}

@Composable
private fun LinkItem(title: String, value: String, onClick: () -> Unit) {
    ListItem(
        supportingContent = { Text(value, fontFamily = Code, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(title)
    }
}

@Composable
private fun LibraryItem(lib: OssLibrary, onClick: () -> Unit) {
    ListItem(
        supportingContent = lib.authors?.let { { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) } },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lib.version?.let { Text(it, fontFamily = Code, fontSize = 12.sp, color = Palette.textDim) }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    lib.licenses.forEach { Tag(it.spdxId) }
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(lib.name)
    }
}

@Composable
private fun LicenseDialog(lib: OssLibrary, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val assets = LocalContext.current.assets
    val texts = remember(lib) { lib.licenses.map { it to OssLibraries.text(assets, lib, it) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(lib.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    listOfNotNull(lib.version, lib.authors).joinToString(" · "),
                    fontFamily = Code,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                )
                texts.forEach { (license, text) ->
                    Text(license.name, style = MaterialTheme.typography.titleSmall, color = Palette.text, modifier = Modifier.padding(top = 8.dp))
                    Text(text ?: license.url.orEmpty(), fontFamily = Code, fontSize = 11.sp, lineHeight = 15.sp, color = Palette.text)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = lib.website?.let { url -> { TextButton(onClick = { onOpen(url) }) { Text(stringResource(R.string.oss_website)) } } },
        modifier = Modifier.fillMaxWidth(),
    )
}
