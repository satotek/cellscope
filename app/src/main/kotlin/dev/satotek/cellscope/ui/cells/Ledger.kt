package dev.satotek.cellscope.ui.cells

import dev.satotek.cellscope.data.telephony.Carrier
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import java.io.Serializable

/** Observations a site may still lack and count as almost located. */
private const val ALMOST_LEFT = 2

internal enum class LedgerSort { RECENT, NEAR, STRONGEST, VISITS, NEWEST }

internal enum class LedgerStatus { ESTIMATED, ALMOST, NOTED }

/** A site or a cell of the ledger, reduced to what the list filters, sorts and searches by. */
internal class LedgerRow(
    val key: String,
    val plmn: String,
    val rat: String,
    val bands: List<String>,
    val firstSeen: Long,
    val lastSeen: Long,
    val bestRsrp: Int?,
    val visits: Int,
    val noted: Boolean,
    val distanceM: Double?,
    /** The site itself, or the one the cell belongs to; null for a cell without a known site. */
    val site: SiteSummary?,
    /** Null on a site's row. */
    val cell: VisitedCell?,
    searchable: () -> List<String>,
) {
    /** Only a search needs it, and the rows are rebuilt with every sample. */
    val searchable by lazy(LazyThreadSafetyMode.NONE, searchable)
}

/** What the list is narrowed to. Values of one kind add up, kinds narrow each other; empty is no limit. */
internal data class LedgerFilter(
    val carriers: Set<String> = emptySet(),
    val rats: Set<String> = emptySet(),
    val bands: Set<String> = emptySet(),
    val status: Set<LedgerStatus> = emptySet(),
    /** Only what was first seen on this [CellDay.dayOf] day. */
    val foundOn: Long? = null,
) : Serializable {
    /** How many choices the filter sheet holds, for its chip. */
    val sheetCount: Int get() = carriers.size + rats.size + bands.size
    val active: Boolean get() = this != LedgerFilter()
}

internal object Ledger {
    fun siteRows(sites: List<SiteSummary>, here: Pair<Double, Double>?): List<LedgerRow> = sites.map { s ->
        LedgerRow(
            key = s.key,
            plmn = s.plmn,
            rat = s.rat,
            bands = s.bands.flatMap { it.split("/") }.distinct(),
            firstSeen = s.firstSeen,
            lastSeen = s.lastSeen,
            bestRsrp = s.bestRsrp,
            visits = s.visits,
            noted = s.name.isNotBlank() || s.note.isNotBlank(),
            distanceM = distance(here, s),
            site = s,
            cell = null,
        ) {
            listOf(s.label, s.name, s.note, s.plmn, s.rat) + s.bands + s.pcis.map { "$it" } + s.cellIds.map { "$it" } + s.simLabels
        }
    }

    fun cellRows(cells: List<VisitedCell>, sites: List<SiteSummary>, gnbBits: Int, here: Pair<Double, Double>?): List<LedgerRow> {
        val byKey = sites.associateBy { it.key }
        return cells.map { c ->
            val siteId = c.resolvedSiteId(gnbBits)
            val site = siteId?.let { byKey[VisitedSite.keyOf(c.plmn, c.rat, it)] }
            LedgerRow(
                key = c.key,
                plmn = c.plmn,
                rat = c.rat,
                bands = c.band.split("/"),
                firstSeen = c.firstSeen,
                lastSeen = c.lastSeen,
                bestRsrp = c.bestRsrp,
                visits = c.visits,
                noted = c.note.isNotBlank(),
                distanceM = site?.let { distance(here, it) },
                site = site,
                cell = c,
            ) {
                listOfNotNull(c.plmn, c.rat, "${c.cellId}", siteId?.toString(), site?.name, c.band, c.pci?.toString(), c.arfcn?.toString(), c.note) + c.simLabels
            }
        }
    }

    private fun distance(here: Pair<Double, Double>?, s: SiteSummary): Double? {
        val (lat, lon) = here ?: return null
        val (siteLat, siteLon) = s.place ?: return null
        return SiteLocationEstimator.distanceMeters(lat, lon, siteLat, siteLon)
    }

    fun filter(rows: List<LedgerRow>, f: LedgerFilter, query: String, carrierOf: (String) -> Carrier?): List<LedgerRow> {
        val q = query.trim()
        if (!f.active && q.isEmpty()) return rows
        return rows.filter { r ->
            (f.rats.isEmpty() || r.rat in f.rats) &&
                (f.bands.isEmpty() || r.bands.any { it in f.bands }) &&
                (f.carriers.isEmpty() || (carrierOf(r.plmn) ?: Carrier.unknown(r.plmn)).key in f.carriers) &&
                f.status.all { matches(r, it) } &&
                (f.foundOn == null || CellDay.dayOf(r.firstSeen) == f.foundOn) &&
                (
                    q.isEmpty() || carrierOf(r.plmn)?.name?.contains(q, ignoreCase = true) == true ||
                        r.searchable.any { it.contains(q, ignoreCase = true) }
                    )
        }
    }

    private fun matches(r: LedgerRow, s: LedgerStatus): Boolean = when (s) {
        LedgerStatus.ESTIMATED -> r.site?.estimate != null
        LedgerStatus.ALMOST -> r.site?.observationsLeft in 1..ALMOST_LEFT
        LedgerStatus.NOTED -> r.noted
    }

    /** Ties fall back to the most recently used, so equal rows do not trade places. */
    fun sort(rows: List<LedgerRow>, by: LedgerSort): List<LedgerRow> {
        val first: Comparator<LedgerRow> = when (by) {
            LedgerSort.RECENT -> compareByDescending { it.lastSeen }
            LedgerSort.NEAR -> compareBy { it.distanceM ?: Double.MAX_VALUE }
            LedgerSort.STRONGEST -> compareByDescending { it.bestRsrp ?: Int.MIN_VALUE }
            LedgerSort.VISITS -> compareByDescending { it.visits }
            LedgerSort.NEWEST -> compareByDescending { it.firstSeen }
        }
        return rows.sortedWith(first.thenByDescending { it.lastSeen }.thenBy { it.key })
    }

    /** The day [r] stands under when ordered [by] time; null for the orders that are not. */
    fun dayIn(r: LedgerRow, by: LedgerSort): Long? = when (by) {
        LedgerSort.RECENT -> CellDay.dayOf(r.lastSeen)
        LedgerSort.NEWEST -> CellDay.dayOf(r.firstSeen)
        else -> null
    }

    /** Sorted [rows] cut into their days, or one part without a day. */
    fun sections(rows: List<LedgerRow>, by: LedgerSort): List<Pair<Long?, List<LedgerRow>>> =
        rows.groupBy { dayIn(it, by) }.toList()

    /** How many rows were first seen on each of the [days] days up to and including [today], oldest first. */
    fun discoveries(rows: List<LedgerRow>, today: Long, days: Int): List<Int> {
        val out = IntArray(days)
        for (r in rows) {
            val i = days - 1 - (today - CellDay.dayOf(r.firstSeen))
            if (i in 0L until days.toLong()) out[i.toInt()]++
        }
        return out.toList()
    }

    /** Every value the rows have of one kind with its count, most common first. */
    fun counts(rows: List<LedgerRow>, of: (LedgerRow) -> List<String>): List<Pair<String, Int>> =
        rows.flatMap(of).groupingBy { it }.eachCount().toList()
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
}
