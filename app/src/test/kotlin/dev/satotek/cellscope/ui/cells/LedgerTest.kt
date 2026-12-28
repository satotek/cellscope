package dev.satotek.cellscope.ui.cells

import dev.satotek.cellscope.data.telephony.Carrier
import dev.satotek.cellscope.data.visits.CellCsv
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteEstimates
import dev.satotek.cellscope.data.visits.SiteLabel
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummaries
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class LedgerTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private val carrierOf = { plmn: String ->
        when (plmn) {
            "440-50", "440-54" -> Carrier("JP", "au")
            "440-10" -> Carrier("JP", "docomo")
            else -> null
        }
    }

    private fun cell(id: Long, plmn: String, band: String, rsrp: Int?, visits: Int, first: Long, last: Long, note: String = "", rat: String = "LTE") =
        VisitedCell("$plmn:$rat:$id", plmn, rat, id, band, 7, 1300, first, last, rsrp, visits, setOf("a"), note)

    private fun site(plmn: String, id: Long, observations: Int, lat: Double): VisitedSite {
        var s: VisitedSite? = null
        repeat(observations) { i ->
            s = SiteLocationEstimator.recordObservation(s, plmn, "LTE", id, lat + i * 0.001, 139.0, -90, null, 1_000L * i)
        }
        return s!!
    }

    private val cells = listOf(
        cell(256, "440-50", "B18", -70, 3, now - 5 * day, now - 10),
        cell(257, "440-50", "B1/B3", -95, 9, now, now - 20, note = "roof, \"east\""),
        cell(512, "440-10", "B3", -110, 1, now - 1 * day, now - 5),
        cell(9, "999-99", "n78", null, 2, now - 20 * day, now - 30, rat = "NR"),
    )
    private val sites = SiteSummaries.build(
        cells,
        listOf(site("440-50", 1, 6, 35.0), site("440-10", 2, 4, 36.0)),
        labels = mapOf("440-10:LTE:2" to SiteLabel("440-10:LTE:2", "Station", "", 1)),
    )
    private val cellRows = Ledger.cellRows(cells, sites, 24, here = 36.0 to 139.0)
    private val siteRows = Ledger.siteRows(sites, here = 36.0 to 139.0)

    private fun ids(rows: List<LedgerRow>) = rows.map { it.cell!!.cellId }
    private fun cellsBy(f: LedgerFilter = LedgerFilter(), q: String = "") = ids(Ledger.filter(cellRows, f, q, carrierOf))

    @Test fun filtersAddUpWithinAKindAndNarrowAcrossKinds() {
        assertEquals(listOf(256L, 257L), cellsBy(LedgerFilter(carriers = setOf("JP/au"))))
        assertEquals(listOf(257L, 512L), cellsBy(LedgerFilter(bands = setOf("B3"))))
        assertEquals(listOf(257L), cellsBy(LedgerFilter(carriers = setOf("JP/au"), bands = setOf("B3"))))
        assertEquals(listOf(256L, 257L, 512L), cellsBy(LedgerFilter(carriers = setOf("JP/au", "JP/docomo"))))
        assertEquals("a network the table lacks filters under its number", listOf(9L), cellsBy(LedgerFilter(carriers = setOf("/999-99"))))
        assertEquals(listOf(512L), cellsBy(LedgerFilter(foundOn = CellDay.dayOf(now - day))))
    }

    @Test fun statusLooksAtTheSiteOfACellAndAtItsOwnNote() {
        assertEquals(listOf(256L, 257L), cellsBy(LedgerFilter(status = setOf(LedgerStatus.ESTIMATED))))
        assertEquals(listOf(512L), cellsBy(LedgerFilter(status = setOf(LedgerStatus.ALMOST))))
        assertEquals(listOf(257L), cellsBy(LedgerFilter(status = setOf(LedgerStatus.NOTED))))
        assertEquals(listOf("Station"), Ledger.filter(siteRows, LedgerFilter(status = setOf(LedgerStatus.NOTED)), "", carrierOf).map { it.site!!.title })
    }

    @Test fun searchFindsCarriersNamesAndNumbers() {
        assertEquals(listOf(256L, 257L), cellsBy(q = " AU "))
        assertEquals(listOf(512L), cellsBy(q = "station"))
        assertEquals(listOf(257L), cellsBy(q = "roof"))
        assertEquals(listOf(512L), cellsBy(q = "512"))
    }

    @Test fun sortsByEachOrderWithUnknownsLast() {
        fun by(s: LedgerSort) = ids(Ledger.sort(cellRows, s))
        assertEquals(listOf(512L, 256L, 257L, 9L), by(LedgerSort.RECENT))
        assertEquals(listOf(512L, 256L, 257L, 9L), by(LedgerSort.NEAR))
        assertEquals(listOf(256L, 257L, 512L, 9L), by(LedgerSort.STRONGEST))
        assertEquals(listOf(257L, 256L, 9L, 512L), by(LedgerSort.VISITS))
        assertEquals(listOf(257L, 512L, 256L, 9L), by(LedgerSort.NEWEST))
    }

    @Test fun timeOrdersAreCutIntoDaysAndOthersAreNot() {
        fun parts(s: LedgerSort) = Ledger.sections(Ledger.sort(cellRows, s), s).map { (day, rows) -> day?.let { CellDay.dayOf(now) - it } to ids(rows) }
        assertEquals(listOf(0L to listOf(257L), 1L to listOf(512L), 5L to listOf(256L), 20L to listOf(9L)), parts(LedgerSort.NEWEST))
        assertEquals(listOf(0L to listOf(512L, 256L, 257L, 9L)), parts(LedgerSort.RECENT))
        assertEquals(listOf(null to listOf(256L, 257L, 512L, 9L)), parts(LedgerSort.STRONGEST))
        assertEquals(emptyList<Any>(), Ledger.sections(emptyList(), LedgerSort.RECENT))
    }

    @Test fun discoveriesCountTheDaysUpToToday() {
        assertEquals(listOf(1, 0, 0, 0, 1, 1), Ledger.discoveries(cellRows, CellDay.dayOf(now), 6))
    }

    @Test fun aSiteSumsItsCellsAndSaysWhatItLacks() {
        val au = sites.first { it.siteId == 1L }
        assertEquals(12, au.visits)
        assertEquals("eNB 1", au.title)
        assertEquals(0, au.observationsLeft)
        assertEquals(1, sites.first { it.siteId == 2L }.observationsLeft)
        assertEquals(listOf(256L, 257L), SiteSummaries.cellsOf(au.key, cells, 24).map { it.cellId })
    }

    @Test fun estimatesAreReusedUntilTheObservationsChange() {
        val cache = SiteEstimates()
        val a = site("440-50", 1, 6, 35.0)
        assertSame(cache.of(a), cache.of(a))
        assertNotSame(cache.of(a), cache.of(a.copy(count = 7)))
    }

    @Test fun csvQuotesNotesAndKeepsOneRowPerCell() {
        val lines = CellCsv.build(cellRows.map { it.cell!! to it.site }) { carrierOf(it)?.name }.trimEnd().split("\r\n")
        assertEquals(5, lines.size)
        assertEquals(true, lines[2].contains("\"roof, \"\"east\"\"\""))
        assertEquals("999-99,,NR,9,0", lines[4].take(14))
        assertEquals(lines[0].count { it == ',' }, lines[1].count { it == ',' })
    }
}
