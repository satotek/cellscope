package dev.satotek.cellscope.data.settings

import android.content.Context
import android.content.SharedPreferences
import dev.satotek.cellscope.data.map.TrackMetric
import dev.satotek.cellscope.data.model.SignalThresholds
import dev.satotek.cellscope.data.storage.RetentionPolicy
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.monitor.StatusBarMetric
import dev.satotek.cellscope.monitor.StatusBarStyle
import dev.satotek.cellscope.overlay.HudSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * One setting backed by [PrefStore], with its current value observable. The store's change
 * listener refreshes the flow after an external rewrite (a restored backup), so observers do not
 * depend on every write going through this object.
 */
class Pref<T> internal constructor(
    val key: String,
    private val read: () -> T,
    private val write: (T) -> Unit,
) {
    private val mutable = MutableStateFlow(read())
    val flow: StateFlow<T> = mutable

    var value: T
        get() = mutable.value
        set(value) {
            write(value)
            mutable.value = read()
        }

    internal fun refresh() {
        mutable.value = read()
    }
}

/** The subset of SharedPreferences the settings need; a fake keeps the store testable on the JVM. */
internal interface PrefStore {
    fun contains(key: String): Boolean
    fun getString(key: String, default: String?): String?
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getInt(key: String, default: Int): Int
    fun getLong(key: String, default: Long): Long
    fun edit(block: PrefEditor.() -> Unit)
    fun registerOnChange(listener: (String) -> Unit)
    fun unregisterOnChange(listener: (String) -> Unit)
}

internal interface PrefEditor {
    fun putString(key: String, value: String)
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
    fun putLong(key: String, value: Long)
    fun remove(key: String)
}

private class AndroidPrefStore(private val prefs: SharedPreferences) : PrefStore {
    // SharedPreferences holds listeners weakly, so keep the adapters here as long as this store lives.
    private val adapters = HashMap<(String) -> Unit, SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun contains(key: String): Boolean = prefs.contains(key)
    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)

    override fun edit(block: PrefEditor.() -> Unit) {
        val editor = prefs.edit()
        object : PrefEditor {
            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }
            override fun putBoolean(key: String, value: Boolean) {
                editor.putBoolean(key, value)
            }
            override fun putInt(key: String, value: Int) {
                editor.putInt(key, value)
            }
            override fun putLong(key: String, value: Long) {
                editor.putLong(key, value)
            }
            override fun remove(key: String) {
                editor.remove(key)
            }
        }.block()
        editor.apply()
    }

    override fun registerOnChange(listener: (String) -> Unit) {
        val adapter = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> listener(key.orEmpty()) }
        adapters[listener] = adapter
        prefs.registerOnSharedPreferenceChangeListener(adapter)
    }

    override fun unregisterOnChange(listener: (String) -> Unit) {
        adapters.remove(listener)?.let { prefs.unregisterOnSharedPreferenceChangeListener(it) }
    }
}

/**
 * Retains the existing keys so upgrades and backup restoration share the same format. Every
 * setting is a [Pref] so its observers see writes made outside this class as well.
 */
class SettingsStore internal constructor(
    private val prefs: PrefStore,
    legacyStackedPanels: String? = null,
) {
    constructor(context: Context) : this(
        prefs = AndroidPrefStore(
            context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE),
        ),
        legacyStackedPanels = context.applicationContext
            .getSharedPreferences(LEGACY_PANEL_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_STACKED_PANELS, null),
    )

    private val observed = mutableListOf<Pref<*>>()
    private val listener: (String) -> Unit = { refresh() }

    init {
        // The panel choice used to live in its own prefs file, which the backup never carried.
        if (!prefs.contains(KEY_STACKED_PANELS) && legacyStackedPanels != null) {
            prefs.edit { putString(KEY_STACKED_PANELS, legacyStackedPanels) }
        }
        prefs.registerOnChange(listener)
    }

    val pollIntervalMs = longPref("poll_ms", 1000L) { it.coerceIn(500L, 10_000L) }

    val pingHost = stringPref("ping_host", "1.1.1.1")

    val pingEnabled = boolPref("ping_on", true)

    val speedServer = stringPref("speed_server", "")

    /** [dev.satotek.cellscope.data.speed.SpeedKind] key. */
    val speedKind = stringPref("speed_kind", "full")

    // ndt7 servers end a phase at 10 s, so only shorter choices make sense.
    val speedSeconds = intPref("speed_seconds", 10) { if (it == 5) 5 else 10 }

    /** Per direction; 0 means no cap. */
    val speedCapMb = intPref("speed_cap_mb", 0) { it.coerceIn(0, 10_000) }

    /** "system" | "light" | "dark". The old fourth mode "black" is dark with [pureBlack], which defaults on. */
    val themeMode = observe(
        Pref(
            key = "theme",
            read = {
                when (val mode = prefs.getString("theme", "system") ?: "system") {
                    "black" -> "dark"
                    else -> mode
                }
            },
            write = { value -> prefs.edit { putString("theme", value) } },
        ),
    )

    val pureBlack = boolPref("pure_black", true)

    /** ARGB of the colour the scheme is generated from; 0 takes it from the wallpaper instead. */
    val accentSeed = intPref("accent_seed", 0)

    // Off by default: while the PiP window shows, Android treats the app as on screen and hides
    // its status-bar chip, which made the chip look broken on Home.
    val pipAuto = boolPref("pip_auto", false)

    val overlayEnabled = boolPref("overlay", false)

    val keepScreenOn = boolPref("keep_screen_on", false)
    val homePattern = boolPref("home_pattern", true)

    /** Home's card order and visibility; see HomeLayout for the format. Empty means the default. */
    val homeCards = stringPref("home_cards", "")
    val homeCardOptions = stringPref("home_card_options", "")
    val notificationFields = stringPref("notif_fields", "")

    /** "bar" (the default tab bar) or "ball" (a floating ball whose tabs fan out). */
    val navStyle = stringPref("nav_style", "bar")

    /** Which bottom corner the ball sits in: "end" (right in LTR) or "start", for the left hand. */
    val navBallSide = stringPref("nav_ball_side", "end")
    val idleMode = stringPref("idle_mode", "pause")

    val signalHintSeen = boolPref("signal_hint_seen", false)

    /** Whether GPS updates are requested; location permission is still required by Android for cell info. */
    val gpsEnabled = boolPref("gps_enabled", true)

    /** On by default: GPS was the largest drain in a day of use, and still fixes add nothing to site estimates. */
    val gpsPauseWhenStill = boolPref("gps_pause_when_still", true)

    val snapshotIncludeLocation = boolPref("snapshot_include_location", true)

    val snapshotSaveGallery = boolPref("snapshot_save_gallery", true)

    /** Off by default: the card is meant to be shared, and most readers only want the headline. */
    val snapshotIncludeDetails = boolPref("snapshot_include_details", false)

    val snapshotIncludeDevice = boolPref("snapshot_include_device", true)

    val gnbBits = intPref("gnb_bits", 24) { it.coerceIn(22, 32) }

    val updateAuto = boolPref("update_auto", true)

    /** Absent until the user toggles root mode, so first launch still auto-enables when su is available. */
    val rootEnabled = observe(
        Pref<Boolean?>(
            key = "root_enabled",
            read = { if (prefs.contains("root_enabled")) prefs.getBoolean("root_enabled", true) else null },
            write = { value ->
                prefs.edit {
                    if (value == null) remove("root_enabled") else putBoolean("root_enabled", value)
                }
            },
        ),
    )

    val signalThresholds = observe(
        Pref(
            key = "signal_thresholds",
            read = { SignalThresholds.read(prefs.getString("signal_thresholds", SignalThresholds.STANDARD.key), prefs.getString(KEY_CUSTOM_THRESHOLDS, null)) },
            write = { value ->
                prefs.edit {
                    putString("signal_thresholds", value.key)
                    if (value.key == SignalThresholds.CUSTOM_KEY) putString(KEY_CUSTOM_THRESHOLDS, value.encodeBounds())
                }
            },
        ),
    )

    /** The custom bounds last saved, kept while a preset is chosen so picking "custom" again restores them. */
    fun savedCustomThresholds(): SignalThresholds? = SignalThresholds.decodeBounds(prefs.getString(KEY_CUSTOM_THRESHOLDS, null))

    val hudSize = observe(
        Pref(
            key = "hud_size",
            read = { HudSize.fromKey(prefs.getString("hud_size", HudSize.STANDARD.key)) },
            write = { value -> prefs.edit { putString("hud_size", value.key) } },
        ),
    )

    val hudOpacity = intPref("hud_opacity", 100) { it.coerceIn(60, 100) }

    /** Saved overlay origin in dp; null uses the default top-left offset. */
    val hudPosDp = observe(
        Pref<Pair<Int, Int>?>(
            key = "hud_x_dp",
            read = {
                if (prefs.contains("hud_x_dp") && prefs.contains("hud_y_dp")) {
                    prefs.getInt("hud_x_dp", 24) to prefs.getInt("hud_y_dp", 120)
                } else {
                    null
                }
            },
            write = { value ->
                prefs.edit {
                    if (value == null) {
                        remove("hud_x_dp")
                        remove("hud_y_dp")
                    } else {
                        putInt("hud_x_dp", value.first)
                        putInt("hud_y_dp", value.second)
                    }
                }
            },
        ),
    )

    val ratTileCycle = observe(
        Pref(
            key = "rat_tile_cycle",
            read = {
                val raw = prefs.getString("rat_tile_cycle", null)
                if (raw == null) {
                    RatLock.DEFAULT_CYCLE
                } else {
                    val parsed = raw.split(',').mapNotNull { name -> RatLock.Mode.entries.firstOrNull { it.name == name } }
                    RatLock.normalizeCycle(parsed)
                }
            },
            write = { value ->
                val clean = RatLock.normalizeCycle(value)
                prefs.edit { putString("rat_tile_cycle", clean.joinToString(",") { it.name }) }
            },
        ),
    )

    val backgroundMonitoring = boolPref("bg_monitoring", false)

    val statusBarMetric = observe(
        Pref(
            key = "status_bar_metric",
            read = { StatusBarMetric.fromKey(prefs.getString("status_bar_metric", StatusBarMetric.RAT_RSRP.key)) },
            write = { value -> prefs.edit { putString("status_bar_metric", value.key) } },
        ),
    )

    val statusBarStyle = observe(
        Pref(
            key = "status_bar_style",
            read = { StatusBarStyle.fromKey(prefs.getString("status_bar_style", StatusBarStyle.CHIP.key)) },
            write = { value -> prefs.edit { putString("status_bar_style", value.key) } },
        ),
    )

    val mapTrackMetric = observe(
        Pref(
            key = "map_track_metric",
            read = { TrackMetric.fromKey(prefs.getString("map_track_metric", TrackMetric.RSRP.key)) },
            write = { value -> prefs.edit { putString("map_track_metric", value.key) } },
        ),
    )

    val mapShowSites = boolPref("map_show_sites", false)

    // What is hidden rather than what is shown, so a carrier or RAT seen for the first time appears.
    val mapHiddenCarriers = stringSetPref("map_hidden_carriers")
    val mapHiddenSiteRats = stringSetPref("map_hidden_site_rats")

    val mapShowEvents = boolPref("map_show_events", true)
    val mapHexes = boolPref("map_hexes", false)
    val mapPeriod = stringPref("map_period", "")

    /** Whether the chart of new finds over the site and cell lists is unfolded. */
    val ledgerFindsOpen = boolPref("ledger_finds_open", true)

    val retentionDays = intPref(
        "storage_retention_days",
        RetentionPolicy.DEFAULT_RETENTION_DAYS,
    ) { RetentionPolicy.normalizeRetentionDays(it) }

    val sizeCapMb = intPref(
        "storage_size_cap_mb",
        RetentionPolicy.DEFAULT_SIZE_CAP_MB,
    ) { RetentionPolicy.normalizeSizeCapMb(it) }

    val alwaysRecord = boolPref("storage_always_record", true)

    val recordingFrame = boolPref("recording_frame", true)

    /** Chart metrics of the full-screen stack, in display order. */
    val stackedPanels = observe(
        Pref(
            key = KEY_STACKED_PANELS,
            read = {
                val raw = prefs.getString(KEY_STACKED_PANELS, null)
                if (raw == null) {
                    DEFAULT_STACKED_PANELS
                } else {
                    raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { DEFAULT_STACKED_PANELS }
                }
            },
            write = { value ->
                prefs.edit { putString(KEY_STACKED_PANELS, value.joinToString(",")) }
            },
        ),
    )

    /** Re-reads every setting; the change listener calls this after an external rewrite of the prefs. */
    internal fun refresh() {
        observed.forEach { it.refresh() }
    }

    /** Reads the legacy SharedPreferences speed-test JSON array for one-time DB migration. */
    fun readLegacySpeedResultsRaw(): String? = prefs.getString(LEGACY_SPEED_RESULTS_KEY, null)

    /** Removes the legacy speed-test JSON array only after verified migration into SQLite. */
    fun clearLegacySpeedResults() {
        prefs.edit { remove(LEGACY_SPEED_RESULTS_KEY) }
    }

    private fun <T> observe(pref: Pref<T>): Pref<T> = pref.also { observed += it }

    private fun stringPref(key: String, default: String): Pref<String> = observe(
        Pref(
            key = key,
            read = { prefs.getString(key, default) ?: default },
            write = { value -> prefs.edit { putString(key, value) } },
        ),
    )

    private fun stringSetPref(key: String): Pref<Set<String>> = observe(
        Pref(
            key = key,
            // One entry per line: carrier names carry spaces and punctuation but never a newline.
            read = { prefs.getString(key, null)?.split('\n')?.filterTo(LinkedHashSet()) { it.isNotEmpty() }.orEmpty() },
            write = { value -> prefs.edit { putString(key, value.joinToString("\n")) } },
        ),
    )

    private fun boolPref(key: String, default: Boolean): Pref<Boolean> = observe(
        Pref(
            key = key,
            read = { prefs.getBoolean(key, default) },
            write = { value -> prefs.edit { putBoolean(key, value) } },
        ),
    )

    private fun intPref(key: String, default: Int, normalize: (Int) -> Int = { it }): Pref<Int> = observe(
        Pref(
            key = key,
            read = { normalize(prefs.getInt(key, default)) },
            write = { value -> prefs.edit { putInt(key, normalize(value)) } },
        ),
    )

    private fun longPref(key: String, default: Long, normalize: (Long) -> Long = { it }): Pref<Long> = observe(
        Pref(
            key = key,
            read = { normalize(prefs.getLong(key, default)) },
            write = { value -> prefs.edit { putLong(key, normalize(value)) } },
        ),
    )

    companion object {
        const val LEGACY_SPEED_RESULTS_KEY = "speed_results"
        private const val PREFS_FILE = "settings"
        private const val LEGACY_PANEL_PREFS = "inspector"
        private const val KEY_STACKED_PANELS = "stack_panels"
        private const val KEY_CUSTOM_THRESHOLDS = "signal_thresholds_custom"
        private val DEFAULT_STACKED_PANELS = listOf("RSRP", "SINR", "SPEED", "RTT")
    }
}
