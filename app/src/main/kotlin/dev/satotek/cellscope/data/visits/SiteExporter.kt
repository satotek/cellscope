package dev.satotek.cellscope.data.visits

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Hand-written KML 2.2 and GeoJSON (RFC 7946) exporter for estimated base-station sites.
 * Only sites with a valid estimate (>= [SiteLocationEstimator.MIN_OBSERVATIONS]) are exported.
 */
object SiteExporter {
    const val MIME_KML = "application/vnd.google-earth.kml+xml"
    const val MIME_GEOJSON = "application/geo+json"
    private const val DISCLAIMER =
        "Estimated base-station locations derived from the user's own measurements, not official locations."
    private const val STALE_EXPORT_MS = 60 * 60 * 1000L

    fun timestamp(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMs))

    fun kmlFileName(stamp: String): String = "cellscope-sites-$stamp.kml"
    fun geoJsonFileName(stamp: String): String = "cellscope-sites-$stamp.geojson"

    fun writeKml(
        dir: File,
        sites: List<SiteSummary>,
        includeConfidenceCircles: Boolean = true,
        stamp: String = timestamp(),
    ): File {
        dir.mkdirs()
        pruneStaleExports(dir)
        return File(dir, kmlFileName(stamp)).apply {
            writeText(buildKml(sites, includeConfidenceCircles), Charsets.UTF_8)
        }
    }

    fun writeGeoJson(
        dir: File,
        sites: List<SiteSummary>,
        stamp: String = timestamp(),
    ): File {
        dir.mkdirs()
        pruneStaleExports(dir)
        return File(dir, geoJsonFileName(stamp)).apply {
            writeText(buildGeoJson(sites), Charsets.UTF_8)
        }
    }

    fun writeCells(dir: File, csv: String, stamp: String = timestamp()): File {
        dir.mkdirs()
        pruneStaleExports(dir)
        return File(dir, "cellscope-cells-$stamp.csv").apply { writeText(csv, Charsets.UTF_8) }
    }

    fun buildKml(sites: List<SiteSummary>, includeConfidenceCircles: Boolean = true): String {
        val estimated = sites.filter { it.estimate != null }
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
            appendLine("  <Document>")
            appendLine("    <name>CellScope Estimated Sites</name>")
            appendLine("    <description>${escapeXml(DISCLAIMER)}</description>")
            // KML colour order is aabbggrr.
            appendStyle(this, "site-lte", "ffff9900", "b3ff9900", "26ff9900")
            appendStyle(this, "site-nr", "ffd966ff", "b3d966ff", "26d966ff")
            appendStyle(this, "site-other", "ff888888", "b3888888", "26888888")

            for (s in estimated) {
                val est = s.estimate ?: continue
                val styleId = when (s.rat) {
                    "NR" -> "site-nr"
                    "LTE" -> "site-lte"
                    else -> "site-other"
                }
                val bandsText = s.bands.ifEmpty { listOf("—") }.joinToString(", ")
                val pcisText = s.pcis.ifEmpty { emptyList() }.joinToString(", ").ifEmpty { "—" }
                val methodLabel = methodDisplay(est.method)
                val radiusM = est.confidenceRadiusM.roundToInt()
                val obsLine = if (est.taSampleCount > 0) {
                    "${est.observationCount} (TA: ${est.taSampleCount})"
                } else {
                    "${est.observationCount}"
                }
                val desc = buildString {
                    appendLine("PLMN: ${s.plmn}")
                    appendLine("RAT: ${s.rat}")
                    appendLine("Bands: $bandsText")
                    appendLine("PCIs: $pcisText")
                    appendLine("Observations: $obsLine")
                    appendLine("Method: $methodLabel")
                    appendLine("Confidence: ±$radiusM m")
                    if (s.bestRsrp != null) appendLine("Best RSRP: ${s.bestRsrp} dBm")
                    append(DISCLAIMER)
                }

                appendLine("    <Placemark>")
                appendLine("      <name>${escapeXml(s.title)}</name>")
                appendLine("      <styleUrl>#$styleId</styleUrl>")
                appendLine("      <description>${escapeXml(desc)}</description>")
                appendLine("      <ExtendedData>")
                appendData(this, "plmn", s.plmn)
                appendData(this, "rat", s.rat)
                appendData(this, "siteId", s.siteId.toString())
                appendData(this, "bands", bandsText)
                appendData(this, "pcis", pcisText)
                appendData(this, "observations", est.observationCount.toString())
                appendData(this, "taSamples", est.taSampleCount.toString())
                appendData(this, "method", methodCode(est.method))
                appendData(this, "confidenceRadiusM", radiusM.toString())
                s.bestRsrp?.let { appendData(this, "bestRsrp", it.toString()) }
                appendLine("      </ExtendedData>")

                val pointCoord = "${fmtCoord(est.lon)},${fmtCoord(est.lat)},0"
                if (includeConfidenceCircles) {
                    val ring = SiteLocationEstimator.circlePolygon(est.lat, est.lon, est.confidenceRadiusM)
                    val ringCoords = ring.joinToString(" ") { (lat, lon) ->
                        "${fmtCoord(lon)},${fmtCoord(lat)},0"
                    }
                    appendLine("      <MultiGeometry>")
                    appendLine("        <Point><coordinates>$pointCoord</coordinates></Point>")
                    appendLine("        <Polygon>")
                    appendLine("          <outerBoundaryIs><LinearRing><coordinates>$ringCoords</coordinates></LinearRing></outerBoundaryIs>")
                    appendLine("        </Polygon>")
                    appendLine("      </MultiGeometry>")
                } else {
                    appendLine("      <Point><coordinates>$pointCoord</coordinates></Point>")
                }
                appendLine("    </Placemark>")
            }

            appendLine("  </Document>")
            appendLine("</kml>")
        }
    }

    fun buildGeoJson(sites: List<SiteSummary>): String {
        val estimated = sites.filter { it.estimate != null }
        return buildString {
            appendLine("{")
            appendLine("""  "type": "FeatureCollection",""")
            appendLine("""  "properties": {""")
            appendLine("""    "generator": "CellScope",""")
            appendLine("""    "disclaimer": "${escapeJson(DISCLAIMER)}"""")
            appendLine("  },")
            append("""  "features": [""")
            if (estimated.isNotEmpty()) appendLine()
            estimated.forEachIndexed { idx, s ->
                val est = s.estimate ?: return@forEachIndexed
                val radiusM = est.confidenceRadiusM.roundToInt()
                appendLine("    {")
                appendLine("""      "type": "Feature",""")
                appendLine("""      "geometry": {""")
                appendLine("""        "type": "Point",""")
                appendLine("""        "coordinates": [${fmtCoord(est.lon)}, ${fmtCoord(est.lat)}]""")
                appendLine("      },")
                appendLine("""      "properties": {""")
                appendLine("""        "name": "${escapeJson(s.label)}",""")
                appendLine("""        "plmn": "${escapeJson(s.plmn)}",""")
                appendLine("""        "rat": "${escapeJson(s.rat)}",""")
                appendLine("""        "siteId": ${s.siteId},""")
                appendLine("""        "bands": [${s.bands.joinToString(", ") { "\"${escapeJson(it)}\"" }}],""")
                appendLine("""        "pcis": [${s.pcis.joinToString(", ")}],""")
                appendLine("""        "observations": ${est.observationCount},""")
                appendLine("""        "taSamples": ${est.taSampleCount},""")
                appendLine("""        "method": "${methodCode(est.method)}",""")
                appendLine("""        "confidenceRadiusM": $radiusM,""")
                if (s.bestRsrp != null) appendLine("""        "bestRsrp": ${s.bestRsrp},""")
                appendLine("""        "estimated": true""")
                appendLine("      }")
                append("    }")
                if (idx != estimated.lastIndex) append(",")
                appendLine()
            }
            if (estimated.isNotEmpty()) append("  ")
            appendLine("]")
            appendLine("}")
        }
    }

    internal fun escapeXml(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    internal fun escapeJson(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(String.format(Locale.US, "\\u%04x", ch.code)) else append(ch)
            }
        }
    }

    private fun appendStyle(sb: StringBuilder, id: String, icon: String, line: String, poly: String) {
        sb.appendLine("""    <Style id="$id">""")
        sb.appendLine("""      <IconStyle><color>$icon</color><scale>1.0</scale></IconStyle>""")
        sb.appendLine("""      <LineStyle><color>$line</color><width>2</width></LineStyle>""")
        sb.appendLine("""      <PolyStyle><color>$poly</color></PolyStyle>""")
        sb.appendLine("    </Style>")
    }

    private fun appendData(sb: StringBuilder, name: String, value: String) {
        sb.appendLine("""        <Data name="${escapeXml(name)}"><value>${escapeXml(value)}</value></Data>""")
    }

    private fun methodCode(m: EstimationMethod): String = when (m) {
        EstimationMethod.CENTROID -> "centroid"
        EstimationMethod.TA_MULTILATERATION -> "ta_multilateration"
    }

    private fun methodDisplay(m: EstimationMethod): String = when (m) {
        EstimationMethod.CENTROID -> "Weighted centroid"
        EstimationMethod.TA_MULTILATERATION -> "TA multilateration"
    }

    private fun fmtCoord(v: Double): String = String.format(Locale.US, "%.6f", v)

    private fun pruneStaleExports(dir: File) {
        val cutoff = System.currentTimeMillis() - STALE_EXPORT_MS
        dir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.startsWith("cellscope-sites-") || f.name.startsWith("cellscope-cells-")) && f.lastModified() < cutoff) {
                f.delete()
            }
        }
    }
}
