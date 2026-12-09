package dev.satotek.cellscope.data.visits

/** A cell identity is network-scoped, not a subscriber or a temporary Android subId. */
data class VisitedCell(
    val key: String,
    val plmn: String,
    val rat: String,
    val cellId: Long,
    val band: String,
    val pci: Int?,
    val arfcn: Int?,
    val firstSeen: Long,
    val lastSeen: Long,
    val bestRsrp: Int?,
    val visits: Int,
    val simLabels: Set<String>,
    val note: String = "",
    val modifiedAt: Long = lastSeen,
    val gnbOrEnb: Long? = null,
    val sectorId: Int? = null,
) {
    /** Derives the eNB/gNB/RNC id when loading older records that did not store it explicitly. */
    fun resolvedSiteId(gnbBits: Int = 24): Long? = gnbOrEnb ?: when (rat) {
        "LTE" -> cellId shr 8
        "NR" -> cellId shr (36 - gnbBits.coerceIn(22, 32))
        "WCDMA" -> cellId shr 16
        else -> null
    }

    /** Backups may contain overlapping observations; do not count the same visit twice. */
    fun merge(other: VisitedCell): VisitedCell {
        require(key == other.key)
        val latest = if (modifiedAt >= other.modifiedAt) this else other
        return latest.copy(
            firstSeen = minOf(firstSeen, other.firstSeen),
            lastSeen = maxOf(lastSeen, other.lastSeen),
            bestRsrp = listOfNotNull(bestRsrp, other.bestRsrp).maxOrNull(),
            visits = maxOf(visits, other.visits),
            simLabels = simLabels + other.simLabels,
            gnbOrEnb = latest.gnbOrEnb ?: other.gnbOrEnb ?: gnbOrEnb,
            sectorId = latest.sectorId ?: other.sectorId ?: sectorId,
        )
    }
}
