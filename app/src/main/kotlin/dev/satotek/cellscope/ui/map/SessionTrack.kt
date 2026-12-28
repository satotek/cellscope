package dev.satotek.cellscope.ui.map

import dev.satotek.cellscope.data.map.TrackGeoJson
import dev.satotek.cellscope.data.replay.TrackPoint
import dev.satotek.cellscope.data.storage.SessionRecord
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What the map says about a past session, kept free of Compose so it can be tested. */
object SessionTrack {
    private val DEFAULT_NAME = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")

    /** Movement below this is GPS drift; adding it up would walk a phone on a desk for kilometres a day. */
    private const val MIN_STEP_M = 50.0

    /**
     * The name the user gave [s], or its range when it still has the default one: the start time to
     * the second says less than "12/25 – 12/27" and does not fit a chip. [clock] adds the times.
     */
    fun label(s: SessionRecord, clock: Boolean, tz: TimeZone = TimeZone.getDefault()): String {
        if (!DEFAULT_NAME.matches(s.name)) return s.name
        fun fmt(pattern: String, t: Long) = SimpleDateFormat(pattern, Locale.US).apply { timeZone = tz }.format(Date(t))
        val end = s.endT ?: return fmt("M/d HH:mm", s.startT) + " –"
        // A range ending at midnight ends with the day before, not with an extra empty one.
        val lastDay = fmt("M/d", (end - 1).coerceAtLeast(s.startT))
        val firstDay = fmt("M/d", s.startT)
        return when {
            firstDay == lastDay -> "$firstDay ${fmt("HH:mm", s.startT)} – ${fmt("HH:mm", end)}"
            clock -> "${fmt("M/d HH:mm", s.startT)} – ${fmt("M/d HH:mm", end)}"
            else -> "$firstDay – $lastDay"
        }
    }

    /** "12/25 – 12/27", the days from [from] to [to]. */
    fun rangeLabel(from: Long, to: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("M/d", Locale.US).apply { timeZone = tz }
        return "${fmt.format(Date(from))} – ${fmt.format(Date(to))}"
    }

    /** Local midnights of the days [points] touch, in order. */
    fun days(points: List<TrackPoint>, tz: TimeZone = TimeZone.getDefault()): List<Long> {
        val out = ArrayList<Long>()
        var next = Long.MIN_VALUE
        for (p in points) {
            if (p.t < next) continue
            val day = dayRange(p.t, tz)
            out.add(day.first)
            next = day.last + 1
        }
        return out
    }

    /** The local day holding [t], from midnight to the millisecond before the next. */
    fun dayRange(t: Long, tz: TimeZone = TimeZone.getDefault()): LongRange {
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = t
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(Calendar.DAY_OF_MONTH, 1)
        return start until cal.timeInMillis
    }

    /** Distance travelled along [points], without the breaks the map does not draw either. */
    fun distanceM(points: List<TrackPoint>): Double {
        var anchor = points.firstOrNull() ?: return 0.0
        var total = 0.0
        for (i in 1 until points.size) {
            val p = points[i]
            if (TrackGeoJson.breaksBetween(points[i - 1], p)) {
                anchor = p
                continue
            }
            val d = SiteLocationEstimator.distanceMeters(anchor.lat, anchor.lon, p.lat, p.lon)
            if (d >= MIN_STEP_M) {
                total += d
                anchor = p
            }
        }
        return total
    }

    /** Sites with at least one cell in [cells], given as "plmn:rat:cellId". */
    fun sitesUsed(sites: List<SiteSummary>, cells: Set<String>): List<SiteSummary> =
        sites.filter { s -> s.cellIds.any { "${s.plmn}:${s.rat}:$it" in cells } }
}
