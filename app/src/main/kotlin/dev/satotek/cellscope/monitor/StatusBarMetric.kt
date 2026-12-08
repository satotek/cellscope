package dev.satotek.cellscope.monitor

/** Value shown in the compact status-bar readout while monitoring or recording. */
enum class StatusBarMetric(val key: String) {
    RAT_RSRP("rat_rsrp"),
    RSRP("rsrp"),
    BAND("band");

    companion object {
        fun fromKey(key: String?): StatusBarMetric =
            entries.firstOrNull { it.key == key } ?: RAT_RSRP
    }
}
