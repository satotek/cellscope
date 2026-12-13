package dev.satotek.cellscope.data.speed

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.math.abs

/** One throughput reading, [ms] after its phase started. [rttMs] is the latest latency probe then. */
data class TracePoint(val ms: Int, val mbps: Double, val rttMs: Double? = null)

/**
 * One direction of a speed test as it unfolded. [startT] is wall-clock so the points line up with
 * [CellMark]s, which the controller stamps from snapshots rather than from the transfer clock.
 */
data class PhaseTrace(
    val startT: Long,
    val points: List<TracePoint> = emptyList(),
    /** Connect-time probes taken while this phase loaded the link. */
    val loadedRttMs: List<Double> = emptyList(),
    /** Share of sent bytes the server had to resend; only the sending side knows, so download only. */
    val retransPct: Double? = null,
    val durationMs: Long = SpeedPlan.MAX_PHASE_MS,
    /** Stopped by the data cap before [durationMs] ran out. */
    val capped: Boolean = false,
) {
    /**
     * The rate the link held for the best tenth of the phase, past TCP slow start: the figure
     * Cloudflare headlines, so the two can be compared like for like.
     */
    val p90Mbps: Double? get() = SpeedDetail.quantile(points.filter { it.ms >= SLOW_START_MS }.map { it.mbps }, 0.9)

    private companion object {
        const val SLOW_START_MS = 2_000
    }
}

/** The serving cell as it was from [t] until the next mark. */
data class CellMark(
    val t: Long,
    val rat: String,
    /** Primary band first, then each secondary, e.g. "n77+n78". */
    val bands: String,
    val pci: Int?,
    val rsrp: Int?,
    val sinr: Int?,
)

/** Everything a test measured beyond the two averages: latency, the trace, and the radio. */
data class SpeedDetail(
    /** Connect-time probes taken before any load. */
    val idleRttMs: List<Double> = emptyList(),
    val download: PhaseTrace? = null,
    val upload: PhaseTrace? = null,
    val cells: List<CellMark> = emptyList(),
    /** Our address as the test server saw it: behind carrier NAT this is the carrier's, not the phone's. */
    val clientIp: String? = null,
) {
    val ipv6: Boolean? get() = clientIp?.let { ':' in it }
    val idleMs: Double? get() = median(idleRttMs)
    val idleJitterMs: Double? get() = jitter(idleRttMs)
    val downloadLoadedMs: Double? get() = download?.loadedRttMs?.let(::median)
    val uploadLoadedMs: Double? get() = upload?.loadedRttMs?.let(::median)
    val downloadJitterMs: Double? get() = download?.loadedRttMs?.let(::jitter)
    val uploadJitterMs: Double? get() = upload?.loadedRttMs?.let(::jitter)
    val retransPct: Double? get() = download?.retransPct

    /** Handovers and CA reconfigurations; RSRP drift alone does not count. */
    val cellChanges: Int get() = cells.zipWithNext().count { (a, b) -> a.pci != b.pci || a.bands != b.bands }

    fun encode(): String = JsonObject().apply {
        add("idle", JsonArray().apply { idleRttMs.forEach { add(round1(it)) } })
        clientIp?.let { addProperty("client", it) }
        download?.let { add("dl", encodePhase(it)) }
        upload?.let { add("ul", encodePhase(it)) }
        if (cells.isNotEmpty()) {
            add(
                "cells",
                JsonArray().apply {
                    cells.forEach { c ->
                        add(
                            JsonObject().apply {
                                addProperty("t", c.t)
                                addProperty("rat", c.rat)
                                addProperty("bands", c.bands)
                                c.pci?.let { addProperty("pci", it) }
                                c.rsrp?.let { addProperty("rsrp", it) }
                                c.sinr?.let { addProperty("sinr", it) }
                            },
                        )
                    }
                },
            )
        }
    }.toString()

    companion object {
        /** Null for a blank or unreadable column so one bad row costs only its detail, not the result. */
        fun decode(raw: String?): SpeedDetail? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val o = JsonParser.parseString(raw).asJsonObject
                SpeedDetail(
                    idleRttMs = o.getAsJsonArray("idle")?.map { it.asDouble }.orEmpty(),
                    download = o.getAsJsonObject("dl")?.let(::decodePhase),
                    upload = o.getAsJsonObject("ul")?.let(::decodePhase),
                    cells = o.getAsJsonArray("cells")?.map { e ->
                        val c = e.asJsonObject
                        CellMark(
                            t = c.get("t").asLong,
                            rat = c.get("rat")?.asString ?: "—",
                            bands = c.get("bands")?.asString ?: "—",
                            pci = c.get("pci")?.asInt,
                            rsrp = c.get("rsrp")?.asInt,
                            sinr = c.get("sinr")?.asInt,
                        )
                    }.orEmpty(),
                    clientIp = o.get("client")?.asString,
                )
            }.getOrNull()
        }

        // Points go out as [ms, mbps, rtt?] triples: a 10 s phase has 40 of them, and named keys
        // would triple the row size for no gain.
        private fun encodePhase(p: PhaseTrace) = JsonObject().apply {
            addProperty("start", p.startT)
            add(
                "pts",
                JsonArray().apply {
                    p.points.forEach { pt ->
                        add(
                            JsonArray().apply {
                                add(pt.ms)
                                add(round1(pt.mbps))
                                pt.rttMs?.let { add(round1(it)) }
                            },
                        )
                    }
                },
            )
            add("loaded", JsonArray().apply { p.loadedRttMs.forEach { add(round1(it)) } })
            p.retransPct?.let { addProperty("retrans", round2(it)) }
            if (p.durationMs != SpeedPlan.MAX_PHASE_MS) addProperty("dur", p.durationMs)
            if (p.capped) addProperty("capped", true)
        }

        private fun decodePhase(o: JsonObject) = PhaseTrace(
            startT = o.get("start").asLong,
            points = o.getAsJsonArray("pts")?.map { e ->
                val a = e.asJsonArray
                TracePoint(a[0].asInt, a[1].asDouble, if (a.size() > 2) a[2].asDouble else null)
            }.orEmpty(),
            loadedRttMs = o.getAsJsonArray("loaded")?.map { it.asDouble }.orEmpty(),
            retransPct = o.get("retrans")?.asDouble,
            durationMs = o.get("dur")?.asLong ?: SpeedPlan.MAX_PHASE_MS,
            capped = o.get("capped")?.asBoolean ?: false,
        )

        private fun round1(v: Double) = Math.round(v * 10) / 10.0
        private fun round2(v: Double) = Math.round(v * 100) / 100.0

        internal fun median(xs: List<Double>): Double? = quantile(xs, 0.5)

        /** Linear interpolation between closest ranks, as numpy and most plotting tools do. */
        fun quantile(xs: List<Double>, q: Double): Double? {
            if (xs.isEmpty()) return null
            val s = xs.sorted()
            val pos = q * (s.size - 1)
            val lo = pos.toInt()
            val hi = minOf(lo + 1, s.size - 1)
            return s[lo] + (s[hi] - s[lo]) * (pos - lo)
        }

        /** Mean change between consecutive probes, the way RFC 3550 and most speed tests read jitter. */
        internal fun jitter(xs: List<Double>): Double? =
            if (xs.size < 2) null else xs.zipWithNext { a, b -> abs(a - b) }.average()
    }
}

enum class QualityGrade { GOOD, FAIR, POOR }

/** What the link suits, judged from one test. Thresholds sit here so they can be tuned in one place. */
data class SpeedQuality(val streaming: QualityGrade?, val gaming: QualityGrade?, val videoCall: QualityGrade?) {
    companion object {
        fun of(r: SpeedResult): SpeedQuality {
            val d = r.detail
            val idle = d?.idleMs ?: r.minRttMs
            val jitter = d?.idleJitterMs
            val dlLoaded = d?.downloadLoadedMs
            val ulLoaded = d?.uploadLoadedMs
            val worstLoaded = listOfNotNull(dlLoaded, ulLoaded).maxOrNull()
            val streaming = if (!r.measuredDownload) {
                null
            } else {
                grade(
                    good = r.dlMbps >= 25 && (dlLoaded ?: 0.0) <= 300,
                    fair = r.dlMbps >= 5,
                )
            }
            val gaming = if (idle == null) {
                null
            } else {
                grade(
                    good = idle <= 40 && (jitter ?: 0.0) <= 10 && (worstLoaded ?: 0.0) <= 150,
                    fair = idle <= 100 && (jitter ?: 0.0) <= 30 && (worstLoaded ?: 0.0) <= 400,
                )
            }
            val call = if (idle == null || !r.measuredDownload || !r.measuredUpload) {
                null
            } else {
                grade(
                    good = r.dlMbps >= 5 && r.ulMbps >= 3 && idle <= 80 && (jitter ?: 0.0) <= 20 && (ulLoaded ?: 0.0) <= 300,
                    fair = r.dlMbps >= 1.5 && r.ulMbps >= 1 && idle <= 200 && (jitter ?: 0.0) <= 50,
                )
            }
            return SpeedQuality(streaming, gaming, call)
        }

        private fun grade(good: Boolean, fair: Boolean) = when {
            good -> QualityGrade.GOOD
            fair -> QualityGrade.FAIR
            else -> QualityGrade.POOR
        }
    }
}
