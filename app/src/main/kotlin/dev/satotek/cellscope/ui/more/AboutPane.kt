package dev.satotek.cellscope.ui.more

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.data.update.InstallState
import dev.satotek.cellscope.data.update.NoteLine
import dev.satotek.cellscope.data.update.Releases
import dev.satotek.cellscope.data.update.UpdateState
import dev.satotek.cellscope.ui.components.KeyValueRow
import dev.satotek.cellscope.ui.components.Panel
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.components.Tag
import dev.satotek.cellscope.ui.components.labelRes
import dev.satotek.cellscope.ui.theme.Mono
import dev.satotek.cellscope.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Publication facts in one place; strings.xml stays for translatable labels only. */
object AppInfo {
    const val AUTHOR = "satotek"
    const val AUTHOR_URL = "https://satotek.dev"
    const val SOURCE_URL = "https://github.com/satotek/cellscope"
    const val LICENSE = "MIT"
    const val COPYRIGHT = "© 2026 satotek"
}

@Composable
internal fun AboutPane(
    state: Snapshot,
    privApp: PrivAppInstaller.State?,
    onOpen: (String) -> Unit,
    update: UpdateState = UpdateState.Unknown,
    updateAuto: Boolean = true,
    onCheckUpdate: () -> Unit = {},
    onUpdateAuto: (Boolean) -> Unit = {},
    install: InstallState = InstallState.Idle,
    canInstall: Boolean = false,
    onInstall: () -> Unit = {},
    onDismissInstall: () -> Unit = {},
) {
    val context = LocalContext.current
    val pkgInfo = remember {
        runCatching {
            val pm = context.packageManager
            pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        }.getOrNull()
    }
    val version = pkgInfo?.versionName ?: "—"
    val code = pkgInfo?.longVersionCode ?: 0L
    val icon = remember { runCatching { context.packageManager.getApplicationIcon(context.packageName).toBitmap(192, 192).asImageBitmap() }.getOrNull() }
    val debug = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val ksu = when (privApp) {
        PrivAppInstaller.State.ACTIVE -> stringResource(R.string.privapp_active)
        PrivAppInstaller.State.PENDING_REBOOT -> stringResource(R.string.privapp_pending_reboot)
        PrivAppInstaller.State.PENDING_REMOVAL -> stringResource(R.string.privapp_pending_removal)
        PrivAppInstaller.State.NOT_INSTALLED -> stringResource(R.string.privapp_inactive)
        null -> if (state.privilege == PrivilegeLevel.PRIV_APP) stringResource(R.string.privapp_active) else stringResource(R.string.privapp_inactive)
    }
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Image(icon, null, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)))
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("CellScope", style = MaterialTheme.typography.headlineSmall, color = Palette.text)
                    Text(
                        "$version ($code) · ${stringResource(if (debug) R.string.build_debug else R.string.build_release)}",
                        fontFamily = Mono,
                        fontSize = 13.sp,
                        color = Palette.textDim,
                    )
                    Text(AppInfo.COPYRIGHT, style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
                }
            }
        }
        item {
            Panel {
                KeyValueRow(stringResource(R.string.about_privilege), stringResource(state.privilege.labelRes()))
                KeyValueRow(
                    stringResource(R.string.about_permissions),
                    stringResource(if (state.permissionsGranted) R.string.status_perm_ok else R.string.status_perm_missing),
                )
                KeyValueRow(stringResource(R.string.about_ksu), ksu)
                KeyValueRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                KeyValueRow(stringResource(R.string.about_device), "${Build.MANUFACTURER} ${Build.MODEL}")
            }
        }
        item {
            UpdatePanel(
                update, updateAuto, privApp == PrivAppInstaller.State.ACTIVE, onCheckUpdate, onUpdateAuto, ::open,
                install, canInstall, silent = state.root.available == true, onInstall, onDismissInstall,
            )
        }
        item {
            Panel(padding = 0.dp) {
                LinkRow(stringResource(R.string.about_author), AppInfo.AUTHOR, external = true) { open(AppInfo.AUTHOR_URL) }
                HorizontalDivider(color = Palette.outline)
                LinkRow(stringResource(R.string.about_source), AppInfo.SOURCE_URL.removePrefix("https://"), external = true) { open(AppInfo.SOURCE_URL) }
                HorizontalDivider(color = Palette.outline)
                LinkRow(stringResource(R.string.about_license), AppInfo.LICENSE) { onOpen("license") }
                HorizontalDivider(color = Palette.outline)
                LinkRow(stringResource(R.string.about_oss), null) { onOpen("oss") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdatePanel(
    update: UpdateState,
    auto: Boolean,
    privApp: Boolean,
    onCheck: () -> Unit,
    onAuto: (Boolean) -> Unit,
    open: (String) -> Unit,
    install: InstallState,
    canInstall: Boolean,
    silent: Boolean,
    onInstall: () -> Unit,
    onDismissInstall: () -> Unit,
) {
    val time = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }
    var confirm by remember { mutableStateOf(false) }
    val installing = install is InstallState.Downloading || install == InstallState.Verifying ||
        install == InstallState.Installing || install is InstallState.NeedsConfirmation
    val checkedAt = when (update) {
        is UpdateState.UpToDate -> update.checkedAt
        is UpdateState.Available -> update.checkedAt
        is UpdateState.Failed -> update.checkedAt
        else -> null
    }
    Panel(padding = 0.dp) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 12.dp)) {
            Text(stringResource(R.string.update_title).uppercase(), style = MaterialTheme.typography.labelSmall, color = Palette.textDim)
            Spacer(Modifier.height(10.dp))
            Text(
                when (update) {
                    UpdateState.Unknown -> stringResource(R.string.update_unknown)
                    UpdateState.Checking -> stringResource(R.string.update_checking)
                    is UpdateState.UpToDate -> stringResource(R.string.update_up_to_date, update.latest.version)
                    is UpdateState.Available -> stringResource(R.string.update_available, update.latest.version)
                    is UpdateState.Failed -> stringResource(R.string.update_failed, update.message)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = when (update) {
                    is UpdateState.Available -> Palette.accent
                    is UpdateState.Failed -> Palette.poor
                    else -> Palette.text
                },
            )
            checkedAt?.takeIf { it > 0 }?.let {
                Text(stringResource(R.string.update_checked_at, time.format(Date(it))), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
            }
            val notes = (update as? UpdateState.Available)?.latest?.notes?.let { Releases.noteLines(it) }.orEmpty()
            if (notes.isNotEmpty()) {
                var expanded by remember { mutableStateOf(false) }
                Column(Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.labelMedium, color = Palette.textDim)
                    ReleaseNotes(if (expanded) notes else notes.take(NOTES_PREVIEW))
                    if (notes.size > NOTES_PREVIEW) {
                        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                            Text(stringResource(if (expanded) R.string.update_notes_less else R.string.update_notes_more))
                        }
                    }
                }
            }
            if (update is UpdateState.Available && !canInstall) {
                Text(stringResource(R.string.update_debug_hint), style = MaterialTheme.typography.bodySmall, color = Palette.textDim, modifier = Modifier.padding(top = 4.dp))
            }
            when (install) {
                is InstallState.Downloading -> {
                    Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))
                    val f = install.fraction
                    if (f == null) {
                        LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                    } else {
                        LinearWavyProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }

                // Verifying and a root install take seconds with nothing else moving; a bare line of
                // text there looks like the download hung.
                InstallState.Verifying -> {
                    Text(stringResource(R.string.update_verifying), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }

                InstallState.Installing -> {
                    Text(stringResource(if (silent) R.string.update_installing_root else R.string.update_installing), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }

                // Waiting on the system prompt, so nothing is in progress on our side.
                is InstallState.NeedsConfirmation ->
                    Text(stringResource(if (silent) R.string.update_installing_root else R.string.update_installing), style = MaterialTheme.typography.bodySmall, color = Palette.text, modifier = Modifier.padding(top = 6.dp))

                is InstallState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.update_install_failed, install.message), style = MaterialTheme.typography.bodySmall, color = Palette.poor, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismissInstall) { Text(stringResource(R.string.close)) }
                }

                InstallState.Idle -> {}
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (update is UpdateState.Available && canInstall && update.latest.apkUrl != null) {
                    Button(onClick = { confirm = true }, enabled = !installing) { Text(stringResource(R.string.update_install)) }
                }
                OutlinedButton(onClick = onCheck, enabled = update != UpdateState.Checking && !installing) { Text(stringResource(R.string.update_check)) }
            }
            if (update is UpdateState.Available) {
                TextButton(onClick = { open(update.latest.url) }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.update_open)) }
            }
            if (confirm && update is UpdateState.Available) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text(stringResource(R.string.update_install_title, update.latest.version)) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text(
                                stringResource(
                                    when {
                                        silent && privApp -> R.string.update_install_body_privapp
                                        silent -> R.string.update_install_body_root
                                        else -> R.string.update_install_body
                                    },
                                ),
                            )
                            if (notes.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.update_notes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Palette.textDim,
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                                ReleaseNotes(notes)
                            }
                        }
                    },
                    confirmButton = {
                        Button(onClick = {
                            confirm = false
                            onInstall()
                        }) { Text(stringResource(R.string.update_install)) }
                    },
                    dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
                )
            }
        }
        HorizontalDivider(color = Palette.outline)
        SwitchRow(
            title = stringResource(R.string.update_auto),
            icon = Icons.Outlined.Update,
            checked = auto,
            onCheckedChange = onAuto,
            subtitle = stringResource(R.string.update_auto_desc),
        )
    }
}

private const val NOTES_PREVIEW = 6

@Composable
private fun ReleaseNotes(lines: List<NoteLine>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { line ->
            if (line.heading) {
                Text(line.text, style = MaterialTheme.typography.titleSmall, color = Palette.text, modifier = Modifier.padding(top = 4.dp))
            } else {
                Text("• ${line.text}", fontSize = 13.sp, color = Palette.text)
            }
        }
    }
}

@Composable
private fun LinkRow(title: String, value: String?, external: Boolean = false, onClick: () -> Unit) {
    ListItem(
        supportingContent = value?.let { { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) } },
        trailingContent = {
            Icon(if (external) Icons.AutoMirrored.Outlined.OpenInNew else Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.textDim)
        },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(title)
    }
}

/** Plain-text asset rendered as-is inside a card; the file is the legal record, so no markdown styling. */
@Composable
internal fun AssetTextPane(name: String) {
    val context = LocalContext.current
    val text = remember(name) { runCatching { context.assets.open(name).bufferedReader().readText() }.getOrElse { "—" } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Panel { Text(text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.text) }
    }
}

private data class Notice(val name: String, val author: String, val license: String, val url: String)

/** Keep in sync with THIRD_PARTY.md at the repo root — that file is the record, this list is the UI. */
private val ossNotices = listOf(
    Notice("Kotlin", "JetBrains s.r.o.", "Apache-2.0", "https://github.com/JetBrains/kotlin"),
    Notice("AndroidX core · activity · lifecycle", "The Android Open Source Project", "Apache-2.0", "https://android.googlesource.com/platform/frameworks/support"),
    Notice("Jetpack Compose · Material 3", "The Android Open Source Project", "Apache-2.0", "https://developer.android.com/jetpack/compose"),
    Notice("Material Symbols", "Google LLC", "Apache-2.0", "https://github.com/google/material-design-icons"),
    Notice("OkHttp / Okio", "Square, Inc.", "Apache-2.0", "https://github.com/square/okhttp"),
    Notice("MapLibre Native", "MapLibre contributors", "BSD-2-Clause", "https://github.com/maplibre/maplibre-native"),
)

@Composable
internal fun OssPane() {
    val context = LocalContext.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column {
                Text(stringResource(R.string.oss_map), style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                Panel(padding = 0.dp) {
                    ListItem(
                        supportingContent = { Text("openfreemap.org · MIT", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://openfreemap.org") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) {
                        Text("OpenFreeMap")
                    }
                    HorizontalDivider(color = Palette.outline)
                    ListItem(
                        supportingContent = { Text("© OpenMapTiles · openmaptiles.org", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://www.openmaptiles.org/") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) {
                        Text("OpenMapTiles")
                    }
                    HorizontalDivider(color = Palette.outline)
                    ListItem(
                        supportingContent = { Text("© OpenStreetMap contributors · ODbL 1.0", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://www.openstreetmap.org/copyright") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) {
                        Text("OpenStreetMap")
                    }
                    HorizontalDivider(color = Palette.outline)
                    ListItem(
                        supportingContent = { Text("openfreemap.org/tos", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://openfreemap.org/tos/") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) {
                        Text(stringResource(R.string.oss_tile_policy))
                    }
                }
            }
        }
        item {
            Column {
                Text(stringResource(R.string.speed_test), style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                Panel(padding = 0.dp) {
                    ListItem(
                        supportingContent = { Text("measurementlab.net", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                        trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                        modifier = Modifier.clickable { open("https://www.measurementlab.net/") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) {
                        Text("Measurement Lab (NDT7)")
                    }
                }
            }
        }
        item {
            Column {
                Text(stringResource(R.string.oss_libraries), style = MaterialTheme.typography.labelLarge, color = Palette.accent, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                Panel(padding = 0.dp) {
                    ossNotices.forEachIndexed { i, n ->
                        ListItem(
                            supportingContent = { Text(n.author, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Tag(n.license)
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim)
                                }
                            },
                            modifier = Modifier.clickable { open(n.url) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        ) {
                            Text(n.name)
                        }
                        if (i != ossNotices.lastIndex) HorizontalDivider(color = Palette.outline)
                    }
                }
            }
        }
        item {
            Panel(padding = 0.dp) {
                ListItem(
                    supportingContent = { Text("apache.org/licenses/LICENSE-2.0", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = Palette.textDim) },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Palette.textDim) },
                    modifier = Modifier.clickable { open("https://www.apache.org/licenses/LICENSE-2.0") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) {
                    Text("Apache License 2.0")
                }
            }
        }
    }
}
