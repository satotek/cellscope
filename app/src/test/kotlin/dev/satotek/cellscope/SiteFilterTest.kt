package dev.satotek.cellscope

import dev.satotek.cellscope.data.telephony.Carrier
import dev.satotek.cellscope.ui.map.SiteFilter
import org.junit.Assert.assertEquals
import org.junit.Test

class SiteFilterTest {
    private data class Site(val plmn: String, val rat: String)

    private val table = mapOf(
        "440-10" to Carrier("JP", "NTT docomo"),
        "440-50" to Carrier("JP", "au"),
        "440-54" to Carrier("JP", "au"),
        "413-02" to Carrier("LK", "Dialog"),
    )
    private val carrierOf = { plmn: String -> table[plmn] ?: Carrier.unknown(plmn) }

    private val sites = listOf(
        Site("440-50", "LTE"),
        Site("440-50", "LTE"),
        Site("440-54", "NR"),
        Site("440-10", "LTE"),
        Site("413-02", "LTE"),
        Site("999-99", "LTE"),
    )

    @Test fun aBrandsPlmnsShareOneChip() {
        val countries = SiteFilter.countries(sites, Site::plmn, carrierOf)
        assertEquals(listOf("JP", "LK", ""), countries.map { it.iso })
        assertEquals(listOf("au" to 3, "NTT docomo" to 1), countries[0].carriers.map { it.first.name to it.second })
        assertEquals("999-99", countries[2].carriers.single().first.name)
    }

    @Test fun hiddenCarriersAndRatsAreDropped() {
        val kept = SiteFilter.apply(sites, Site::plmn, Site::rat, carrierOf, setOf("JP/au"), setOf("NR"))
        assertEquals(listOf("440-10", "413-02", "999-99"), kept.map { it.plmn })
        val noNr = SiteFilter.apply(sites, Site::plmn, Site::rat, carrierOf, emptySet(), setOf("NR"))
        assertEquals(5, noNr.size)
    }

    @Test fun flagsToggleAndIsolateACountry() {
        val countries = SiteFilter.countries(sites, Site::plmn, carrierOf)
        val jp = countries[0]
        val hidden = SiteFilter.toggleCountry(emptySet(), jp)
        assertEquals(setOf("JP/au", "JP/NTT docomo"), hidden)
        // Partly hidden: the tap brings the whole country back.
        assertEquals(emptySet<String>(), SiteFilter.toggleCountry(setOf("JP/au"), jp))
        assertEquals(setOf("LK/Dialog", "/999-99"), SiteFilter.onlyCountry(countries, jp))
    }

    @Test fun flagsComeFromIsoCodes() {
        assertEquals("🇯🇵", Carrier.flagOf("JP"))
        assertEquals("", Carrier.flagOf(""))
        assertEquals("", Carrier.flagOf("jp"))
    }

    @Test fun oneBrandInTwoCountriesStaysApart() {
        val vodafone = mapOf("262-02" to Carrier("DE", "Vodafone"), "222-10" to Carrier("IT", "Vodafone"))
        val countries = SiteFilter.countries(listOf(Site("262-02", "LTE"), Site("222-10", "LTE")), Site::plmn) { vodafone.getValue(it) }
        // Equal counts fall back to the ISO code, so the rows keep their order.
        assertEquals(listOf("DE", "IT"), countries.map { it.iso })
        assertEquals(setOf("IT/Vodafone"), SiteFilter.toggle(emptySet(), "IT/Vodafone"))
        assertEquals(emptySet<String>(), SiteFilter.toggle(setOf("IT/Vodafone"), "IT/Vodafone"))
        assertEquals(emptySet<String>(), SiteFilter.onlyCountry(countries.take(1), countries[0]))
    }
}
