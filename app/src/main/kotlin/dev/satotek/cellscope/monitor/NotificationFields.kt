package dev.satotek.cellscope.monitor

/** A figure the notification's text line can carry, in whatever order the user picked them. */
enum class BodyField(val id: String) {
    PCI("pci"),
    SINR("sinr"),
    RSRQ("rsrq"),
    DOWNLINK("dl"),
    CELL_ID("cid"),
    TAC("tac"),
    ARFCN("arfcn"),

    /** The other SIM's band and RSRP, for dual-SIM phones where the standby line matters too. */
    OTHER_SIM("other_sim"),
}

/** A figure for Android 17's MetricStyle row, shown on the lock screen and always-on display. */
enum class MetricField(val id: String) { RSRP("rsrp"), SINR("sinr"), RSRQ("rsrq"), BAND("band"), PCI("pci"), DOWNLINK("dl") }

/**
 * What the ongoing notification shows below its title. Lists keep the order the user tapped the
 * choices in. The defaults are what the notification showed before this could be chosen.
 */
data class NotificationFields(
    val body: List<BodyField> = listOf(BodyField.PCI, BodyField.SINR, BodyField.DOWNLINK),
    val metrics: List<MetricField> = listOf(MetricField.RSRP, MetricField.SINR, MetricField.BAND),
) {
    fun format(): String = "body=" + body.joinToString(",") { it.id } + ";metrics=" + metrics.joinToString(",") { it.id }

    /** Adds the field at the end, or takes it out if it is already there. */
    fun toggle(field: BodyField) = copy(body = if (field in body) body - field else body + field)

    /** As [toggle], but a fourth metric replaces nothing: MetricStyle shows three at most. */
    fun toggle(field: MetricField) = when {
        field in metrics -> copy(metrics = metrics - field)
        metrics.size >= MAX_METRICS -> this
        else -> copy(metrics = metrics + field)
    }

    companion object {
        const val MAX_METRICS = 3
        val DEFAULT = NotificationFields()

        /** Unknown ids are skipped and a missing key keeps its default, so other versions' values read. */
        fun parse(stored: String): NotificationFields {
            val pairs = stored.split(';').mapNotNull { it.split('=', limit = 2).takeIf { kv -> kv.size == 2 } }.associate { (k, v) -> k.trim() to v }
            fun <T> list(key: String, all: List<T>, id: (T) -> String, default: List<T>): List<T> {
                val v = pairs[key] ?: return default
                return v.split(',').mapNotNull { token -> all.firstOrNull { id(it) == token.trim() } }.distinct()
            }
            return NotificationFields(
                body = list("body", BodyField.entries, { it.id }, DEFAULT.body),
                metrics = list("metrics", MetricField.entries, { it.id }, DEFAULT.metrics).take(MAX_METRICS),
            )
        }
    }
}
