package dev.satotek.cellscope

import dev.satotek.cellscope.ui.map.MapPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapPeriodTest {
    @Test fun everyPeriodSurvivesSettings() {
        val all = listOf(
            MapPeriod.Live(5),
            MapPeriod.Recent(24),
            MapPeriod.Today,
            MapPeriod.Range(1_000, 2_000),
            MapPeriod.Session(7, "Trip: north, 10:30"),
        )
        assertEquals(all, all.map { MapPeriod.decode(it.encode()) })
    }

    @Test fun unreadableSettingsFallBackToTheDefault() {
        for (raw in listOf("", "live", "live:x", "live:600", "recent:-1", "range:5", "range:9:3", "session:", "later:1")) {
            assertEquals(raw, MapPeriod.DEFAULT, MapPeriod.decode(raw))
        }
    }

    @Test fun onlyPeriodsReachingNowWithinADayKeepGrowing() {
        assertTrue(MapPeriod.Recent(24).growing)
        assertTrue(MapPeriod.Today.growing)
        assertTrue(MapPeriod.Recent(72).past)
        assertFalse(MapPeriod.Recent(72).growing)
        assertFalse(MapPeriod.Live(60).growing || MapPeriod.Live(60).past)
    }

    @Test fun boundsEndNoLaterThanNow() {
        assertEquals(1_000L..5_000L, MapPeriod.Range(1_000, 9_000).bounds(now = 5_000))
        assertEquals(400_000L..4_000_000L, MapPeriod.Live(60).bounds(now = 4_000_000))
        assertNull(MapPeriod.Session(1, "a").bounds(now = 5_000))
    }
}
