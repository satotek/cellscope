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
 *
 * A data class rather than an enum so the user can set their own bounds ([CUSTOM_KEY]); the presets
 * are named instances of it.
 */
data class SignalThresholds(
    val key: String,
    val rsrpGood: Int,
    val rsrpFair: Int,
    val rsrqGood: Int,
    val rsrqFair: Int,
    val sinrGood: Int,
    val sinrFair: Int,
) {
    fun rsrpQuality(v: Int): SignalQuality = grade(v, rsrpGood, rsrpFair)

    fun rsrqQuality(v: Int): SignalQuality = grade(v, rsrqGood, rsrqFair)

    fun sinrQuality(v: Int): SignalQuality = grade(v, sinrGood, sinrFair)

    /** Bounds for one metric, so the editor can treat the three alike. */
    fun bounds(metric: ThresholdMetric): Pair<Int, Int> = when (metric) {
        ThresholdMetric.RSRP -> rsrpGood to rsrpFair
        ThresholdMetric.RSRQ -> rsrqGood to rsrqFair
        ThresholdMetric.SINR -> sinrGood to sinrFair
    }

    /** A custom copy with one metric's bounds replaced, kept in order and inside the metric's range. */
    fun with(metric: ThresholdMetric, good: Int, fair: Int): SignalThresholds {
        val f = fair.coerceIn(metric.min, metric.max - 1)
        val g = good.coerceIn(f + 1, metric.max)
        return when (metric) {
            ThresholdMetric.RSRP -> copy(key = CUSTOM_KEY, rsrpGood = g, rsrpFair = f)
            ThresholdMetric.RSRQ -> copy(key = CUSTOM_KEY, rsrqGood = g, rsrqFair = f)
            ThresholdMetric.SINR -> copy(key = CUSTOM_KEY, sinrGood = g, sinrFair = f)
        }
    }

    /** The six bounds as stored for a custom set. */
    fun encodeBounds(): String = listOf(rsrpGood, rsrpFair, rsrqGood, rsrqFair, sinrGood, sinrFair).joinToString(",")

    companion object {
        const val RTT_GOOD_MS = 50
        const val RTT_FAIR_MS = 120
        const val CUSTOM_KEY = "custom"

        val STANDARD = SignalThresholds("standard", rsrpGood = -90, rsrpFair = -105, rsrqGood = -10, rsrqFair = -15, sinrGood = 13, sinrFair = 0)
        val STRICT = SignalThresholds("strict", rsrpGood = -80, rsrpFair = -95, rsrqGood = -8, rsrqFair = -12, sinrGood = 20, sinrFair = 10)
        val LENIENT = SignalThresholds("lenient", rsrpGood = -95, rsrpFair = -115, rsrqGood = -12, rsrqFair = -18, sinrGood = 10, sinrFair = -3)
        val PRESETS = listOf(STANDARD, STRICT, LENIENT)

        private fun grade(v: Int, good: Int, fair: Int) = when {
            v >= good -> SignalQuality.GOOD
            v >= fair -> SignalQuality.FAIR
            else -> SignalQuality.POOR
        }

        fun rttQuality(rttMs: Double): SignalQuality = when {
            rttMs < 0.0 -> SignalQuality.POOR
            rttMs < RTT_GOOD_MS -> SignalQuality.GOOD
            rttMs < RTT_FAIR_MS -> SignalQuality.FAIR
            else -> SignalQuality.POOR
        }

        fun fromKey(key: String?): SignalThresholds = PRESETS.firstOrNull { it.key == key } ?: STANDARD

        /**
         * The stored choice: a preset key, or [CUSTOM_KEY] with its bounds kept apart so switching to a
         * preset and back does not lose them. Bounds that fail to parse fall back to [STANDARD]'s.
         */
        fun read(key: String?, customBounds: String?): SignalThresholds {
            if (key != CUSTOM_KEY) return fromKey(key)
            return decodeBounds(customBounds) ?: STANDARD.copy(key = CUSTOM_KEY)
        }

        fun decodeBounds(stored: String?): SignalThresholds? {
            val v = stored?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 6 } ?: return null
            val t = SignalThresholds(CUSTOM_KEY, v[0], v[1], v[2], v[3], v[4], v[5])
            // Re-applying each metric through with() repairs reversed or out-of-range values.
            return ThresholdMetric.entries.fold(t) { acc, m -> acc.bounds(m).let { (g, f) -> acc.with(m, g, f) } }
        }
    }
}

/** The metrics whose bounds are adjustable, with the range the editor's slider spans. */
enum class ThresholdMetric(val label: String, val unit: String, val min: Int, val max: Int) {
    RSRP("RSRP", "dBm", -140, -44),
    RSRQ("RSRQ", "dB", -25, -3),
    SINR("SINR", "dB", -10, 30),
}
