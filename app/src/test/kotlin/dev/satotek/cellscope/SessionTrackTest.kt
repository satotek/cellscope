package dev.satotek.cellscope

import dev.satotek.cellscope.data.replay.TrackPoint
import dev.satotek.cellscope.data.storage.SessionKind
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.ui.map.SessionTrack
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class SessionTrackTest {
    private val tz = TimeZone.getTimeZone("Asia/Tokyo")
    private val day = 24 * 60 * 60_000L

    // 2026-12-25 00:00 JST
    private val dec25 = 1_798_124_400_000L

    private fun session(start: Long, end: Long?, name: String = SessionRecord.defaultName(start, tz)) =
        SessionRecord(1, start, end, SessionKind.SAVED, name)

    private fun point(t: Long, lat: Double = 35.0) = TrackPoint(t, lat, 139.0, -90)

    @Test fun defaultNamesBecomeTheRangeTheyCover() {
        assertEquals("12/25 – 12/27", SessionTrack.label(session(dec25, dec25 + 3 * day), clock = false, tz))
        assertEquals("12/25 00:00 – 12/28 00:00", SessionTrack.label(session(dec25, dec25 + 3 * day), clock = true, tz))
        assertEquals("12/25 01:00 – 02:30", SessionTrack.label(session(dec25 + 3_600_000, dec25 + 9_000_000), clock = false, tz))
        assertEquals("12/25 00:00 –", SessionTrack.label(session(dec25, null), clock = false, tz))
    }

    @Test fun namesGivenByTheUserStay() {
        assertEquals("Trip north", SessionTrack.label(session(dec25, dec25 + day, "Trip north"), clock = false, tz))
    }

    @Test fun daysListsOnlyDaysWithPoints() {
        val points = listOf(point(dec25 + 5), point(dec25 + 10), point(dec25 + 2 * day), point(dec25 + 3 * day - 1))
        assertEquals(listOf(dec25, dec25 + 2 * day), SessionTrack.days(points, tz))
    }

    @Test fun distanceIgnoresDriftAndBreaks() {
        // An hour of 10 m drift, then 1.1 km north in 100 s, then a fix 100 km away after a pause.
        val parked = (0 until 3_600).map { point(it * 1_000L, 35.0 + (it % 2) * 1e-4) }
        val moved = (1..100).map { point(3_600_000L + it * 1_000L, 35.0 + it * 1e-4) }
        val far = listOf(point(9_000_000L, 36.0))
        assertEquals(1_110.0, SessionTrack.distanceM(parked + moved + far), 60.0)
        assertEquals(0.0, SessionTrack.distanceM(emptyList()), 0.0)
    }
}
