package dev.satotek.cellscope.data.settings

import android.content.Context
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.speed.SpeedResultStore
import org.json.JSONArray

/** Retains the existing keys so upgrades and backup restoration share the same format. */
class SettingsStore(context: Context) : SpeedResultStore {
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

    var pipAuto: Boolean
        get() = prefs.getBoolean("pip_auto", true)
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

    override fun load(): List<SpeedResult> {
        val raw = prefs.getString("speed_results", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { SpeedResult.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    override fun save(results: List<SpeedResult>) {
        val arr = JSONArray()
        results.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("speed_results", arr.toString()).apply()
    }
}
