package dev.satotek.cellscope.data.model

enum class SignalQuality { GOOD, FAIR, POOR }

/**
 * Signal-quality colour thresholds for RSRP / RSRQ / SINR and fixed RTT bounds.
 *
 * Preset rationale:
 * - [STANDARD]: common drive-test convention (-90/-105 dBm, -10/-15 dB, 13/0 dB).
 * - [STRICT]: high-throughput / 5G benchmark targets (-80/-95 dBm, -8/-12 dB, 20/10 dB),
 *   matching conditions needed for 256QAM / high-rank MIMO and low cell load.
 * - [LENIENT]: rural / indoor / cell-edge work (-95/-115 dBm, -12/-18 dB, 10/-3 dB),
 *   separating usable service from near-drop conditions.
 */
enum class SignalThresholds(
    val key: String,
    val rsrpGood: Int,
    val rsrpFair: Int,
    val rsrqGood: Int,
    val rsrqFair: Int,
    val sinrGood: Int,
    val sinrFair: Int,
) {
    STANDARD(
        key = "standard",
        rsrpGood = -90,
        rsrpFair = -105,
        rsrqGood = -10,
        rsrqFair = -15,
        sinrGood = 13,
        sinrFair = 0,
    ),
    STRICT(
        key = "strict",
        rsrpGood = -80,
        rsrpFair = -95,
        rsrqGood = -8,
        rsrqFair = -12,
        sinrGood = 20,
        sinrFair = 10,
    ),
    LENIENT(
        key = "lenient",
        rsrpGood = -95,
        rsrpFair = -115,
        rsrqGood = -12,
        rsrqFair = -18,
        sinrGood = 10,
        sinrFair = -3,
    ),
    ;

    fun rsrpQuality(v: Int): SignalQuality = when {
        v >= rsrpGood -> SignalQuality.GOOD
        v >= rsrpFair -> SignalQuality.FAIR
        else -> SignalQuality.POOR
    }

    fun rsrqQuality(v: Int): SignalQuality = when {
        v >= rsrqGood -> SignalQuality.GOOD
        v >= rsrqFair -> SignalQuality.FAIR
        else -> SignalQuality.POOR
    }

    fun sinrQuality(v: Int): SignalQuality = when {
        v >= sinrGood -> SignalQuality.GOOD
        v >= sinrFair -> SignalQuality.FAIR
        else -> SignalQuality.POOR
    }

    companion object {
        const val RTT_GOOD_MS = 50
        const val RTT_FAIR_MS = 120

        fun rttQuality(rttMs: Double): SignalQuality = when {
            rttMs < 0.0 -> SignalQuality.POOR
            rttMs < RTT_GOOD_MS -> SignalQuality.GOOD
            rttMs < RTT_FAIR_MS -> SignalQuality.FAIR
            else -> SignalQuality.POOR
        }

        fun fromKey(key: String?): SignalThresholds =
            entries.firstOrNull { it.key == key } ?: STANDARD
    }
}
