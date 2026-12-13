package dev.satotek.cellscope.data.speed

import org.json.JSONObject

enum class SpeedPhase { LOCATE, LATENCY, DOWNLOAD, UPLOAD, DONE, ERROR }

/** Why a speed test failed; the UI turns it into display text. */
enum class SpeedErrorKind { DNS, TIMEOUT, CONNECT, OTHER }

data class SpeedProgress(
    val phase: SpeedPhase,
    val elapsedMs: Long = 0L,
    val mbps: Double? = null,
    val avgMbps: Double? = null,
    val minRttMs: Double? = null,
    val server: String? = null,
    val viaCellular: Boolean = true,
    val errorKind: SpeedErrorKind? = null,
    val errorDetail: String? = null,
    val result: SpeedResult? = null,
    /** The finished download's rate, carried through the upload phase so both stay on screen. */
    val downloadMbps: Double? = null,
    /** The test so far, for drawing the trace while it runs. */
    val live: SpeedDetail? = null,
)

data class SpeedResult(
    val t: Long,
    val dlMbps: Double,
    val ulMbps: Double,
    val minRttMs: Double?,
    val server: String,
    val rat: String,
    val band: String,
    val pci: Int?,
    val rsrp: Int?,
    val viaCellular: Boolean = true,
    /** Subscription identified on the bound cellular network. Null when unknown or on older results. */
    val subId: Int? = null,
    val simLabel: String? = null,
    val cellId: Long? = null,
    val sinr: Int? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    /** Null for tests recorded before latency and traces were kept. */
    val detail: SpeedDetail? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("t", t)
        put("dlMbps", dlMbps)
        put("ulMbps", ulMbps)
        if (minRttMs != null && minRttMs.isFinite()) put("minRttMs", minRttMs)
        put("server", server)
        put("rat", rat)
        put("band", band)
        if (pci != null) put("pci", pci)
        if (rsrp != null) put("rsrp", rsrp)
        put("viaCellular", viaCellular)
        if (subId != null) put("subId", subId)
        if (simLabel != null) put("simLabel", simLabel)
        if (cellId != null) put("cellId", cellId)
        if (sinr != null) put("sinr", sinr)
        if (lat != null && lat.isFinite()) put("lat", lat)
        if (lon != null && lon.isFinite()) put("lon", lon)
    }

    companion object {
        fun fromJson(o: JSONObject) = SpeedResult(
            t = o.getLong("t"),
            dlMbps = o.getDouble("dlMbps"),
            ulMbps = o.getDouble("ulMbps"),
            minRttMs = if (o.has("minRttMs") && !o.isNull("minRttMs")) o.getDouble("minRttMs").takeIf { it.isFinite() } else null,
            server = o.optString("server", ""),
            rat = o.optString("rat", "—"),
            band = o.optString("band", "—"),
            pci = if (o.has("pci") && !o.isNull("pci")) o.getInt("pci") else null,
            rsrp = if (o.has("rsrp") && !o.isNull("rsrp")) o.getInt("rsrp") else null,
            viaCellular = o.optBoolean("viaCellular", true),
            subId = if (o.has("subId") && !o.isNull("subId")) o.getInt("subId") else null,
            simLabel = if (o.has("simLabel") && !o.isNull("simLabel")) o.optString("simLabel").takeIf { it.isNotEmpty() } else null,
            cellId = if (o.has("cellId") && !o.isNull("cellId")) o.getLong("cellId") else null,
            sinr = if (o.has("sinr") && !o.isNull("sinr")) o.getInt("sinr") else null,
            lat = if (o.has("lat") && !o.isNull("lat")) o.getDouble("lat").takeIf { it.isFinite() } else null,
            lon = if (o.has("lon") && !o.isNull("lon")) o.getDouble("lon").takeIf { it.isFinite() } else null,
        )
    }
}
