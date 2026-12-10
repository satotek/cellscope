package dev.satotek.cellscope.ui.overview

/** The small figures under the serving reading, in the order the card shows them. */
enum class ServingTile(val id: String) { RSRQ("rsrq"), SINR("sinr"), RSSI("rssi"), FREQUENCY("freq"), BANDWIDTH("bw"), DISTANCE("ta"), CQI("cqi"), CSI("csi") }

/** The capability chips under the network card; warnings (no service, disconnected) always show. */
enum class NetworkChip(val id: String) { DATA_RAT("rat"), NR("nr"), CA("ca"), ENDC("endc"), VOPS("vops"), IMS("ims"), VONR("vonr"), BANDWIDTH("bw"), ANCHOR("anchor"), ROAMING("roaming") }

/**
 * What the configurable Home cards show. The default shows everything the card showed before it
 * could be configured, so nobody loses a figure by upgrading.
 */
data class HomeCardOptions(
    val servingTiles: Set<ServingTile> = ServingTile.entries.toSet(),
    val servingTrend: Boolean = true,
    val servingIdentity: Boolean = true,
    val networkChips: Set<NetworkChip> = NetworkChip.entries.toSet(),
    val neighbourCount: Int = 3,
) {
    /**
     * Stored as `key=value` pairs joined by `;`, sets as their ids joined by `,`. Unknown keys and ids
     * are skipped, and a key left out keeps its default, so settings written by another version
     * still read.
     */
    fun format(): String = listOf(
        "serving.tiles=" + servingTiles.sortedBy { it.ordinal }.joinToString(",") { it.id },
        "serving.trend=" + if (servingTrend) "1" else "0",
        "serving.identity=" + if (servingIdentity) "1" else "0",
        "network.chips=" + networkChips.sortedBy { it.ordinal }.joinToString(",") { it.id },
        "neighbours.count=$neighbourCount",
    ).joinToString(";")

    companion object {
        val DEFAULT = HomeCardOptions()
        val NEIGHBOUR_COUNTS = 1..5

        fun parse(stored: String): HomeCardOptions {
            val pairs = stored.split(';').mapNotNull { it.split('=', limit = 2).takeIf { kv -> kv.size == 2 } }.associate { (k, v) -> k.trim() to v.trim() }
            fun <T> set(key: String, all: List<T>, id: (T) -> String, default: Set<T>): Set<T> {
                val v = pairs[key] ?: return default
                val ids = v.split(',').map { it.trim() }.toSet()
                return all.filter { id(it) in ids }.toSet()
            }
            fun flag(key: String, default: Boolean) = pairs[key]?.let { it == "1" } ?: default
            return HomeCardOptions(
                servingTiles = set("serving.tiles", ServingTile.entries, { it.id }, DEFAULT.servingTiles),
                servingTrend = flag("serving.trend", DEFAULT.servingTrend),
                servingIdentity = flag("serving.identity", DEFAULT.servingIdentity),
                networkChips = set("network.chips", NetworkChip.entries, { it.id }, DEFAULT.networkChips),
                neighbourCount = pairs["neighbours.count"]?.toIntOrNull()?.coerceIn(NEIGHBOUR_COUNTS) ?: DEFAULT.neighbourCount,
            )
        }
    }
}

/** Which cards have options, so the editor knows where to put a settings button. */
val HomeCard.configurable: Boolean get() = this == HomeCard.SERVING || this == HomeCard.NETWORK || this == HomeCard.NEIGHBOURS
