package dev.satotek.cellscope.data.visits

import java.time.Instant
import java.util.Locale

/** The visited cells as a spreadsheet, each with its site's estimated place when there is one. */
object CellCsv {
    const val MIME = "text/csv"
    private const val HEADER =
        "plmn,carrier,rat,cell_id,site_id,sector_id,site_name,band,pci,arfcn,first_seen,last_seen,visits,best_rsrp,sims,note,site_lat,site_lon,site_radius_m"

    fun build(cells: List<Pair<VisitedCell, SiteSummary?>>, carrierOf: (String) -> String?): String = buildString {
        append(HEADER).append("\r\n")
        for ((c, site) in cells) {
            val est = site?.estimate
            listOf(
                c.plmn, carrierOf(c.plmn), c.rat, c.cellId, site?.siteId ?: c.gnbOrEnb, c.sectorId, site?.name, c.band, c.pci, c.arfcn,
                Instant.ofEpochMilli(c.firstSeen), Instant.ofEpochMilli(c.lastSeen), c.visits, c.bestRsrp, c.simLabels.joinToString("; "), c.note,
                est?.let { String.format(Locale.US, "%.6f", it.lat) }, est?.let { String.format(Locale.US, "%.6f", it.lon) },
                est?.confidenceRadiusM?.toInt(),
            ).joinTo(this, ",") { field(it?.toString().orEmpty()) }
            append("\r\n")
        }
    }

    private fun field(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${v.replace("\"", "\"\"")}\"" else v
}
