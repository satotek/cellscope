package dev.satotek.cellscope.ui.overview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {

    @Test
    fun `empty setting gives the default layout`() {
        assertEquals(HomeLayout.DEFAULT, HomeLayout.parse(""))
    }

    @Test
    fun `round trip keeps order and hidden cards`() {
        val slots = HomeLayout.toggle(HomeLayout.move(HomeLayout.DEFAULT, 6, 1), HomeCard.TICKER)
        assertEquals(slots, HomeLayout.parse(HomeLayout.format(slots)))
    }

    @Test
    fun `unknown ids are dropped and new cards land after their default neighbour`() {
        val slots = HomeLayout.parse("serving,bogus,ca,-network")
        val ids = slots.map { it.card }
        assertEquals(HomeCard.entries.size, slots.size)
        // SIMS has nothing before it by default, so it goes first; the stored order holds after it.
        assertEquals(listOf(HomeCard.SIMS, HomeCard.SERVING), ids.take(2))
        assertTrue(ids.indexOf(HomeCard.SERVING) < ids.indexOf(HomeCard.CA))
        // NETWORK was stored hidden and stays so.
        assertEquals(false, slots.first { it.card == HomeCard.NETWORK }.visible)
        // SITE was not stored; it goes after TICKER, which itself went after NETWORK.
        assertEquals(ids.indexOf(HomeCard.TICKER) + 1, ids.indexOf(HomeCard.SITE))
    }

    @Test
    fun `the serving card cannot be hidden`() {
        assertTrue(HomeLayout.toggle(HomeLayout.DEFAULT, HomeCard.SERVING).first { it.card == HomeCard.SERVING }.visible)
        assertTrue(HomeLayout.parse("-serving").first { it.card == HomeCard.SERVING }.visible)
    }

    @Test
    fun `compass points round to the nearest of eight`() {
        assertEquals(0, compassPoint(10.0))
        assertEquals(1, compassPoint(40.0))
        assertEquals(4, compassPoint(181.0))
        assertEquals(0, compassPoint(350.0))
    }

    @Test
    fun `bearing due east and due north`() {
        assertEquals(90.0, bearingDegrees(0.0, 0.0, 0.0, 1.0), 0.01)
        assertEquals(0.0, bearingDegrees(35.0, 139.0, 36.0, 139.0), 0.01)
    }
}
