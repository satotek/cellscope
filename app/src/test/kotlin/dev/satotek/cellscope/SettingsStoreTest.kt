package dev.satotek.cellscope

import dev.satotek.cellscope.data.settings.PrefEditor
import dev.satotek.cellscope.data.settings.PrefStore
import dev.satotek.cellscope.data.settings.SettingsStore
import dev.satotek.cellscope.data.storage.RetentionPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsStoreTest {

    @Test
    fun flowsFollowWrites() {
        val store = SettingsStore(FakePrefStore())

        store.pollIntervalMs.value = 2_500L
        store.pingEnabled.value = false
        store.themeMode.value = "dark"

        assertEquals(2_500L, store.pollIntervalMs.flow.value)
        assertEquals(false, store.pingEnabled.flow.value)
        assertEquals("dark", store.themeMode.flow.value)
    }

    @Test
    fun externalWritesUpdateFlows() {
        val prefs = FakePrefStore()
        val store = SettingsStore(prefs)

        // This is what BackupArchive.applySettings does: rewrite the file behind the store.
        prefs.edit {
            putLong("poll_ms", 4_000L)
            putBoolean("ping_on", false)
            putString("theme", "light")
            remove("hud_x_dp")
            remove("hud_y_dp")
        }

        assertEquals(4_000L, store.pollIntervalMs.flow.value)
        assertEquals(false, store.pingEnabled.flow.value)
        assertEquals("light", store.themeMode.flow.value)
        assertEquals(null, store.hudPosDp.flow.value)
    }

    @Test
    fun valuesKeepTheirNormalisation() {
        val prefs = FakePrefStore(
            mapOf(
                "poll_ms" to 10L,
                "hud_opacity" to 1,
                "gnb_bits" to 99,
                "storage_retention_days" to 0,
            ),
        )
        val store = SettingsStore(prefs)

        assertEquals(500L, store.pollIntervalMs.value)
        assertEquals(60, store.hudOpacity.value)
        assertEquals(32, store.gnbBits.value)
        assertEquals(
            RetentionPolicy.normalizeRetentionDays(0),
            store.retentionDays.value,
        )

        store.pollIntervalMs.value = 99_999L
        assertEquals(10_000L, store.pollIntervalMs.flow.value)
        assertEquals(10_000L, prefs.getLong("poll_ms", 0L))
    }

    @Test
    fun legacyPanelsMigrateOnce() {
        val prefs = FakePrefStore()

        val first = SettingsStore(prefs, legacyStackedPanels = "RSRP,SINR")
        assertEquals(listOf("RSRP", "SINR"), first.stackedPanels.value)
        assertEquals("RSRP,SINR", prefs.getString("stack_panels", null))

        val second = SettingsStore(prefs, legacyStackedPanels = "RTT")
        assertEquals(listOf("RSRP", "SINR"), second.stackedPanels.value)
    }

    @Test
    fun hiddenCarrierSetsRoundTrip() {
        val prefs = FakePrefStore()
        val store = SettingsStore(prefs)
        assertEquals(emptySet<String>(), store.mapHiddenCarriers.flow.value)

        // Names carry spaces, slashes and punctuation; only a newline would break the encoding.
        val hidden = setOf("JP/NTT docomo", "US/AT&T", "/999-99")
        store.mapHiddenCarriers.value = hidden
        assertEquals(hidden, SettingsStore(prefs).mapHiddenCarriers.flow.value)

        store.mapHiddenCarriers.value = emptySet()
        assertEquals(emptySet<String>(), SettingsStore(prefs).mapHiddenCarriers.flow.value)

        // A restored backup rewrites the file behind the store.
        prefs.edit { putString("map_hidden_site_rats", "NR\nLTE") }
        assertEquals(setOf("NR", "LTE"), store.mapHiddenSiteRats.flow.value)
    }
}

private class FakePrefStore(initial: Map<String, Any> = emptyMap()) : PrefStore {
    private val values = LinkedHashMap<String, Any>(initial)
    private val listeners = mutableListOf<(String) -> Unit>()

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun getString(key: String, default: String?): String? = values[key] as? String ?: default

    override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as? Boolean ?: default

    override fun getInt(key: String, default: Int): Int = (values[key] as? Number)?.toInt() ?: default

    override fun getLong(key: String, default: Long): Long = (values[key] as? Number)?.toLong() ?: default

    override fun edit(block: PrefEditor.() -> Unit) {
        val changed = linkedSetOf<String>()
        object : PrefEditor {
            override fun putString(key: String, value: String) = put(key, value)
            override fun putBoolean(key: String, value: Boolean) = put(key, value)
            override fun putInt(key: String, value: Int) = put(key, value)
            override fun putLong(key: String, value: Long) = put(key, value)

            override fun remove(key: String) {
                if (values.remove(key) != null) changed += key
            }

            private fun put(key: String, value: Any) {
                if (values[key] != value) {
                    values[key] = value
                    changed += key
                }
            }
        }.block()
        changed.forEach { key -> listeners.toList().forEach { it(key) } }
    }

    override fun registerOnChange(listener: (String) -> Unit) {
        listeners += listener
    }

    override fun unregisterOnChange(listener: (String) -> Unit) {
        listeners -= listener
    }
}
