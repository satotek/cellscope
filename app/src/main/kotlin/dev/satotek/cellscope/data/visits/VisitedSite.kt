package dev.satotek.cellscope.data.visits

/** One timing-advance range observation retained for multilateration. */
data class TaSample(
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
)

enum class EstimationMethod {
    CENTROID,
    TA_MULTILATERATION,
}

data class SiteLocationEstimate(
    val lat: Double,
    val lon: Double,
    val confidenceRadiusM: Double,
    val method: EstimationMethod,
    val observationCount: Int,
    val taSampleCount: Int,
)

/**
 * Bounded per-site (PLMN + RAT + eNB/gNB) observation aggregate.
 * Stores running weighted sums and up to [SiteLocationEstimator.MAX_TA_SAMPLES] spatially thinned
 * TA readings rather than a raw point log so on-device storage stays bounded.
 */
data class VisitedSite(
    val key: String,
    val plmn: String,
    val rat: String,
    val siteId: Long,
    val count: Int,
    val sumW: Double,
    val sumWLat: Double,
    val sumWLon: Double,
    val m2Lat: Double,
    val m2Lon: Double,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val bestRsrp: Int,
    val bestRsrpLat: Double,
    val bestRsrpLon: Double,
    val firstObservedAt: Long,
    val lastObservedAt: Long,
    val lastObsLat: Double,
    val lastObsLon: Double,
    val taSamples: List<TaSample> = emptyList(),
) {
    /**
     * Merges two copies of the same site (for example after restoring a backup alongside the live
     * ledger). Disjoint time ranges combine via parallel weighted variance; overlapping ranges
     * pick the richer accumulator so re-reading both files is idempotent and never double-counts.
     */
    fun merge(other: VisitedSite): VisitedSite {
        require(key == other.key)
        val disjoint = lastObservedAt < other.firstObservedAt || other.lastObservedAt < firstObservedAt
        val best = if (other.bestRsrp > bestRsrp) other else this
        val latest = if (other.lastObservedAt > lastObservedAt) other else this
        val mergedTa = SiteLocationEstimator.mergeTaSamples(taSamples, other.taSamples)

        return if (disjoint) {
            val totalW = sumW + other.sumW
            val meanLatA = if (sumW > 0.0) sumWLat / sumW else 0.0
            val meanLonA = if (sumW > 0.0) sumWLon / sumW else 0.0
            val meanLatB = if (other.sumW > 0.0) other.sumWLat / other.sumW else 0.0
            val meanLonB = if (other.sumW > 0.0) other.sumWLon / other.sumW else 0.0
            val dLat = meanLatB - meanLatA
            val dLon = meanLonB - meanLonA
            val cross = if (totalW > 0.0) (sumW * other.sumW) / totalW else 0.0
            VisitedSite(
                key = key,
                plmn = plmn,
                rat = rat,
                siteId = siteId,
                count = count + other.count,
                sumW = totalW,
                sumWLat = sumWLat + other.sumWLat,
                sumWLon = sumWLon + other.sumWLon,
                m2Lat = m2Lat + other.m2Lat + dLat * dLat * cross,
                m2Lon = m2Lon + other.m2Lon + dLon * dLon * cross,
                minLat = minOf(minLat, other.minLat),
                maxLat = maxOf(maxLat, other.maxLat),
                minLon = minOf(minLon, other.minLon),
                maxLon = maxOf(maxLon, other.maxLon),
                bestRsrp = best.bestRsrp,
                bestRsrpLat = best.bestRsrpLat,
                bestRsrpLon = best.bestRsrpLon,
                firstObservedAt = minOf(firstObservedAt, other.firstObservedAt),
                lastObservedAt = maxOf(lastObservedAt, other.lastObservedAt),
                lastObsLat = latest.lastObsLat,
                lastObsLon = latest.lastObsLon,
                taSamples = mergedTa,
            )
        } else {
            val richer = when {
                other.count != count -> if (other.count > count) other else this
                other.lastObservedAt != lastObservedAt -> if (other.lastObservedAt > lastObservedAt) other else this
                else -> if (other.sumW > sumW) other else this
            }
            richer.copy(
                minLat = minOf(minLat, other.minLat),
                maxLat = maxOf(maxLat, other.maxLat),
                minLon = minOf(minLon, other.minLon),
                maxLon = maxOf(maxLon, other.maxLon),
                bestRsrp = best.bestRsrp,
                bestRsrpLat = best.bestRsrpLat,
                bestRsrpLon = best.bestRsrpLon,
                firstObservedAt = minOf(firstObservedAt, other.firstObservedAt),
                lastObservedAt = maxOf(lastObservedAt, other.lastObservedAt),
                lastObsLat = latest.lastObsLat,
                lastObsLon = latest.lastObsLon,
                taSamples = mergedTa,
            )
        }
    }

    companion object {
        fun keyOf(plmn: String, rat: String, siteId: Long): String = "$plmn:$rat:$siteId"

        fun labelOf(rat: String, siteId: Long): String = when (rat) {
            "NR" -> "gNB $siteId"
            "LTE" -> "eNB $siteId"
            "WCDMA" -> "RNC $siteId"
            else -> "Site $siteId"
        }
    }
}

/** Combined view of one base-station site joining its sector records with its location estimate. */
data class SiteSummary(
    val key: String,
    val plmn: String,
    val rat: String,
    val siteId: Long,
    val label: String,
    val bands: List<String>,
    val pcis: List<Int>,
    val cellIds: List<Long>,
    val simLabels: Set<String>,
    val bestRsrp: Int?,
    val firstSeen: Long,
    val lastSeen: Long,
    val site: VisitedSite?,
    val estimate: SiteLocationEstimate?,
    /** The user's own name and note, empty when not given. */
    val name: String = "",
    val note: String = "",
    val visits: Int = 0,
) {
    val observationCount: Int get() = site?.count ?: 0

    /** What to call it: the user's name, or its number. */
    val title: String get() = name.ifBlank { label }

    /** Usable GPS observations still missing before its place can be estimated. */
    val observationsLeft: Int get() = if (estimate != null) 0 else (SiteLocationEstimator.MIN_OBSERVATIONS - observationCount).coerceAtLeast(0)

    /** Where it is, or failing an estimate where it was strongest: near enough to sort by distance. */
    val place: Pair<Double, Double>? get() = estimate?.let { it.lat to it.lon } ?: site?.let { it.bestRsrpLat to it.bestRsrpLon }
}

/**
 * Remembers each site's estimate until its observations change. The join below runs on every sample
 * and the estimate is an iterative fit, while a sample changes one site out of hundreds.
 */
class SiteEstimates {
    private val known = HashMap<String, Pair<VisitedSite, SiteLocationEstimate?>>()

    @Synchronized
    fun of(site: VisitedSite): SiteLocationEstimate? {
        known[site.key]?.let { (from, estimate) -> if (from === site) return estimate }
        return SiteLocationEstimator.estimate(site).also { known[site.key] = site to it }
    }
}

object SiteSummaries {
    /** The cells of the site [key], strongest first. */
    fun cellsOf(key: String, cells: List<VisitedCell>, gnbBits: Int): List<VisitedCell> =
        cells.filter { c -> c.resolvedSiteId(gnbBits)?.let { VisitedSite.keyOf(c.plmn, c.rat, it) } == key }
            .sortedByDescending { it.bestRsrp ?: Int.MIN_VALUE }

    /** Joins per-cell sector records with per-site location aggregates. */
    fun build(
        cells: List<VisitedCell>,
        sites: List<VisitedSite>,
        gnbBits: Int = 24,
        labels: Map<String, SiteLabel> = emptyMap(),
        estimateOf: (VisitedSite) -> SiteLocationEstimate? = SiteLocationEstimator::estimate,
    ): List<SiteSummary> {
        val cellsBySite = linkedMapOf<String, MutableList<VisitedCell>>()
        for (cell in cells) {
            val sid = cell.resolvedSiteId(gnbBits) ?: continue
            val k = VisitedSite.keyOf(cell.plmn, cell.rat, sid)
            cellsBySite.getOrPut(k) { ArrayList() }.add(cell)
        }
        val sitesByKey = sites.associateBy { it.key }
        val allKeys = LinkedHashSet<String>().apply {
            addAll(sitesByKey.keys)
            addAll(cellsBySite.keys)
        }
        return allKeys.mapNotNull { key ->
            val site = sitesByKey[key]
            val group = cellsBySite[key].orEmpty()
            val sampleCell = group.firstOrNull()
            val plmn = site?.plmn ?: sampleCell?.plmn ?: return@mapNotNull null
            val rat = site?.rat ?: sampleCell?.rat ?: return@mapNotNull null
            val siteId = site?.siteId ?: sampleCell?.resolvedSiteId(gnbBits) ?: return@mapNotNull null
            val estimate = site?.let(estimateOf)
            val bands = group.map { it.band }.filter { it.isNotBlank() && it != "—" }.distinct()
                // By number, so B3 comes before B28.
                .sortedWith(compareBy({ b -> b.dropWhile { !it.isDigit() }.takeWhile { it.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE }, { it }))
            val pcis = group.mapNotNull { it.pci }.distinct().sorted()
            val cellIds = group.map { it.cellId }.distinct().sorted()
            val simLabels = group.flatMapTo(linkedSetOf()) { it.simLabels }
            val bestRsrp = (group.mapNotNull { it.bestRsrp } + listOfNotNull(site?.bestRsrp)).maxOrNull()
            val firstSeen = (group.map { it.firstSeen } + listOfNotNull(site?.firstObservedAt)).minOrNull() ?: 0L
            val lastSeen = (group.map { it.lastSeen } + listOfNotNull(site?.lastObservedAt)).maxOrNull() ?: 0L
            SiteSummary(
                key = key,
                plmn = plmn,
                rat = rat,
                siteId = siteId,
                label = VisitedSite.labelOf(rat, siteId),
                bands = bands,
                pcis = pcis,
                cellIds = cellIds,
                simLabels = simLabels,
                bestRsrp = bestRsrp,
                firstSeen = firstSeen,
                lastSeen = lastSeen,
                site = site,
                estimate = estimate,
                name = labels[key]?.name.orEmpty(),
                note = labels[key]?.note.orEmpty(),
                visits = group.sumOf { it.visits },
            )
        }.sortedWith(compareByDescending<SiteSummary> { it.estimate != null }.thenByDescending { it.lastSeen })
    }
}
