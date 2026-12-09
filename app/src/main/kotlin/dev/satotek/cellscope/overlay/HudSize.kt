package dev.satotek.cellscope.overlay

/**
 * Overlay window sizes aligned with PipHud's layout breakpoints (<150 dp compact paging,
 * 150..249 dp standard overview, >=250 dp detailed with PCC/SCC, sparkline and events).
 */
enum class HudSize(val key: String, val widthDp: Int, val heightDp: Int) {
    COMPACT("compact", 300, 116),
    STANDARD("standard", 320, 168),
    DETAILED("detailed", 340, 300),
    ;

    companion object {
        fun fromKey(key: String?): HudSize = entries.firstOrNull { it.key == key } ?: STANDARD
    }
}
