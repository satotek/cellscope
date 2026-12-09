package dev.satotek.cellscope.data.settings

import android.content.Context
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.overlay.HudSize

/** Retains the existing keys so upgrades and backup restoration share the same format. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var pollIntervalMs: Long
        get() = prefs.getLong("poll_ms", 1000L)
        set(value) { prefs.edit().putLong("poll_ms", value).apply() }

    var pingHost: String
        get() = prefs.getString("ping_host", "1.1.1.1") ?: "1.1.1.1"
        set(value) { prefs.edit().putString("ping_host", value).apply() }

    var pingEnabled: Boolean
        get() = prefs.getBoolean("ping_on", true)
        set(value) { prefs.edit().putBoolean("ping_on", value).apply() }

    var speedServer: String
        get() = prefs.getString("speed_server", "") ?: ""
        set(value) { prefs.edit().putString("speed_server", value).apply() }

    /** "system" | "light" | "dark". The old fourth mode "black" is dark with [pureBlack], which defaults on. */
    var themeMode: String
        get() = when (val mode = prefs.getString("theme", "system") ?: "system") { "black" -> "dark"; else -> mode }
        set(value) { prefs.edit().putString("theme", value).apply() }

    var pureBlack: Boolean
        get() = prefs.getBoolean("pure_black", true)
        set(value) { prefs.edit().putBoolean("pure_black", value).apply() }

    /** ARGB of the colour the scheme is generated from; 0 takes it from the wallpaper instead. */
    var accentSeed: Int
        get() = prefs.getInt("accent_seed", 0)
        set(value) { prefs.edit().putInt("accent_seed", value).apply() }

    // Off by default: while the PiP window shows, Android treats the app as on screen and hides
    // its status-bar chip, which made the chip look broken on Home.
    var pipAuto: Boolean
        get() = prefs.getBoolean("pip_auto", false)
        set(value) { prefs.edit().putBoolean("pip_auto", value).apply() }

    var overlayEnabled: Boolean
        get() = prefs.getBoolean("overlay", false)
        set(value) { prefs.edit().putBoolean("overlay", value).apply() }

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(value) { prefs.edit().putBoolean("keep_screen_on", value).apply() }

    /** Whether GPS updates are requested; location permission is still required by Android for cell info. */
    var gpsEnabled: Boolean
        get() = prefs.getBoolean("gps_enabled", true)
        set(value) { prefs.edit().putBoolean("gps_enabled", value).apply() }

    var snapshotIncludeLocation: Boolean
        get() = prefs.getBoolean("snapshot_include_location", true)
        set(value) { prefs.edit().putBoolean("snapshot_include_location", value).apply() }

    var snapshotSaveGallery: Boolean
        get() = prefs.getBoolean("snapshot_save_gallery", true)
        set(value) { prefs.edit().putBoolean("snapshot_save_gallery", value).apply() }

    /** Off by default: the card is meant to be shared, and most readers only want the headline. */
    var snapshotIncludeDetails: Boolean
        get() = prefs.getBoolean("snapshot_include_details", false)
        set(value) { prefs.edit().putBoolean("snapshot_include_details", value).apply() }

    var snapshotIncludeDevice: Boolean
        get() = prefs.getBoolean("snapshot_include_device", true)
        set(value) { prefs.edit().putBoolean("snapshot_include_device", value).apply() }

    var gnbBits: Int
        get() = prefs.getInt("gnb_bits", 24)
        set(value) { prefs.edit().putInt("gnb_bits", value).apply() }

    var updateAuto: Boolean
        get() = prefs.getBoolean("update_auto", true)
        set(value) { prefs.edit().putBoolean("update_auto", value).apply() }

    /** Absent until the user toggles root mode, so first launch still auto-enables when su is available. */
    var rootEnabled: Boolean?
        get() = if (prefs.contains("root_enabled")) prefs.getBoolean("root_enabled", true) else null
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("root_enabled") else putBoolean("root_enabled", value)
            }.apply()
        }
    var signalThresholds: SignalThresholds
        get() = SignalThresholds.fromKey(prefs.getString("signal_thresholds", SignalThresholds.STANDARD.key))
        set(value) { prefs.edit().putString("signal_thresholds", value.key).apply() }

    var hudSize: HudSize
        get() = HudSize.fromKey(prefs.getString("hud_size", HudSize.STANDARD.key))
        set(value) { prefs.edit().putString("hud_size", value.key).apply() }

    var hudOpacity: Int
        get() = prefs.getInt("hud_opacity", 100).coerceIn(60, 100)
        set(value) { prefs.edit().putInt("hud_opacity", value.coerceIn(60, 100)).apply() }

    /** Saved overlay origin in dp; null uses the default top-left offset. */
    var hudPosDp: Pair<Int, Int>?
        get() = if (prefs.contains("hud_x_dp") && prefs.contains("hud_y_dp")) {
            prefs.getInt("hud_x_dp", 24) to prefs.getInt("hud_y_dp", 120)
        } else null
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("hud_x_dp").remove("hud_y_dp")
                else putInt("hud_x_dp", value.first).putInt("hud_y_dp", value.second)
            }.apply()
        }

    var ratTileCycle: List<RatLock.Mode>
        get() {
            val raw = prefs.getString("rat_tile_cycle", null) ?: return RatLock.DEFAULT_CYCLE
            val parsed = raw.split(',').mapNotNull { name -> RatLock.Mode.entries.firstOrNull { it.name == name } }
            return RatLock.normalizeCycle(parsed)
        }
        set(value) {
            val clean = RatLock.normalizeCycle(value)
            prefs.edit().putString("rat_tile_cycle", clean.joinToString(",") { it.name }).apply()
        }

    var backgroundMonitoring: Boolean
        get() = prefs.getBoolean("bg_monitoring", false)
        set(value) { prefs.edit().putBoolean("bg_monitoring", value).apply() }

    var statusBarMetric: StatusBarMetric
        get() = StatusBarMetric.fromKey(prefs.getString("status_bar_metric", StatusBarMetric.RAT_RSRP.key))
        set(value) { prefs.edit().putString("status_bar_metric", value.key).apply() }

    var statusBarStyle: StatusBarStyle
        get() = StatusBarStyle.fromKey(prefs.getString("status_bar_style", StatusBarStyle.CHIP.key))
        set(value) { prefs.edit().putString("status_bar_style", value.key).apply() }

    var mapTrackMetric: TrackMetric
        get() = TrackMetric.fromKey(prefs.getString("map_track_metric", TrackMetric.RSRP.key))
        set(value) { prefs.edit().putString("map_track_metric", value.key).apply() }

    var mapShowSites: Boolean
        get() = prefs.getBoolean("map_show_sites", false)
        set(value) { prefs.edit().putBoolean("map_show_sites", value).apply() }

    var mapShowEvents: Boolean
        get() = prefs.getBoolean("map_show_events", true)
        set(value) { prefs.edit().putBoolean("map_show_events", value).apply() }
    var retentionDays: Int
        get() = RetentionPolicy.normalizeRetentionDays(prefs.getInt("storage_retention_days", RetentionPolicy.DEFAULT_RETENTION_DAYS))
        set(value) { prefs.edit().putInt("storage_retention_days", RetentionPolicy.normalizeRetentionDays(value)).apply() }

    var sizeCapMb: Int
        get() = RetentionPolicy.normalizeSizeCapMb(prefs.getInt("storage_size_cap_mb", RetentionPolicy.DEFAULT_SIZE_CAP_MB))
        set(value) { prefs.edit().putInt("storage_size_cap_mb", RetentionPolicy.normalizeSizeCapMb(value)).apply() }

    var alwaysRecord: Boolean
        get() = prefs.getBoolean("storage_always_record", true)
        set(value) { prefs.edit().putBoolean("storage_always_record", value).apply() }

    var recordingFrame: Boolean
        get() = prefs.getBoolean("recording_frame", true)
        set(value) { prefs.edit().putBoolean("recording_frame", value).apply() }

    /** Reads the legacy SharedPreferences speed-test JSON array for one-time DB migration. */
    fun readLegacySpeedResultsRaw(): String? = prefs.getString(LEGACY_SPEED_RESULTS_KEY, null)

    /** Removes the legacy speed-test JSON array only after verified migration into SQLite. */
    fun clearLegacySpeedResults() {
        prefs.edit().remove(LEGACY_SPEED_RESULTS_KEY).apply()
    }

    companion object {
        const val LEGACY_SPEED_RESULTS_KEY = "speed_results"
    }
}
