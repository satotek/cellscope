package dev.satotek.cellscope.ui.map

import dev.satotek.cellscope.data.telephony.Carrier

/** One country's row in the map filter: its carriers, busiest first, with how many sites each has. */
data class CarrierCountry(val iso: String, val carriers: List<Pair<Carrier, Int>>) {
    val keys: Set<String> get() = carriers.mapTo(LinkedHashSet()) { it.first.key }
}

/**
 * Narrows the map's estimated sites by carrier and RAT. The filter stores what is hidden, so a
 * carrier first met abroad shows up without a trip to the sheet. Pure, so the rules can be tested.
 */
object SiteFilter {
    fun <S> countries(sites: List<S>, plmnOf: (S) -> String, carrierOf: (String) -> Carrier): List<CarrierCountry> =
        sites.groupingBy { carrierOf(plmnOf(it)) }.eachCount()
            .entries.groupBy { it.key.iso }
            .map { (iso, entries) ->
                CarrierCountry(iso, entries.map { it.key to it.value }.sortedWith(compareByDescending<Pair<Carrier, Int>> { it.second }.thenBy { it.first.name }))
            }
            // The country with most sites first: home before the odd trip abroad. Ties by code, so
            // the rows do not swap places as sites come and go; unplaced codes last.
            .sortedWith(compareByDescending<CarrierCountry> { c -> c.carriers.sumOf { it.second } }.thenBy { it.iso.isEmpty() }.thenBy { it.iso })

    fun <S> apply(
        sites: List<S>,
        plmnOf: (S) -> String,
        ratOf: (S) -> String,
        carrierOf: (String) -> Carrier,
        hiddenCarriers: Set<String>,
        hiddenRats: Set<String>,
    ): List<S> {
        if (hiddenCarriers.isEmpty() && hiddenRats.isEmpty()) return sites
        return sites.filter { ratOf(it) !in hiddenRats && carrierOf(plmnOf(it)).key !in hiddenCarriers }
    }

    /** Tapping a flag: shows the whole country if any of it is hidden, otherwise hides all of it. */
    fun toggleCountry(hidden: Set<String>, country: CarrierCountry): Set<String> =
        if (country.keys.any { it in hidden }) hidden - country.keys else hidden + country.keys

    /** Long-pressing a flag keeps that country alone; the rest, at home or abroad, is hidden. */
    fun onlyCountry(all: List<CarrierCountry>, country: CarrierCountry): Set<String> =
        all.filter { it.iso != country.iso }.flatMapTo(LinkedHashSet()) { it.keys }

    fun toggle(hidden: Set<String>, key: String): Set<String> = if (key in hidden) hidden - key else hidden + key
}
