package dev.satotek.cellscope.ui.settings

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import dev.satotek.cellscope.R

/** One self-contained part of a settings page; a group is an ordered list of them. */
enum class SettingsBlock { APPEARANCE, HOME_CARDS, HUD, MONITORING, MEASURE, RECORDING, SNAPSHOTS_STORAGE, PRIVILEGE, RADIO, CELL_ID }

/**
 * The settings pages, grouped by what someone opens settings to do rather than by which part of the
 * app implements it: the floating HUD sits with Home and the notification because all three are
 * about what stays on screen, not with the theme. The radio controls sit with the privilege level
 * because none of them works without root or priv-app, so why one is greyed out is on the same page.
 */
enum class SettingsGroup(val id: String, @param:StringRes val title: Int, @param:StringRes val summary: Int, val icon: ImageVector, val blocks: List<SettingsBlock>) {
    LOOK("look", R.string.settings_group_look, R.string.settings_group_look_summary, Icons.Outlined.Palette, listOf(SettingsBlock.APPEARANCE)),
    HOME("home", R.string.settings_group_home, R.string.settings_group_home_summary, Icons.Outlined.Dashboard, listOf(SettingsBlock.HOME_CARDS, SettingsBlock.HUD, SettingsBlock.MONITORING)),
    MEASURE("measure", R.string.group_measure, R.string.settings_group_measure_summary, Icons.Outlined.Tune, listOf(SettingsBlock.MEASURE, SettingsBlock.CELL_ID)),
    RECORD("record", R.string.group_record, R.string.settings_group_record_summary, Icons.Outlined.Storage, listOf(SettingsBlock.RECORDING, SettingsBlock.SNAPSHOTS_STORAGE)),
    PRIVILEGE("privilege", R.string.settings_group_advanced, R.string.settings_group_advanced_summary, Icons.Outlined.AdminPanelSettings, listOf(SettingsBlock.PRIVILEGE, SettingsBlock.RADIO)),
    ;

    companion object {
        fun fromId(id: String?): SettingsGroup? = entries.firstOrNull { it.id == id }

        fun of(block: SettingsBlock): SettingsGroup = entries.first { block in it.blocks }
    }
}

/**
 * One searchable setting: its title as the row shows it, so a hit can find its row by that title,
 * and the line under it, which is searched too. [aliases] carries words people might type that
 * neither contains.
 */
data class SettingsEntry(val block: SettingsBlock, @param:StringRes val title: Int, @param:StringRes val summary: Int? = null, @param:StringRes val aliases: Int? = null)

/** Every setting a search can reach. A row missing here still works; it is only unfindable. */
val SETTINGS_INDEX = listOf(
    SettingsEntry(SettingsBlock.APPEARANCE, R.string.theme, aliases = R.string.settings_alias_theme),
    SettingsEntry(SettingsBlock.APPEARANCE, R.string.pure_black, R.string.pure_black_summary),
    SettingsEntry(SettingsBlock.APPEARANCE, R.string.home_pattern, R.string.home_pattern_summary),
    SettingsEntry(SettingsBlock.APPEARANCE, R.string.language),
    SettingsEntry(SettingsBlock.APPEARANCE, R.string.signal_colours, R.string.signal_colours_p1, R.string.settings_alias_thresholds),
    SettingsEntry(SettingsBlock.APPEARANCE, R.string.nav_style, R.string.nav_style_summary),
    SettingsEntry(SettingsBlock.APPEARANCE, R.string.keep_screen_on, R.string.keep_screen_on_summary),
    SettingsEntry(SettingsBlock.HOME_CARDS, R.string.home_edit_open, R.string.home_edit_open_summary, R.string.home_cards_title),
    SettingsEntry(SettingsBlock.HUD, R.string.pip_auto, R.string.pip_auto_summary),
    SettingsEntry(SettingsBlock.HUD, R.string.overlay, R.string.overlay_summary),
    SettingsEntry(SettingsBlock.HUD, R.string.hud_size),
    SettingsEntry(SettingsBlock.HUD, R.string.hud_opacity),
    SettingsEntry(SettingsBlock.MONITORING, R.string.bg_monitoring, R.string.bg_monitoring_summary, R.string.settings_alias_notification),
    SettingsEntry(SettingsBlock.MONITORING, R.string.status_bar_metric, R.string.status_bar_metric_summary, R.string.settings_alias_notification),
    SettingsEntry(SettingsBlock.MONITORING, R.string.notif_fields, R.string.notif_fields_summary, R.string.settings_alias_notification),
    SettingsEntry(SettingsBlock.MEASURE, R.string.poll_interval),
    SettingsEntry(SettingsBlock.MEASURE, R.string.ping, R.string.ping_summary),
    SettingsEntry(SettingsBlock.MEASURE, R.string.ping_host),
    SettingsEntry(SettingsBlock.MEASURE, R.string.speed_server),
    SettingsEntry(SettingsBlock.MEASURE, R.string.speed_kind, R.string.speed_kind_summary),
    SettingsEntry(SettingsBlock.MEASURE, R.string.speed_length, R.string.speed_length_summary),
    SettingsEntry(SettingsBlock.MEASURE, R.string.speed_cap, R.string.speed_cap_summary),
    SettingsEntry(SettingsBlock.RECORDING, R.string.always_record, R.string.always_record_summary),
    SettingsEntry(SettingsBlock.RECORDING, R.string.session_recording),
    SettingsEntry(SettingsBlock.RECORDING, R.string.recording_frame, R.string.recording_frame_summary),
    SettingsEntry(SettingsBlock.RECORDING, R.string.session_save_recent, R.string.session_save_recent_summary),
    SettingsEntry(SettingsBlock.RECORDING, R.string.gps, R.string.gps_summary, R.string.settings_alias_location),
    SettingsEntry(SettingsBlock.RECORDING, R.string.idle_mode, R.string.idle_mode_summary, R.string.settings_alias_doze),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.snapshot_include_location, R.string.snapshot_include_location_summary),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.snapshot_include_details, R.string.snapshot_include_details_summary),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.snapshot_include_device, R.string.snapshot_include_device_summary),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.snapshot_save_gallery, R.string.snapshot_save_gallery_summary),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.storage_usage),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.storage_retention_days, R.string.storage_retention_days_summary),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.storage_size_cap, R.string.storage_size_cap_summary),
    SettingsEntry(SettingsBlock.SNAPSHOTS_STORAGE, R.string.clear_history),
    SettingsEntry(SettingsBlock.PRIVILEGE, R.string.root_mode, R.string.root_mode_summary),
    SettingsEntry(SettingsBlock.PRIVILEGE, R.string.privapp_mode),
    SettingsEntry(SettingsBlock.PRIVILEGE, R.string.check_su, R.string.check_su_summary),
    SettingsEntry(SettingsBlock.RADIO, R.string.rat_lock, R.string.rat_lock_p1),
    SettingsEntry(SettingsBlock.RADIO, R.string.rat_tile_cycle, R.string.rat_tile_cycle_summary),
    SettingsEntry(SettingsBlock.RADIO, R.string.wifi),
    SettingsEntry(SettingsBlock.RADIO, R.string.airplane),
    SettingsEntry(SettingsBlock.RADIO, R.string.reconnect),
    SettingsEntry(SettingsBlock.CELL_ID, R.string.gnb_bits, R.string.gnb_bits_p1),
)

/** Entries whose title, summary or aliases contain every word of [query], case-insensitively. */
internal fun searchSettings(query: String, text: (Int) -> String): List<SettingsEntry> {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    return SETTINGS_INDEX.filter { e ->
        val hay = listOfNotNull(e.title, e.summary, e.aliases).joinToString(" ") { text(it) }.lowercase()
        words.all { it in hay }
    }
}
