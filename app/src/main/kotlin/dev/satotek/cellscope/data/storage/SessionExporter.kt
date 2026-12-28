package dev.satotek.cellscope.data.storage

import dev.satotek.cellscope.data.model.NbSample
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.StringWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class ExportFormat(val extension: String, val mime: String) {
    CSV("csv", "text/csv"),
    JSONL("jsonl", "application/x-ndjson"),
    GPX("gpx", "application/gpx+xml"),
}

/**
 * Generates CSV (exact legacy 27-column layout), JSONL (legacy replay schema), and GPX 1.1 tracks
 * from stored [SampleRecord] rows, written as they are read so that long sessions stay light on heap.
 */
object SessionExporter {
    // Trailing columns only: LogReader.loadCsv reads fixed indexes from the left.
    const val CSV_HEADER =
        "time,lat,lon,rat,override,mcc,mnc,cellId,enb_gnb,sector,pci,tac,arfcn,band,dl_mhz,bw_khz,rsrp,rsrq,sinr,cqi,ta,level,cc_count,nr_state,sub,slot,carrier"

    private const val STALE_EXPORT_MS = 60 * 60_000L

    fun baseFileName(session: SessionRecord, tz: TimeZone = TimeZone.getDefault()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = tz }.format(Date(session.startT))
        return "cellscope-$stamp"
    }

    fun exportToFile(
        dir: File,
        session: SessionRecord,
        records: List<SampleRecord>,
        format: ExportFormat,
        usedNames: MutableSet<String> = HashSet(),
        tz: TimeZone = TimeZone.getDefault(),
        nowMs: Long = System.currentTimeMillis(),
    ): File = create(dir, session, format, usedNames, tz, nowMs).use {
        it.write(records)
        it.file
    }

    /** Starts the file of [session] in [dir]; its samples follow in as many parts as the caller likes. */
    fun create(
        dir: File,
        session: SessionRecord,
        format: ExportFormat,
        usedNames: MutableSet<String> = HashSet(),
        tz: TimeZone = TimeZone.getDefault(),
        nowMs: Long = System.currentTimeMillis(),
    ): SessionFile {
        dir.mkdirs()
        pruneStaleExports(dir, nowMs)
        val base = baseFileName(session, tz)
        var candidate = "$base.${format.extension}"
        var n = 2
        while (!usedNames.add(candidate)) {
            candidate = "$base-${n++}.${format.extension}"
        }
        return SessionFile(File(dir, candidate), session, format, tz)
    }

    class SessionFile internal constructor(
        val file: File,
        session: SessionRecord,
        private val format: ExportFormat,
        private val tz: TimeZone,
    ) : Closeable {
        private val out = file.bufferedWriter(Charsets.UTF_8)

        /** Samples written that had a position, counted for GPX only. */
        var gpsPoints = 0
            private set

        init {
            when (format) {
                ExportFormat.CSV -> writeCsvHeader(out)
                ExportFormat.JSONL -> {}
                ExportFormat.GPX -> writeGpxHeader(out, session.name, session.startT)
            }
        }

        fun write(records: List<SampleRecord>) {
            when (format) {
                ExportFormat.CSV -> writeCsvRows(out, records, tz)
                ExportFormat.JSONL -> writeJsonl(out, records)
                ExportFormat.GPX -> gpsPoints += writeGpxPoints(out, records)
            }
        }

        override fun close() = out.use { if (format == ExportFormat.GPX) writeGpxFooter(it) }
    }

    fun buildCsv(records: List<SampleRecord>, tz: TimeZone = TimeZone.getDefault()): String =
        StringWriter().also { w -> writeCsv(w, records, tz) }.toString()

    fun writeCsv(writer: Writer, records: List<SampleRecord>, tz: TimeZone = TimeZone.getDefault()) {
        val out = if (writer is BufferedWriter) writer else BufferedWriter(writer)
        writeCsvHeader(out)
        writeCsvRows(out, records, tz)
        out.flush()
    }

    private fun writeCsvHeader(out: Writer) {
        out.write(CSV_HEADER)
        out.write('\n'.code)
    }

    private fun writeCsvRows(out: Writer, records: List<SampleRecord>, tz: TimeZone) {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).apply { timeZone = tz }
        for (r in records) {
            out.write(fmt.format(Date(r.t)))
            out.write(','.code)
            out.write(r.lat?.toString() ?: "")
            out.write(','.code)
            out.write(r.lon?.toString() ?: "")
            out.write(','.code)
            out.write(r.rat.name)
            out.write(','.code)
            out.write(csvField(r.overrideType ?: ""))
            out.write(','.code)
            out.write(r.mcc ?: "")
            out.write(','.code)
            out.write(r.mnc ?: "")
            out.write(','.code)
            out.write(r.cellId?.toString() ?: "")
            out.write(','.code)
            out.write(r.siteId?.toString() ?: "")
            out.write(','.code)
            out.write(r.sectorId?.toString() ?: "")
            out.write(','.code)
            out.write(r.pci?.toString() ?: "")
            out.write(','.code)
            out.write(r.tac?.toString() ?: "")
            out.write(','.code)
            out.write(r.arfcn?.toString() ?: "")
            out.write(','.code)
            out.write(csvField(r.band))
            out.write(','.code)
            out.write(r.dlMhz?.toString() ?: "")
            out.write(','.code)
            out.write(r.bwKhz?.toString() ?: "")
            out.write(','.code)
            out.write(r.rsrp?.toString() ?: "")
            out.write(','.code)
            out.write(r.rsrq?.toString() ?: "")
            out.write(','.code)
            out.write(r.sinr?.toString() ?: "")
            out.write(','.code)
            out.write(r.cqi?.toString() ?: "")
            out.write(','.code)
            out.write(r.ta?.toString() ?: "")
            out.write(','.code)
            out.write(r.level?.toString() ?: "")
            out.write(','.code)
            out.write(r.ccCount.toString())
            out.write(','.code)
            out.write(csvField(r.nrState ?: ""))
            out.write(','.code)
            out.write(r.subId?.toString() ?: "")
            out.write(','.code)
            out.write(r.slot?.toString() ?: "")
            out.write(','.code)
            out.write(csvField(r.simLabel ?: ""))
            out.write('\n'.code)
        }
    }

    fun buildJsonl(records: List<SampleRecord>): String =
        StringWriter().also { w -> writeJsonl(w, records) }.toString()

    fun writeJsonl(writer: Writer, records: List<SampleRecord>) {
        writeJsonlInternal(writer, records, includeExtended = false)
    }

    /**
     * Writes JSONL with all legacy replay keys plus extended DB columns so backup archives
     * round-trip losslessly across schema versions.
     */
    fun writeBackupJsonl(writer: Writer, records: List<SampleRecord>) {
        writeJsonlInternal(writer, records, includeExtended = true)
    }

    private fun writeJsonlInternal(writer: Writer, records: List<SampleRecord>, includeExtended: Boolean) {
        val out = if (writer is BufferedWriter) writer else BufferedWriter(writer)
        val sb = StringBuilder(if (includeExtended) 384 else 256)
        for (r in records) {
            sb.setLength(0)
            appendSampleJson(sb, r, includeExtended)
            sb.append('\n')
            out.write(sb.toString())
        }
        out.flush()
    }

    fun buildGpx(sessionName: String, records: List<SampleRecord>, createdAtMs: Long = records.firstOrNull()?.t ?: 0L): String =
        StringWriter().also { w -> writeGpx(w, sessionName, records, createdAtMs) }.toString()

    /**
     * Writes a GPX 1.1 track containing every sample with a finite GPS fix. Returns the number of
     * `<trkpt>` points written.
     */
    fun writeGpx(
        writer: Writer,
        sessionName: String,
        records: List<SampleRecord>,
        createdAtMs: Long = records.firstOrNull()?.t ?: 0L,
    ): Int {
        val out = if (writer is BufferedWriter) writer else BufferedWriter(writer)
        writeGpxHeader(out, sessionName, createdAtMs)
        val points = writeGpxPoints(out, records)
        writeGpxFooter(out)
        out.flush()
        return points
    }

    private fun gpxTimeFormat() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private fun writeGpxHeader(out: Writer, sessionName: String, createdAtMs: Long) {
        out.write("""<?xml version="1.0" encoding="UTF-8"?>""")
        out.write('\n'.code)
        out.write("""<gpx version="1.1" creator="CellScope" xmlns="http://www.topografix.com/GPX/1/1">""")
        out.write('\n'.code)
        out.write("  <metadata>\n")
        out.write("    <name>${escapeXml(sessionName)}</name>\n")
        if (createdAtMs > 0L) {
            out.write("    <time>${gpxTimeFormat().format(Date(createdAtMs))}</time>\n")
        }
        out.write("  </metadata>\n")
        out.write("  <trk>\n")
        out.write("    <name>${escapeXml(sessionName)}</name>\n")
        out.write("    <trkseg>\n")
    }

    /** Returns how many of [records] had a position to write. */
    private fun writeGpxPoints(out: Writer, records: List<SampleRecord>): Int {
        val utcFmt = gpxTimeFormat()
        var points = 0
        for (r in records) {
            val lat = r.lat?.takeIf { it.isFinite() } ?: continue
            val lon = r.lon?.takeIf { it.isFinite() } ?: continue
            points++
            val latStr = String.format(Locale.US, "%.6f", lat)
            val lonStr = String.format(Locale.US, "%.6f", lon)
            val label = buildString {
                append(r.rat.name)
                if (r.band.isNotEmpty() && r.band != "—") append(' ').append(r.band)
                r.pci?.let { append(" · PCI ").append(it) }
            }
            val desc = buildList {
                add("RAT: ${r.rat.name}")
                if (r.band.isNotEmpty() && r.band != "—") add("Band: ${r.band}")
                r.pci?.let { add("PCI: $it") }
                r.rsrp?.let { add("RSRP: $it dBm") }
                r.rsrq?.let { add("RSRQ: $it dB") }
                r.sinr?.let { add("SINR: $it dB") }
                r.nrRsrp?.let { add("NR RSRP: $it dBm") }
            }.joinToString(", ")
            out.write("""      <trkpt lat="$latStr" lon="$lonStr">""")
            out.write('\n'.code)
            out.write("        <time>${utcFmt.format(Date(r.t))}</time>\n")
            out.write("        <name>${escapeXml(label)}</name>\n")
            out.write("        <desc>${escapeXml(desc)}</desc>\n")
            out.write("      </trkpt>\n")
        }
        return points
    }

    private fun writeGpxFooter(out: Writer) {
        out.write("    </trkseg>\n")
        out.write("  </trk>\n")
        out.write("</gpx>\n")
    }

    private fun appendSampleJson(sb: StringBuilder, r: SampleRecord, includeExtended: Boolean) {
        sb.append('{')
        sb.append("\"t\":").append(r.t)
        sb.append(",\"rat\":\"").append(escapeJson(r.rat.name)).append('"')
        sb.append(",\"band\":\"").append(escapeJson(r.band)).append('"')
        r.pci?.let { sb.append(",\"pci\":").append(it) }
        r.rsrp?.let { sb.append(",\"rsrp\":").append(it) }
        r.rsrq?.let { sb.append(",\"rsrq\":").append(it) }
        r.sinr?.let { sb.append(",\"sinr\":").append(it) }
        r.nrRsrp?.let { sb.append(",\"nrRsrp\":").append(it) }
        r.nrRsrq?.let { sb.append(",\"nrRsrq\":").append(it) }
        r.nrSinr?.let { sb.append(",\"nrSinr\":").append(it) }
        r.nrPci?.let { sb.append(",\"nrPci\":").append(it) }
        r.rxBps?.let { sb.append(",\"rxBps\":").append(it) }
        r.txBps?.let { sb.append(",\"txBps\":").append(it) }
        sb.append(",\"ccCount\":").append(r.ccCount)
        sb.append(",\"ccLte\":").append(r.ccLte)
        sb.append(",\"ccNr\":").append(r.ccNr)
        r.rttMs?.takeIf { it.isFinite() }?.let { sb.append(",\"rttMs\":").append(it) }
        r.subId?.let { sb.append(",\"sub\":").append(it) }
        r.simLabel?.let { sb.append(",\"simLabel\":\"").append(escapeJson(it)).append('"') }
        if (includeExtended) {
            r.slot?.let { sb.append(",\"slot\":").append(it) }
            if (r.passive) sb.append(",\"passive\":true")
            r.overrideType?.let { sb.append(",\"override\":\"").append(escapeJson(it)).append('"') }
            r.nrState?.let { sb.append(",\"nrState\":\"").append(escapeJson(it)).append('"') }
            r.mcc?.let { sb.append(",\"mcc\":\"").append(escapeJson(it)).append('"') }
            r.mnc?.let { sb.append(",\"mnc\":\"").append(escapeJson(it)).append('"') }
            r.operator?.let { sb.append(",\"operator\":\"").append(escapeJson(it)).append('"') }
            r.cellId?.let { sb.append(",\"cellId\":").append(it) }
            r.siteId?.let { sb.append(",\"siteId\":").append(it) }
            r.sectorId?.let { sb.append(",\"sectorId\":").append(it) }
            r.tac?.let { sb.append(",\"tac\":").append(it) }
            r.arfcn?.let { sb.append(",\"arfcn\":").append(it) }
            r.dlMhz?.takeIf { it.isFinite() }?.let { sb.append(",\"dlMhz\":").append(it) }
            r.bwKhz?.let { sb.append(",\"bwKhz\":").append(it) }
            r.cqi?.let { sb.append(",\"cqi\":").append(it) }
            r.ta?.let { sb.append(",\"ta\":").append(it) }
            r.level?.let { sb.append(",\"level\":").append(it) }
            r.accM?.takeIf { it.isFinite() }?.let { sb.append(",\"accM\":").append(it) }
        }
        sb.append(",\"neighbours\":[")
        r.neighbours.forEachIndexed { idx, nb ->
            if (idx > 0) sb.append(',')
            appendNbJson(sb, nb)
        }
        sb.append(']')
        val lat = r.lat?.takeIf { it.isFinite() }
        val lon = r.lon?.takeIf { it.isFinite() }
        if (lat != null && lon != null) {
            sb.append(",\"lat\":").append(lat).append(",\"lon\":").append(lon)
        }
        sb.append('}')
    }

    private fun appendNbJson(sb: StringBuilder, nb: NbSample) {
        sb.append("{\"rat\":\"").append(escapeJson(nb.rat.name)).append('"')
        sb.append(",\"band\":\"").append(escapeJson(nb.band)).append('"')
        nb.pci?.let { sb.append(",\"pci\":").append(it) }
        nb.arfcn?.let { sb.append(",\"arfcn\":").append(it) }
        nb.rsrp?.let { sb.append(",\"rsrp\":").append(it) }
        nb.rsrq?.let { sb.append(",\"rsrq\":").append(it) }
        nb.sinr?.let { sb.append(",\"sinr\":").append(it) }
        sb.append('}')
    }

    /** Quote only when a field would split a later reader on commas, quotes, or newlines. */
    internal fun csvField(s: String): String {
        if (s.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return s
        return "\"" + s.replace("\"", "\"\"") + "\""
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

    private fun pruneStaleExports(dir: File, nowMs: Long) {
        val cutoff = nowMs - STALE_EXPORT_MS
        dir.listFiles()?.forEach { f ->
            if (f.isFile &&
                f.name.startsWith("cellscope-") &&
                !f.name.startsWith("cellscope-sites-") &&
                f.lastModified() < cutoff
            ) {
                f.delete()
            }
        }
    }
}
