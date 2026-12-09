package dev.satotek.cellscope.monitor

/** Value shown in the compact status-bar readout while monitoring or recording. */
enum class StatusBarMetric(val key: String) {
    RAT_RSRP("rat_rsrp"),
    RSRP("rsrp"),
    BAND("band"),
    BAND_RSRP("band_rsrp"),
    SINR("sinr"),
    DOWNLINK("downlink"),
    PCI("pci"),
    ;

    companion object {
        fun fromKey(key: String?): StatusBarMetric =
            entries.firstOrNull { it.key == key } ?: RAT_RSRP
    }
}

/**
 * How the readout reaches the status bar. The Live Update chip's dark pill is drawn by the system
 * and cannot be recoloured, so on a bright wallpaper it stands out; the plain icon is tinted by the
 * status bar itself and blends in, at the cost of much smaller text.
 */
enum class StatusBarStyle(val key: String) {
    CHIP("chip"),
    ICON("icon"),
    ;

    companion object {
        fun fromKey(key: String?): StatusBarStyle =
            entries.firstOrNull { it.key == key } ?: CHIP
    }
}
