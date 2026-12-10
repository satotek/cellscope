package dev.satotek.cellscope.ui.overview

import androidx.annotation.StringRes
import dev.satotek.cellscope.R

/** The cards Home can show, in their default order. Ids are stored, so they must never change. */
enum class HomeCard(val id: String, @param:StringRes val labelRes: Int, val canHide: Boolean = true) {
    SIMS("sims", R.string.home_card_sims),

    // The reading is what Home is for; it can move but not go.
    SERVING("serving", R.string.home_card_serving, canHide = false),

    // Next to the serving card, so the two lines read as a pair.
    STANDBY("standby", R.string.home_card_standby),
    NETWORK("network", R.string.home_card_network),
    TICKER("ticker", R.string.home_card_ticker),
    SITE("site", R.string.home_card_site),
    CA("ca", R.string.home_card_ca),
    NEIGHBOURS("neighbours", R.string.home_card_neighbours),
}

/** One card's place in the layout and whether it is shown. */
data class HomeCardSlot(val card: HomeCard, val visible: Boolean)

/**
 * Home's card order and visibility, stored as one string: ids in order, a hidden card prefixed with
 * "-" (`"serving,network,-ticker,…"`). Unknown ids are dropped and cards added in a later version
 * are appended in their default place, so an old setting never hides a new card or breaks parsing.
 */
object HomeLayout {
    val DEFAULT: List<HomeCardSlot> = HomeCard.entries.map { HomeCardSlot(it, true) }

    fun parse(stored: String): List<HomeCardSlot> {
        val byId = HomeCard.entries.associateBy { it.id }
        val read = stored.split(',').mapNotNull { token ->
            val hidden = token.startsWith("-")
            val card = byId[token.removePrefix("-").trim()] ?: return@mapNotNull null
            HomeCardSlot(card, visible = !hidden || !card.canHide)
        }.distinctBy { it.card }
        val missing = HomeCard.entries.filter { c -> read.none { it.card == c } }
        val slots = read.toMutableList()
        for (card in missing) {
            // After the card that precedes it by default, so a new card lands where it was designed to.
            val before = HomeCard.entries.getOrNull(card.ordinal - 1)
            val at = slots.indexOfFirst { it.card == before }.let { if (it < 0) 0 else it + 1 }
            slots.add(at, HomeCardSlot(card, true))
        }
        return slots
    }

    fun format(slots: List<HomeCardSlot>): String = slots.joinToString(",") { (if (it.visible) "" else "-") + it.card.id }

    fun move(slots: List<HomeCardSlot>, from: Int, to: Int): List<HomeCardSlot> {
        if (from !in slots.indices || to !in slots.indices) return slots
        return slots.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun toggle(slots: List<HomeCardSlot>, card: HomeCard): List<HomeCardSlot> =
        slots.map { if (it.card == card && card.canHide) it.copy(visible = !it.visible) else it }
}
