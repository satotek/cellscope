package dev.satotek.cellscope.data.storage

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import androidx.core.database.sqlite.transaction
import dev.satotek.cellscope.data.map.TrackThinner
import dev.satotek.cellscope.data.model.NbSample
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.speed.SpeedDetail
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.visits.CellDay
import dev.satotek.cellscope.data.visits.SiteLabel
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.data.visits.VisitedSite
import java.io.File

/**
 * Pure-Kotlin DDL statements for [CellScopeDatabase], kept separate from [SQLiteOpenHelper] so
 * schema creation and v1 -> v2 upgrade paths can be unit-tested on the JVM.
 */
object CellScopeSchema {
    const val SCHEMA_VERSION = 4

    val V1_STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE samples (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            t INTEGER NOT NULL,
            sub_id INTEGER,
            slot INTEGER,
            sim_label TEXT,
            passive INTEGER NOT NULL DEFAULT 0,
            rat TEXT NOT NULL,
            override_type TEXT,
            nr_state TEXT,
            mcc TEXT,
            mnc TEXT,
            operator TEXT,
            cell_id INTEGER,
            site_id INTEGER,
            sector_id INTEGER,
            pci INTEGER,
            tac INTEGER,
            arfcn INTEGER,
            band TEXT,
            dl_mhz REAL,
            bw_khz INTEGER,
            rsrp INTEGER,
            rsrq INTEGER,
            sinr INTEGER,
            cqi INTEGER,
            ta INTEGER,
            level INTEGER,
            nr_rsrp INTEGER,
            nr_rsrq INTEGER,
            nr_sinr INTEGER,
            nr_pci INTEGER,
            cc_lte INTEGER NOT NULL DEFAULT 0,
            cc_nr INTEGER NOT NULL DEFAULT 0,
            rx_bps INTEGER,
            tx_bps INTEGER,
            rtt_ms REAL,
            lat REAL,
            lon REAL,
            acc_m REAL
        )
        """.trimIndent(),
        "CREATE INDEX idx_samples_t ON samples(t)",
        "CREATE INDEX idx_samples_sub_t ON samples(sub_id, t)",
        "CREATE INDEX idx_samples_site_id ON samples(site_id)",
        """
        CREATE TABLE neighbours (
            sample_id INTEGER NOT NULL REFERENCES samples(id) ON DELETE CASCADE,
            rat TEXT NOT NULL,
            band TEXT,
            pci INTEGER,
            arfcn INTEGER,
            rsrp INTEGER,
            rsrq INTEGER,
            sinr INTEGER
        )
        """.trimIndent(),
        "CREATE INDEX idx_neighbours_sample_id ON neighbours(sample_id)",
        """
        CREATE TABLE events (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            t INTEGER NOT NULL,
            sub_id INTEGER,
            kind TEXT NOT NULL,
            detail TEXT
        )
        """.trimIndent(),
        "CREATE INDEX idx_events_t ON events(t)",
        "CREATE INDEX idx_events_sub_t ON events(sub_id, t)",
        """
        CREATE TABLE sessions (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            start_t INTEGER NOT NULL,
            end_t INTEGER,
            kind TEXT NOT NULL,
            name TEXT NOT NULL,
            sub_id INTEGER
        )
        """.trimIndent(),
        "CREATE INDEX idx_sessions_start_t ON sessions(start_t)",
        """
        CREATE TABLE marks (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            t INTEGER NOT NULL,
            sub_id INTEGER,
            label TEXT NOT NULL,
            lat REAL,
            lon REAL
        )
        """.trimIndent(),
        "CREATE INDEX idx_marks_t ON marks(t)",
    )

    val V2_STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS speed_tests (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            t INTEGER NOT NULL UNIQUE,
            sub_id INTEGER,
            sim_label TEXT,
            dl_mbps REAL NOT NULL,
            ul_mbps REAL NOT NULL,
            min_rtt_ms REAL,
            server TEXT NOT NULL,
            via_cellular INTEGER NOT NULL DEFAULT 1,
            rat TEXT NOT NULL,
            band TEXT NOT NULL,
            pci INTEGER,
            cell_id INTEGER,
            rsrp INTEGER,
            sinr INTEGER,
            lat REAL,
            lon REAL
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_speed_tests_t ON speed_tests(t)",
        """
        CREATE TABLE IF NOT EXISTS visited_cells (
            cell_key TEXT PRIMARY KEY,
            plmn TEXT NOT NULL,
            rat TEXT NOT NULL,
            cell_id INTEGER NOT NULL,
            band TEXT NOT NULL,
            pci INTEGER,
            arfcn INTEGER,
            first_seen INTEGER NOT NULL,
            last_seen INTEGER NOT NULL,
            best_rsrp INTEGER,
            visits INTEGER NOT NULL,
            sim_labels TEXT NOT NULL,
            note TEXT NOT NULL DEFAULT '',
            modified_at INTEGER NOT NULL,
            gnb_or_enb INTEGER,
            sector_id INTEGER
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_visited_cells_last_seen ON visited_cells(last_seen)",
        """
        CREATE TABLE IF NOT EXISTS visited_sites (
            site_key TEXT PRIMARY KEY,
            plmn TEXT NOT NULL,
            rat TEXT NOT NULL,
            site_id INTEGER NOT NULL,
            obs_count INTEGER NOT NULL,
            sum_w REAL NOT NULL,
            sum_w_lat REAL NOT NULL,
            sum_w_lon REAL NOT NULL,
            m2_lat REAL NOT NULL,
            m2_lon REAL NOT NULL,
            min_lat REAL NOT NULL,
            max_lat REAL NOT NULL,
            min_lon REAL NOT NULL,
            max_lon REAL NOT NULL,
            best_rsrp INTEGER NOT NULL,
            best_rsrp_lat REAL NOT NULL,
            best_rsrp_lon REAL NOT NULL,
            first_observed_at INTEGER NOT NULL,
            last_observed_at INTEGER NOT NULL,
            last_obs_lat REAL NOT NULL,
            last_obs_lon REAL NOT NULL,
            ta_samples TEXT NOT NULL DEFAULT '[]'
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_visited_sites_last_observed ON visited_sites(last_observed_at)",
        """
        CREATE TABLE IF NOT EXISTS snapshots (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            t INTEGER NOT NULL,
            file_path TEXT NOT NULL UNIQUE,
            lat REAL,
            lon REAL,
            sub_id INTEGER,
            sim_label TEXT,
            rat TEXT,
            band TEXT,
            pci INTEGER,
            cell_id INTEGER,
            rsrp INTEGER,
            sinr INTEGER,
            serving_summary TEXT NOT NULL DEFAULT '',
            session_id INTEGER REFERENCES sessions(id) ON DELETE SET NULL,
            detail_json TEXT
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_snapshots_t ON snapshots(t)",
        "CREATE INDEX IF NOT EXISTS idx_snapshots_session_id ON snapshots(session_id)",
    )

    // Latency, traces, and the cells seen during a test. One JSON column rather than a child table:
    // it is a few kilobytes, always read with its row, and goes away with it on delete.
    val V3_STATEMENTS: List<String> = listOf(
        "ALTER TABLE speed_tests ADD COLUMN detail_json TEXT",
    )

    // The days are filled from the stored samples after the upgrade, not in it: that takes seconds,
    // and nothing can use the database until onUpgrade returns.
    val V4_STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS cell_days (
            cell_key TEXT NOT NULL,
            day INTEGER NOT NULL,
            first_t INTEGER NOT NULL,
            last_t INTEGER NOT NULL,
            best_rsrp INTEGER,
            PRIMARY KEY (cell_key, day)
        ) WITHOUT ROWID
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS site_labels (
            site_key TEXT PRIMARY KEY,
            name TEXT NOT NULL DEFAULT '',
            note TEXT NOT NULL DEFAULT '',
            modified_at INTEGER NOT NULL
        )
        """.trimIndent(),
    )

    fun createStatements(): List<String> = V1_STATEMENTS + V2_STATEMENTS + V3_STATEMENTS + V4_STATEMENTS

    fun upgradeStatements(oldVersion: Int, newVersion: Int): List<String> {
        val out = ArrayList<String>()
        var v = oldVersion
        if (v < 2 && newVersion >= 2) {
            out.addAll(V2_STATEMENTS)
            v = 2
        }
        if (v < 3 && newVersion >= 3) {
            out.addAll(V3_STATEMENTS)
            v = 3
        }
        if (v < 4 && newVersion >= 4) {
            out.addAll(V4_STATEMENTS)
            v = 4
        }
        return out
    }
}

/**
 * Single SQLite database for all measurement history, neighbour observations, events, sessions,
 * marks, speed tests, visited cells/sites, and snapshot metadata. Opened in WAL mode with foreign
 * keys enabled so background writes do not block UI queries and sample pruning cascades cleanly to
 * `neighbours`.
 */
class CellScopeDatabase(context: Context, name: String = DB_NAME) :
    SQLiteOpenHelper(context.applicationContext, name, null, SCHEMA_VERSION), MeasurementDb {

    private val dbFile: File = context.applicationContext.getDatabasePath(name)

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
        // WAL + NORMAL avoids an fsync per batch while remaining crash-safe at the OS level.
        db.rawQuery("PRAGMA synchronous = NORMAL", null).close()
    }

    override fun onCreate(db: SQLiteDatabase) {
        for (sql in CellScopeSchema.createStatements()) {
            db.execSQL(sql)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (sql in CellScopeSchema.upgradeStatements(oldVersion, newVersion)) {
            db.execSQL(sql)
        }
    }

    /** Sample counts of closed sessions by id; see [sampleCount]. Guarded by itself. */
    private val closedCounts = HashMap<Long, SessionRecord>()

    override fun insertBatch(samples: List<SampleRecord>, events: List<EventRecord>) {
        if (samples.isEmpty() && events.isEmpty()) return
        val db = writableDatabase
        // Non-exclusive transaction lets UI readers query WAL snapshots concurrently.
        db.transaction(exclusive = false) {
            if (samples.isNotEmpty()) {
                val sampleStmt = db.compileStatement(INSERT_SAMPLE_SQL)
                val nbStmt = db.compileStatement(INSERT_NEIGHBOUR_SQL)
                try {
                    for (s in samples) {
                        sampleStmt.clearBindings()
                        sampleStmt.bindLong(1, s.t)
                        sampleStmt.bindOptInt(2, s.subId)
                        sampleStmt.bindOptInt(3, s.slot)
                        sampleStmt.bindOptString(4, s.simLabel)
                        sampleStmt.bindLong(5, if (s.passive) 1L else 0L)
                        sampleStmt.bindString(6, s.rat.name)
                        sampleStmt.bindOptString(7, s.overrideType)
                        sampleStmt.bindOptString(8, s.nrState)
                        sampleStmt.bindOptString(9, s.mcc)
                        sampleStmt.bindOptString(10, s.mnc)
                        sampleStmt.bindOptString(11, s.operator)
                        sampleStmt.bindOptLong(12, s.cellId)
                        sampleStmt.bindOptLong(13, s.siteId)
                        sampleStmt.bindOptInt(14, s.sectorId)
                        sampleStmt.bindOptInt(15, s.pci)
                        sampleStmt.bindOptInt(16, s.tac)
                        sampleStmt.bindOptInt(17, s.arfcn)
                        sampleStmt.bindString(18, s.band)
                        sampleStmt.bindOptDouble(19, s.dlMhz)
                        sampleStmt.bindOptInt(20, s.bwKhz)
                        sampleStmt.bindOptInt(21, s.rsrp)
                        sampleStmt.bindOptInt(22, s.rsrq)
                        sampleStmt.bindOptInt(23, s.sinr)
                        sampleStmt.bindOptInt(24, s.cqi)
                        sampleStmt.bindOptInt(25, s.ta)
                        sampleStmt.bindOptInt(26, s.level)
                        sampleStmt.bindOptInt(27, s.nrRsrp)
                        sampleStmt.bindOptInt(28, s.nrRsrq)
                        sampleStmt.bindOptInt(29, s.nrSinr)
                        sampleStmt.bindOptInt(30, s.nrPci)
                        sampleStmt.bindLong(31, s.ccLte.toLong())
                        sampleStmt.bindLong(32, s.ccNr.toLong())
                        sampleStmt.bindOptLong(33, s.rxBps)
                        sampleStmt.bindOptLong(34, s.txBps)
                        sampleStmt.bindOptDouble(35, s.rttMs)
                        sampleStmt.bindOptDouble(36, s.lat)
                        sampleStmt.bindOptDouble(37, s.lon)
                        sampleStmt.bindOptDouble(38, s.accM?.toDouble())
                        val sampleId = sampleStmt.executeInsert()
                        if (sampleId > 0L && s.neighbours.isNotEmpty()) {
                            for (nb in s.neighbours) {
                                nbStmt.clearBindings()
                                nbStmt.bindLong(1, sampleId)
                                nbStmt.bindString(2, nb.rat.name)
                                nbStmt.bindString(3, nb.band)
                                nbStmt.bindOptInt(4, nb.pci)
                                nbStmt.bindOptInt(5, nb.arfcn)
                                nbStmt.bindOptInt(6, nb.rsrp)
                                nbStmt.bindOptInt(7, nb.rsrq)
                                nbStmt.bindOptInt(8, nb.sinr)
                                nbStmt.executeInsert()
                            }
                        }
                    }
                } finally {
                    nbStmt.close()
                    sampleStmt.close()
                }
            }
            if (events.isNotEmpty()) {
                val eventStmt = db.compileStatement(INSERT_EVENT_SQL)
                try {
                    for (e in events) {
                        eventStmt.clearBindings()
                        eventStmt.bindLong(1, e.t)
                        eventStmt.bindOptInt(2, e.subId)
                        eventStmt.bindString(3, e.kind)
                        eventStmt.bindOptString(4, e.detail)
                        eventStmt.executeInsert()
                    }
                } finally {
                    eventStmt.close()
                }
            }
        }
        forgetCountsCovering(samples)
    }

    /**
     * Backfills and imports can land inside a closed session. Runs after the commit, so a count that
     * was read before it is dropped here and a later one already sees the new rows.
     */
    private fun forgetCountsCovering(samples: List<SampleRecord>) {
        if (samples.isEmpty()) return
        val from = samples.minOf { it.t }
        val to = samples.maxOf { it.t }
        synchronized(closedCounts) {
            closedCounts.values.removeAll { it.startT <= to && (it.endT ?: Long.MAX_VALUE) >= from }
        }
    }

    override fun querySamples(
        fromT: Long,
        toT: Long,
        subId: Int?,
        includePassive: Boolean,
    ): List<SampleRecord> {
        val db = readableDatabase
        val where = StringBuilder("s.t >= ? AND s.t <= ?")
        val args = ArrayList<String>(4).apply {
            add(fromT.toString())
            add(toT.toString())
            if (subId != null) {
                where.append(" AND s.sub_id = ?")
                add(subId.toString())
            }
            if (!includePassive) {
                where.append(" AND s.passive = 0")
            }
        }
        val argArray = args.toTypedArray()

        // Load neighbours in a single joined query instead of one query per sample.
        val nbBySample = HashMap<Long, MutableList<NbSample>>()
        db.rawQuery(
            """
            SELECT n.sample_id, n.rat, n.band, n.pci, n.arfcn, n.rsrp, n.rsrq, n.sinr
            FROM neighbours n
            INNER JOIN samples s ON n.sample_id = s.id
            WHERE $where
            ORDER BY n.sample_id ASC
            """.trimIndent(),
            argArray,
        ).use { c ->
            while (c.moveToNext()) {
                val sid = c.getLong(0)
                val nb = NbSample(
                    rat = parseRat(c.optString(1)),
                    band = c.optString(2) ?: "—",
                    pci = c.optInt(3),
                    arfcn = c.optInt(4),
                    rsrp = c.optInt(5),
                    rsrq = c.optInt(6),
                    sinr = c.optInt(7),
                )
                nbBySample.getOrPut(sid) { ArrayList() }.add(nb)
            }
        }

        val out = ArrayList<SampleRecord>()
        db.rawQuery(
            """
            SELECT $SAMPLE_COLUMNS
            FROM samples s
            WHERE $where
            ORDER BY s.t ASC, s.id ASC
            """.trimIndent(),
            argArray,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(readSampleRow(c, id, nbBySample[id].orEmpty()))
            }
        }
        return out
    }

    override fun sampleTimeSpan(fromT: Long, toT: Long, subId: Int): LongRange? {
        readableDatabase.rawQuery(
            "SELECT MIN(t), MAX(t) FROM samples WHERE sub_id = ? AND t >= ? AND t <= ?",
            arrayOf(subId.toString(), fromT.toString(), toT.toString()),
        ).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0)..c.getLong(1) else null
        }
    }

    override fun rangePreview(fromT: Long, toT: Long, subId: Int, buckets: Int): RangePreview {
        val db = readableDatabase
        val span = (toT - fromT).coerceAtLeast(1L)
        val rangeArgs = arrayOf(subId.toString(), fromT.toString(), toT.toString())
        val rsrp = arrayOfNulls<Float>(buckets)
        var count = 0
        // The numbers are inlined because rawQuery binds text, which would turn off numeric maths.
        db.rawQuery(
            """
            SELECT MIN(${buckets - 1}, CAST((t - $fromT) * 1.0 / $span * $buckets AS INTEGER)) AS b,
                   COUNT(*), AVG(COALESCE(rsrp, nr_rsrp))
            FROM samples
            WHERE sub_id = ? AND t >= ? AND t <= ?
            GROUP BY b
            """.trimIndent(),
            rangeArgs,
        ).use { c ->
            while (c.moveToNext()) {
                count += c.getInt(1)
                rsrp[c.getInt(0)] = c.optFloat(2)
            }
        }
        // Same rule as HistoryStore.eventOrNull, so only the changes themselves leave SQLite.
        val changeAt = ArrayList<Float>()
        db.rawQuery(
            """
            SELECT t FROM (
                SELECT t, id, pci, band, rat,
                       LAG(pci) OVER w AS prev_pci, LAG(band) OVER w AS prev_band, LAG(rat) OVER w AS prev_rat
                FROM samples
                WHERE sub_id = ? AND t >= ? AND t <= ?
                WINDOW w AS (ORDER BY t, id)
            )
            WHERE pci IS NOT NULL AND prev_pci IS NOT NULL
              AND (pci <> prev_pci OR band IS NOT prev_band OR rat <> prev_rat)
            ORDER BY t, id
            """.trimIndent(),
            rangeArgs,
        ).use { c ->
            while (c.moveToNext()) {
                changeAt.add(((c.getLong(0) - fromT).toFloat() / span).coerceIn(0f, 1f))
            }
        }
        return RangePreview(fromT, toT, sampleCount = count, cellChanges = changeAt.size, rsrp = rsrp.asList(), changeAt = changeAt)
    }

    override fun queryTrackSamples(
        fromT: Long,
        toT: Long,
        subId: Int?,
        includePassive: Boolean,
        thinAbove: Int,
    ): TrackSamples {
        val db = readableDatabase
        val where = buildString {
            append("t >= $fromT AND t <= $toT")
            if (subId != null) append(" AND sub_id = $subId")
            if (!includePassive) append(" AND passive = 0")
        }
        var total = 0
        var located = 0
        var meanRsrp: Double? = null
        db.rawQuery("SELECT COUNT(*), COUNT(lat + lon), AVG(COALESCE(rsrp, nr_rsrp)) FROM samples WHERE $where", null).use { c ->
            if (c.moveToFirst()) {
                total = c.getInt(0)
                located = c.getInt(1)
                meanRsrp = c.optDouble(2)
            }
        }
        val cells = HashSet<String>()
        db.rawQuery("SELECT DISTINCT mcc, mnc, rat, cell_id FROM samples WHERE $where AND cell_id IS NOT NULL", null).use { c ->
            while (c.moveToNext()) cells.add("${c.optString(0)}-${c.optString(1)}:${c.optString(2)}:${c.getLong(3)}")
        }
        val out = TrackThinner(enabled = total > thinAbove)
        var lastT = fromT
        var lastId = -1L
        while (true) {
            // Pages, not one long cursor: Android re-runs the query and skips to the row each time a
            // CursorWindow fills, so the cost of one cursor grows with the square of its length.
            val read = db.rawQuery(
                "SELECT $TRACK_COLUMNS, id FROM samples WHERE $where AND t >= $lastT AND (t, id) > ($lastT, $lastId) " +
                    "ORDER BY t, id LIMIT $TRACK_PAGE_ROWS",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    lastT = c.getLong(0)
                    lastId = c.getLong(20)
                    out.add(readTrackRow(c))
                }
                c.count
            }
            if (read < TRACK_PAGE_ROWS) break
        }
        return TrackSamples(out.finish(), located, total, meanRsrp, cells)
    }

    /** Reads [TRACK_COLUMNS]. */
    private fun readTrackRow(c: Cursor): SignalSample = SampleRecord(
        t = c.getLong(0),
        rat = parseRat(c.optString(1)),
        band = c.optString(2) ?: "—",
        pci = c.optInt(3),
        rsrp = c.optInt(4),
        rsrq = c.optInt(5),
        sinr = c.optInt(6),
        nrRsrp = c.optInt(7),
        nrRsrq = c.optInt(8),
        nrSinr = c.optInt(9),
        nrPci = c.optInt(10),
        rxBps = c.optLong(11),
        txBps = c.optLong(12),
        ccLte = c.getInt(13),
        ccNr = c.getInt(14),
        rttMs = c.optDouble(15),
        passive = c.getInt(16) != 0,
        lat = c.optDouble(17),
        lon = c.optDouble(18),
        accM = c.optFloat(19),
    ).toSignalSample()

    override fun querySessionSamples(session: SessionRecord): List<SampleRecord> {
        val end = session.endT ?: Long.MAX_VALUE
        if (session.subId != null) {
            return querySamples(session.startT, end, subId = session.subId, includePassive = true)
        }
        val active = querySamples(session.startT, end, subId = null, includePassive = false)
        return active.ifEmpty { querySamples(session.startT, end, subId = null, includePassive = true) }
    }

    override fun queryEvents(fromT: Long, toT: Long, subId: Int?): List<EventRecord> {
        val db = readableDatabase
        val where = StringBuilder("t >= ? AND t <= ?")
        val args = ArrayList<String>(3).apply {
            add(fromT.toString())
            add(toT.toString())
            if (subId != null) {
                where.append(" AND sub_id = ?")
                add(subId.toString())
            }
        }
        val out = ArrayList<EventRecord>()
        db.rawQuery(
            "SELECT id, t, sub_id, kind, detail FROM events WHERE $where ORDER BY t ASC, id ASC",
            args.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    EventRecord(
                        id = c.getLong(0),
                        t = c.getLong(1),
                        subId = c.optInt(2),
                        kind = c.getString(3),
                        detail = c.optString(4),
                    ),
                )
            }
        }
        return out
    }

    override fun insertSession(
        startT: Long,
        endT: Long?,
        kind: SessionKind,
        name: String,
        subId: Int?,
    ): Long {
        val cv = ContentValues(5).apply {
            put("start_t", startT)
            if (endT != null) put("end_t", endT) else putNull("end_t")
            put("kind", kind.dbValue)
            put("name", name)
            if (subId != null) put("sub_id", subId) else putNull("sub_id")
        }
        return writableDatabase.insertOrThrow("sessions", null, cv)
    }

    override fun closeSession(id: Long, endT: Long) {
        val cv = ContentValues(1).apply { put("end_t", endT) }
        writableDatabase.update("sessions", cv, "id = ?", arrayOf(id.toString()))
    }

    override fun closeOrphanedSessions(): Int {
        val db = writableDatabase
        return db.transaction(exclusive = false) {
            val openIds = ArrayList<Pair<Long, Long>>()
            db.rawQuery("SELECT id, start_t, sub_id FROM sessions WHERE end_t IS NULL", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val startT = c.getLong(1)
                    val subId = c.optInt(2)
                    val maxT = latestSampleInRange(db, startT, subId) ?: startT
                    openIds.add(id to maxT)
                }
            }
            for ((id, endT) in openIds) {
                val cv = ContentValues(1).apply { put("end_t", endT) }
                db.update("sessions", cv, "id = ?", arrayOf(id.toString()))
            }
            openIds.size
        }
    }

    override fun listSessions(): List<SessionRecord> {
        val out = ArrayList<SessionRecord>()
        readableDatabase.rawQuery(
            """
            SELECT s.id, s.start_t, s.end_t, s.kind, s.name, s.sub_id
            FROM sessions s
            ORDER BY s.start_t DESC, s.id DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(readSessionRow(c))
            }
        }
        return out
    }

    override fun latestFix(): LastFix? {
        // Walks idx_samples_t backwards; fixes are on nearly every sample, so this stops at once.
        readableDatabase.rawQuery(
            "SELECT t, lat, lon FROM samples WHERE lat IS NOT NULL AND lon IS NOT NULL ORDER BY t DESC LIMIT 1",
            null,
        ).use { c ->
            return if (c.moveToFirst()) LastFix(c.getLong(0), c.getDouble(1), c.getDouble(2)) else null
        }
    }

    override fun getSession(id: Long): SessionRecord? {
        readableDatabase.rawQuery(
            """
            SELECT s.id, s.start_t, s.end_t, s.kind, s.name, s.sub_id
            FROM sessions s
            WHERE s.id = ?
            """.trimIndent(),
            arrayOf(id.toString()),
        ).use { c ->
            return if (c.moveToFirst()) readSessionRow(c) else null
        }
    }

    override fun findSession(startT: Long, endT: Long?, kind: SessionKind, subId: Int?): SessionRecord? {
        val where = StringBuilder("s.start_t = ? AND s.kind = ?")
        val args = ArrayList<String>(4).apply {
            add(startT.toString())
            add(kind.dbValue)
            if (endT != null) {
                where.append(" AND s.end_t = ?")
                add(endT.toString())
            } else {
                where.append(" AND s.end_t IS NULL")
            }
            if (subId != null) {
                where.append(" AND s.sub_id = ?")
                add(subId.toString())
            } else {
                where.append(" AND s.sub_id IS NULL")
            }
        }
        readableDatabase.rawQuery(
            """
            SELECT s.id, s.start_t, s.end_t, s.kind, s.name, s.sub_id
            FROM sessions s
            WHERE $where
            LIMIT 1
            """.trimIndent(),
            args.toTypedArray(),
        ).use { c ->
            return if (c.moveToFirst()) readSessionRow(c) else null
        }
    }

    override fun deleteSessions(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.transaction(exclusive = false) {
            val stmt = db.compileStatement("DELETE FROM sessions WHERE id = ?")
            try {
                for (id in ids) {
                    stmt.clearBindings()
                    stmt.bindLong(1, id)
                    stmt.executeUpdateDelete()
                }
            } finally {
                stmt.close()
            }
        }
        synchronized(closedCounts) { closedCounts.keys.removeAll(ids.toSet()) }
    }

    override fun pruneOlderThan(cutoffT: Long): Int {
        val db = writableDatabase
        return db.transaction(exclusive = false) {
            val arg = arrayOf(cutoffT.toString())
            val deletedSamples = db.delete(
                "samples",
                "t < ? AND NOT EXISTS ($SESSION_PROTECTS_SAMPLE)",
                arg,
            )
            db.delete(
                "events",
                "t < ? AND NOT EXISTS ($SESSION_PROTECTS_EVENT)",
                arg,
            )
            deletedSamples
        }
    }

    override fun clearUnprotected(): Int {
        val db = writableDatabase
        return db.transaction(exclusive = false) {
            val deletedSamples = db.delete("samples", "NOT EXISTS ($SESSION_PROTECTS_SAMPLE)", null)
            db.delete("events", "NOT EXISTS ($SESSION_PROTECTS_EVENT)", null)
            deletedSamples
        }
    }

    override fun databaseSizeBytes(): Long {
        val wal = File(dbFile.path + "-wal")
        val shm = File(dbFile.path + "-shm")
        var total = 0L
        if (dbFile.isFile) total += dbFile.length()
        if (wal.isFile) total += wal.length()
        if (shm.isFile) total += shm.length()
        return total
    }

    override fun activeDataBytes(): Long {
        return runCatching {
            val db = readableDatabase
            val pageSize = pragmaLong(db, "page_size")
            val pageCount = pragmaLong(db, "page_count")
            val freelist = pragmaLong(db, "freelist_count")
            if (pageSize > 0L) (pageCount - freelist).coerceAtLeast(0L) * pageSize else databaseSizeBytes()
        }.getOrElse { databaseSizeBytes() }
    }

    override fun oldestSampleTime(): Long? {
        readableDatabase.rawQuery("SELECT MIN(t) FROM samples", null).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }

    override fun hasFix(fromT: Long, toT: Long): Boolean {
        readableDatabase.rawQuery(
            "SELECT 1 FROM samples WHERE t >= ? AND t <= ? AND lat IS NOT NULL AND lon IS NOT NULL LIMIT 1",
            arrayOf(fromT.toString(), toT.toString()),
        ).use { c -> return c.moveToFirst() }
    }

    override fun oldestUnprotectedTime(): Long? {
        readableDatabase.rawQuery(
            "SELECT t FROM samples WHERE NOT EXISTS ($SESSION_PROTECTS_SAMPLE) ORDER BY t LIMIT 1",
            null,
        ).use { c -> return if (c.moveToFirst()) c.getLong(0) else null }
    }

    override fun hasUnprotectedSamples(): Boolean {
        // Newest first: with always-record on, the latest rows are the likeliest to be outside a session.
        readableDatabase.rawQuery(
            "SELECT 1 FROM samples WHERE NOT EXISTS ($SESSION_PROTECTS_SAMPLE) ORDER BY t DESC LIMIT 1",
            null,
        ).use { c -> return c.moveToFirst() }
    }

    override fun deleteOldestUnprotected(limit: Int): Int {
        if (limit <= 0) return 0
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ids = ArrayList<Long>(limit)
            var maxT = Long.MIN_VALUE
            db.rawQuery(
                """
                SELECT id, t FROM samples
                WHERE NOT EXISTS ($SESSION_PROTECTS_SAMPLE)
                ORDER BY t ASC, id ASC
                LIMIT ?
                """.trimIndent(),
                arrayOf(limit.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    ids.add(c.getLong(0))
                    val t = c.getLong(1)
                    if (t > maxT) maxT = t
                }
            }
            if (ids.isEmpty()) {
                db.setTransactionSuccessful()
                return 0
            }
            val delStmt = db.compileStatement("DELETE FROM samples WHERE id = ?")
            try {
                for (id in ids) {
                    delStmt.clearBindings()
                    delStmt.bindLong(1, id)
                    delStmt.executeUpdateDelete()
                }
            } finally {
                delStmt.close()
            }
            if (maxT != Long.MIN_VALUE) {
                db.delete(
                    "events",
                    "t <= ? AND NOT EXISTS ($SESSION_PROTECTS_EVENT)",
                    arrayOf(maxT.toString()),
                )
            }
            db.setTransactionSuccessful()
            return ids.size
        } finally {
            db.endTransaction()
        }
    }

    override fun reclaimSpace() {
        val db = writableDatabase
        // VACUUM rewrites the main DB without free pages; truncating WAL then shrinks disk usage.
        val _ = runCatching { db.execSQL("VACUUM") }
        val _ = runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).close() }
    }

    override fun forEachUnprotectedSampleBatch(
        batchSize: Int,
        consumer: (List<SampleRecord>) -> Unit,
    ) {
        val limit = batchSize.coerceIn(1, 500)
        val db = readableDatabase
        var lastT = Long.MIN_VALUE
        var lastId = Long.MIN_VALUE
        while (true) {
            val rawRows = ArrayList<SampleRecord>(limit)
            val ids = ArrayList<Long>(limit)
            db.rawQuery(
                """
                SELECT $SAMPLE_COLUMNS
                FROM samples s
                WHERE NOT EXISTS ($SESSION_PROTECTS_SAMPLE_ALIAS)
                  AND (s.t > ? OR (s.t = ? AND s.id > ?))
                ORDER BY s.t ASC, s.id ASC
                LIMIT ?
                """.trimIndent(),
                arrayOf(lastT.toString(), lastT.toString(), lastId.toString(), limit.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    ids.add(id)
                    rawRows.add(readSampleRow(c, id, emptyList()))
                }
            }
            if (rawRows.isEmpty()) break

            val nbBySample = loadNeighboursByIds(db, ids)
            val batch = if (nbBySample.isEmpty()) {
                rawRows
            } else {
                rawRows.map { r ->
                    val nbs = nbBySample[r.id]
                    if (nbs != null) r.copy(neighbours = nbs) else r
                }
            }
            consumer(batch)
            val last = rawRows.last()
            lastT = last.t
            lastId = last.id
            if (rawRows.size < limit) break
        }
    }

    // ---- speed_tests ----------------------------------------------------------------------

    override fun insertSpeedTest(result: SpeedResult): Boolean = insertSpeedTests(listOf(result)) > 0

    override fun insertSpeedTests(results: List<SpeedResult>): Int {
        if (results.isEmpty()) return 0
        val db = writableDatabase
        var inserted = 0
        return db.transaction(exclusive = false) {
            for (r in results) {
                val id = db.insertWithOnConflict("speed_tests", null, speedValues(r), SQLiteDatabase.CONFLICT_IGNORE)
                if (id != -1L) inserted++
            }
            inserted
        }
    }

    override fun listSpeedTests(): List<SpeedResult> {
        val out = ArrayList<SpeedResult>()
        readableDatabase.rawQuery(
            """
            SELECT t, sub_id, sim_label, dl_mbps, ul_mbps, min_rtt_ms, server, via_cellular,
                   rat, band, pci, cell_id, rsrp, sinr, lat, lon, detail_json
            FROM speed_tests
            ORDER BY t DESC, id DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(readSpeedRow(c))
            }
        }
        return out
    }

    override fun deleteSpeedTest(t: Long): Boolean =
        writableDatabase.delete("speed_tests", "t = ?", arrayOf(t.toString())) > 0

    // ---- visited_cells & visited_sites ----------------------------------------------------

    override fun listVisitedCells(): List<VisitedCell> = listVisitedCellsInternal(readableDatabase)

    override fun getVisitedCell(key: String): VisitedCell? = getVisitedCellInternal(readableDatabase, key)

    override fun listVisitedSites(): List<VisitedSite> = listVisitedSitesInternal(readableDatabase)

    override fun getVisitedSite(key: String): VisitedSite? = getVisitedSiteInternal(readableDatabase, key)

    override fun upsertVisitObservation(cell: VisitedCell, site: VisitedSite?, day: CellDay?) {
        val db = writableDatabase
        db.transaction(exclusive = false) {
            db.insertWithOnConflict("visited_cells", null, visitedCellValues(cell), SQLiteDatabase.CONFLICT_REPLACE)
            if (site != null) {
                db.insertWithOnConflict("visited_sites", null, visitedSiteValues(site), SQLiteDatabase.CONFLICT_REPLACE)
            }
            if (day != null) mergeCellDaysInto(db, listOf(day))
        }
    }

    override fun deleteVisited(cellKeys: Collection<String>, siteKey: String?) {
        val db = writableDatabase
        db.transaction(exclusive = false) {
            for (key in cellKeys) {
                db.delete("visited_cells", "cell_key = ?", arrayOf(key))
                db.delete("cell_days", "cell_key = ?", arrayOf(key))
            }
            if (siteKey != null) {
                db.delete("visited_sites", "site_key = ?", arrayOf(siteKey))
                db.delete("site_labels", "site_key = ?", arrayOf(siteKey))
            }
        }
    }

    override fun deleteVisitedSite(siteKey: String) {
        writableDatabase.delete("visited_sites", "site_key = ?", arrayOf(siteKey))
    }

    override fun hasCellDaysBefore(day: Long): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM cell_days WHERE day < ? LIMIT 1", arrayOf(day.toString())).use { it.moveToFirst() }

    override fun listCellDays(cellKeys: Collection<String>?): List<CellDay> {
        val out = ArrayList<CellDay>()
        fun read(where: String, args: Array<String>?) =
            readableDatabase.rawQuery("SELECT cell_key, day, first_t, last_t, best_rsrp FROM cell_days $where", args).use { c ->
                while (c.moveToNext()) out.add(CellDay(c.getString(0), c.getLong(1), c.getLong(2), c.getLong(3), c.optInt(4)))
            }
        if (cellKeys == null) read("", null) else cellKeys.forEach { read("WHERE cell_key = ?", arrayOf(it)) }
        return out
    }

    override fun cellDaysFromSamples(day: Long, fromT: Long, toT: Long): List<CellDay> {
        val out = ArrayList<CellDay>()
        readableDatabase.rawQuery(
            """
            SELECT mcc || '-' || mnc || ':' || rat || ':' || cell_id AS k, MIN(t), MAX(t), MAX(rsrp)
            FROM samples
            WHERE t >= ? AND t <= ? AND cell_id IS NOT NULL AND mcc IS NOT NULL AND mnc IS NOT NULL
            GROUP BY mcc, mnc, rat, cell_id
            HAVING k IN (SELECT cell_key FROM visited_cells)
            """.trimIndent(),
            arrayOf(fromT.toString(), toT.toString()),
        ).use { c ->
            while (c.moveToNext()) out.add(CellDay(c.getString(0), day, c.getLong(1), c.getLong(2), c.optInt(3)))
        }
        return out
    }

    override fun mergeCellDays(days: List<CellDay>) {
        if (days.isEmpty()) return
        val db = writableDatabase
        db.transaction(exclusive = false) { mergeCellDaysInto(db, days) }
    }

    private fun mergeCellDaysInto(db: SQLiteDatabase, days: List<CellDay>) {
        // The two-argument MAX is null when either side is, which would lose a reading.
        db.compileStatement(
            """
            INSERT INTO cell_days (cell_key, day, first_t, last_t, best_rsrp) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (cell_key, day) DO UPDATE SET
                first_t = MIN(first_t, excluded.first_t),
                last_t = MAX(last_t, excluded.last_t),
                best_rsrp = COALESCE(MAX(best_rsrp, excluded.best_rsrp), best_rsrp, excluded.best_rsrp)
            """.trimIndent(),
        ).use { stmt ->
            for (d in days) {
                stmt.clearBindings()
                stmt.bindString(1, d.cellKey)
                stmt.bindLong(2, d.day)
                stmt.bindLong(3, d.firstT)
                stmt.bindLong(4, d.lastT)
                stmt.bindOptInt(5, d.bestRsrp)
                stmt.executeInsert()
            }
        }
    }

    override fun listSiteLabels(): List<SiteLabel> {
        val out = ArrayList<SiteLabel>()
        readableDatabase.rawQuery("SELECT site_key, name, note, modified_at FROM site_labels", null).use { c ->
            while (c.moveToNext()) out.add(SiteLabel(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        return out
    }

    override fun putSiteLabel(label: SiteLabel) {
        if (label.isBlank) {
            writableDatabase.delete("site_labels", "site_key = ?", arrayOf(label.siteKey))
            return
        }
        val cv = ContentValues(4).apply {
            put("site_key", label.siteKey)
            put("name", label.name)
            put("note", label.note)
            put("modified_at", label.modifiedAt)
        }
        writableDatabase.insertWithOnConflict("site_labels", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun updateVisitedCellNote(key: String, note: String, modifiedAt: Long): Boolean {
        val cv = ContentValues(2).apply {
            put("note", note)
            put("modified_at", modifiedAt)
        }
        return writableDatabase.update("visited_cells", cv, "cell_key = ?", arrayOf(key)) > 0
    }

    override fun mergeVisitedData(cells: List<VisitedCell>, sites: List<VisitedSite>): VisitMergeResult {
        if (cells.isEmpty() && sites.isEmpty()) return VisitMergeResult()
        val db = writableDatabase
        var cellsImported = 0
        var cellsSkipped = 0
        var sitesImported = 0
        var sitesSkipped = 0
        return db.transaction(exclusive = false) {
            for (incoming in cells) {
                val existing = getVisitedCellInternal(db, incoming.key)
                if (existing == null) {
                    db.insertWithOnConflict("visited_cells", null, visitedCellValues(incoming), SQLiteDatabase.CONFLICT_REPLACE)
                    cellsImported++
                } else {
                    val merged = existing.merge(incoming)
                    if (merged == existing) {
                        cellsSkipped++
                    } else {
                        db.insertWithOnConflict("visited_cells", null, visitedCellValues(merged), SQLiteDatabase.CONFLICT_REPLACE)
                        cellsImported++
                    }
                }
            }
            for (incoming in sites) {
                val existing = getVisitedSiteInternal(db, incoming.key)
                if (existing == null) {
                    db.insertWithOnConflict("visited_sites", null, visitedSiteValues(incoming), SQLiteDatabase.CONFLICT_REPLACE)
                    sitesImported++
                } else {
                    val merged = existing.merge(incoming)
                    if (merged == existing) {
                        sitesSkipped++
                    } else {
                        db.insertWithOnConflict("visited_sites", null, visitedSiteValues(merged), SQLiteDatabase.CONFLICT_REPLACE)
                        sitesImported++
                    }
                }
            }
            VisitMergeResult(
                cellsImported = cellsImported,
                cellsSkipped = cellsSkipped,
                sitesImported = sitesImported,
                sitesSkipped = sitesSkipped,
            )
        }
    }

    // ---- snapshots ------------------------------------------------------------------------

    override fun insertSnapshotIfAbsent(snapshot: SnapshotRecord): Boolean {
        val id = writableDatabase.insertWithOnConflict(
            "snapshots",
            null,
            snapshotValues(snapshot),
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        return id != -1L
    }

    override fun listSnapshots(): List<SnapshotRecord> {
        val out = ArrayList<SnapshotRecord>()
        readableDatabase.rawQuery(
            """
            SELECT $SNAPSHOT_COLUMNS
            FROM snapshots
            ORDER BY t DESC, id DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(readSnapshotRow(c))
            }
        }
        return out
    }

    override fun getSnapshotByPath(filePath: String): SnapshotRecord? {
        readableDatabase.rawQuery(
            "SELECT $SNAPSHOT_COLUMNS FROM snapshots WHERE file_path = ? LIMIT 1",
            arrayOf(filePath),
        ).use { c ->
            return if (c.moveToFirst()) readSnapshotRow(c) else null
        }
    }

    override fun deleteSnapshotsByPaths(filePaths: Collection<String>): Int {
        if (filePaths.isEmpty()) return 0
        val db = writableDatabase
        var removed = 0
        return db.transaction(exclusive = false) {
            val stmt = db.compileStatement("DELETE FROM snapshots WHERE file_path = ?")
            try {
                for (path in filePaths) {
                    stmt.clearBindings()
                    stmt.bindString(1, path)
                    removed += stmt.executeUpdateDelete()
                }
            } finally {
                stmt.close()
            }
            removed
        }
    }

    private fun speedValues(r: SpeedResult): ContentValues = ContentValues(16).apply {
        put("t", r.t)
        putOptInt("sub_id", r.subId)
        putOptString("sim_label", r.simLabel)
        put("dl_mbps", r.dlMbps)
        put("ul_mbps", r.ulMbps)
        putOptDouble("min_rtt_ms", r.minRttMs)
        put("server", r.server)
        put("via_cellular", if (r.viaCellular) 1 else 0)
        put("rat", r.rat)
        put("band", r.band)
        putOptInt("pci", r.pci)
        putOptLong("cell_id", r.cellId)
        putOptInt("rsrp", r.rsrp)
        putOptInt("sinr", r.sinr)
        putOptDouble("lat", r.lat)
        putOptDouble("lon", r.lon)
        putOptString("detail_json", r.detail?.encode())
    }

    private fun readSpeedRow(c: Cursor): SpeedResult = SpeedResult(
        t = c.getLong(0),
        subId = c.optInt(1),
        simLabel = c.optString(2),
        dlMbps = c.getDouble(3),
        ulMbps = c.getDouble(4),
        minRttMs = c.optDouble(5),
        server = c.getString(6),
        viaCellular = c.getInt(7) != 0,
        rat = c.getString(8),
        band = c.getString(9),
        pci = c.optInt(10),
        cellId = c.optLong(11),
        rsrp = c.optInt(12),
        sinr = c.optInt(13),
        lat = c.optDouble(14),
        lon = c.optDouble(15),
        detail = SpeedDetail.decode(c.optString(16)),
    )

    private fun visitedCellValues(e: VisitedCell): ContentValues = ContentValues(16).apply {
        put("cell_key", e.key)
        put("plmn", e.plmn)
        put("rat", e.rat)
        put("cell_id", e.cellId)
        put("band", e.band)
        putOptInt("pci", e.pci)
        putOptInt("arfcn", e.arfcn)
        put("first_seen", e.firstSeen)
        put("last_seen", e.lastSeen)
        putOptInt("best_rsrp", e.bestRsrp)
        put("visits", e.visits)
        put("sim_labels", StructuredDataCodecs.encodeStringSetJson(e.simLabels))
        put("note", e.note)
        put("modified_at", e.modifiedAt)
        putOptLong("gnb_or_enb", e.gnbOrEnb)
        putOptInt("sector_id", e.sectorId)
    }

    private fun listVisitedCellsInternal(db: SQLiteDatabase): List<VisitedCell> {
        val out = ArrayList<VisitedCell>()
        db.rawQuery(
            "SELECT $VISITED_CELL_COLUMNS FROM visited_cells ORDER BY last_seen DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(readVisitedCellRow(c))
        }
        return out
    }

    private fun getVisitedCellInternal(db: SQLiteDatabase, key: String): VisitedCell? {
        db.rawQuery(
            "SELECT $VISITED_CELL_COLUMNS FROM visited_cells WHERE cell_key = ? LIMIT 1",
            arrayOf(key),
        ).use { c ->
            return if (c.moveToFirst()) readVisitedCellRow(c) else null
        }
    }

    private fun readVisitedCellRow(c: Cursor): VisitedCell = VisitedCell(
        key = c.getString(0),
        plmn = c.getString(1),
        rat = c.getString(2),
        cellId = c.getLong(3),
        band = c.getString(4),
        pci = c.optInt(5),
        arfcn = c.optInt(6),
        firstSeen = c.getLong(7),
        lastSeen = c.getLong(8),
        bestRsrp = c.optInt(9),
        visits = c.getInt(10),
        simLabels = StructuredDataCodecs.decodeStringSetJson(c.optString(11)),
        note = c.optString(12) ?: "",
        modifiedAt = c.getLong(13),
        gnbOrEnb = c.optLong(14),
        sectorId = c.optInt(15),
    )

    private fun visitedSiteValues(s: VisitedSite): ContentValues = ContentValues(22).apply {
        put("site_key", s.key)
        put("plmn", s.plmn)
        put("rat", s.rat)
        put("site_id", s.siteId)
        put("obs_count", s.count)
        put("sum_w", s.sumW)
        put("sum_w_lat", s.sumWLat)
        put("sum_w_lon", s.sumWLon)
        put("m2_lat", s.m2Lat)
        put("m2_lon", s.m2Lon)
        put("min_lat", s.minLat)
        put("max_lat", s.maxLat)
        put("min_lon", s.minLon)
        put("max_lon", s.maxLon)
        put("best_rsrp", s.bestRsrp)
        put("best_rsrp_lat", s.bestRsrpLat)
        put("best_rsrp_lon", s.bestRsrpLon)
        put("first_observed_at", s.firstObservedAt)
        put("last_observed_at", s.lastObservedAt)
        put("last_obs_lat", s.lastObsLat)
        put("last_obs_lon", s.lastObsLon)
        put("ta_samples", StructuredDataCodecs.encodeTaSamplesJson(s.taSamples))
    }

    private fun listVisitedSitesInternal(db: SQLiteDatabase): List<VisitedSite> {
        val out = ArrayList<VisitedSite>()
        db.rawQuery(
            "SELECT $VISITED_SITE_COLUMNS FROM visited_sites ORDER BY last_observed_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(readVisitedSiteRow(c))
        }
        return out
    }

    private fun getVisitedSiteInternal(db: SQLiteDatabase, key: String): VisitedSite? {
        db.rawQuery(
            "SELECT $VISITED_SITE_COLUMNS FROM visited_sites WHERE site_key = ? LIMIT 1",
            arrayOf(key),
        ).use { c ->
            return if (c.moveToFirst()) readVisitedSiteRow(c) else null
        }
    }

    private fun readVisitedSiteRow(c: Cursor): VisitedSite = VisitedSite(
        key = c.getString(0),
        plmn = c.getString(1),
        rat = c.getString(2),
        siteId = c.getLong(3),
        count = c.getInt(4),
        sumW = c.getDouble(5),
        sumWLat = c.getDouble(6),
        sumWLon = c.getDouble(7),
        m2Lat = c.getDouble(8),
        m2Lon = c.getDouble(9),
        minLat = c.getDouble(10),
        maxLat = c.getDouble(11),
        minLon = c.getDouble(12),
        maxLon = c.getDouble(13),
        bestRsrp = c.getInt(14),
        bestRsrpLat = c.getDouble(15),
        bestRsrpLon = c.getDouble(16),
        firstObservedAt = c.getLong(17),
        lastObservedAt = c.getLong(18),
        lastObsLat = c.getDouble(19),
        lastObsLon = c.getDouble(20),
        taSamples = StructuredDataCodecs.decodeTaSamplesJson(c.optString(21)),
    )

    private fun snapshotValues(s: SnapshotRecord): ContentValues = ContentValues(15).apply {
        put("t", s.t)
        put("file_path", s.filePath)
        putOptDouble("lat", s.lat)
        putOptDouble("lon", s.lon)
        putOptInt("sub_id", s.subId)
        putOptString("sim_label", s.simLabel)
        putOptString("rat", s.rat)
        putOptString("band", s.band)
        putOptInt("pci", s.pci)
        putOptLong("cell_id", s.cellId)
        putOptInt("rsrp", s.rsrp)
        putOptInt("sinr", s.sinr)
        put("serving_summary", s.servingSummary)
        putOptLong("session_id", s.sessionId)
        putOptString("detail_json", s.detailJson)
    }

    private fun readSnapshotRow(c: Cursor): SnapshotRecord = SnapshotRecord(
        id = c.getLong(0),
        t = c.getLong(1),
        filePath = c.getString(2),
        lat = c.optDouble(3),
        lon = c.optDouble(4),
        subId = c.optInt(5),
        simLabel = c.optString(6),
        rat = c.optString(7),
        band = c.optString(8),
        pci = c.optInt(9),
        cellId = c.optLong(10),
        rsrp = c.optInt(11),
        sinr = c.optInt(12),
        servingSummary = c.optString(13) ?: "",
        sessionId = c.optLong(14),
        detailJson = c.optString(15),
    )

    private fun ContentValues.putOptInt(key: String, v: Int?) {
        if (v != null) put(key, v) else putNull(key)
    }

    private fun ContentValues.putOptLong(key: String, v: Long?) {
        if (v != null) put(key, v) else putNull(key)
    }

    private fun ContentValues.putOptDouble(key: String, v: Double?) {
        if (v != null && v.isFinite()) put(key, v) else putNull(key)
    }

    private fun ContentValues.putOptString(key: String, v: String?) {
        if (v != null) put(key, v) else putNull(key)
    }

    private fun loadNeighboursByIds(db: SQLiteDatabase, ids: List<Long>): Map<Long, List<NbSample>> {
        if (ids.isEmpty()) return emptyMap()
        val placeholders = ids.joinToString(",") { "?" }
        val args = Array(ids.size) { ids[it].toString() }
        val nbBySample = HashMap<Long, MutableList<NbSample>>()
        db.rawQuery(
            """
            SELECT sample_id, rat, band, pci, arfcn, rsrp, rsrq, sinr
            FROM neighbours
            WHERE sample_id IN ($placeholders)
            ORDER BY sample_id ASC
            """.trimIndent(),
            args,
        ).use { c ->
            while (c.moveToNext()) {
                val sid = c.getLong(0)
                val nb = NbSample(
                    rat = parseRat(c.optString(1)),
                    band = c.optString(2) ?: "—",
                    pci = c.optInt(3),
                    arfcn = c.optInt(4),
                    rsrp = c.optInt(5),
                    rsrq = c.optInt(6),
                    sinr = c.optInt(7),
                )
                nbBySample.getOrPut(sid) { ArrayList() }.add(nb)
            }
        }
        return nbBySample
    }

    private fun pragmaLong(db: SQLiteDatabase, name: String): Long {
        db.rawQuery("PRAGMA $name", null).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        }
    }

    private fun latestSampleInRange(db: SQLiteDatabase, startT: Long, subId: Int?): Long? {
        val sql = if (subId != null) {
            "SELECT MAX(t) FROM samples WHERE t >= ? AND sub_id = ?"
        } else {
            "SELECT MAX(t) FROM samples WHERE t >= ?"
        }
        val args = if (subId != null) arrayOf(startT.toString(), subId.toString()) else arrayOf(startT.toString())
        db.rawQuery(sql, args).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }

    private fun readSampleRow(c: Cursor, id: Long, neighbours: List<NbSample>): SampleRecord = SampleRecord(
        id = id,
        t = c.getLong(1),
        subId = c.optInt(2),
        slot = c.optInt(3),
        simLabel = c.optString(4),
        passive = c.getInt(5) != 0,
        rat = parseRat(c.optString(6)),
        overrideType = c.optString(7),
        nrState = c.optString(8),
        mcc = c.optString(9),
        mnc = c.optString(10),
        operator = c.optString(11),
        cellId = c.optLong(12),
        siteId = c.optLong(13),
        sectorId = c.optInt(14),
        pci = c.optInt(15),
        tac = c.optInt(16),
        arfcn = c.optInt(17),
        band = c.optString(18) ?: "—",
        dlMhz = c.optDouble(19),
        bwKhz = c.optInt(20),
        rsrp = c.optInt(21),
        rsrq = c.optInt(22),
        sinr = c.optInt(23),
        cqi = c.optInt(24),
        ta = c.optInt(25),
        level = c.optInt(26),
        nrRsrp = c.optInt(27),
        nrRsrq = c.optInt(28),
        nrSinr = c.optInt(29),
        nrPci = c.optInt(30),
        ccLte = c.getInt(31),
        ccNr = c.getInt(32),
        rxBps = c.optLong(33),
        txBps = c.optLong(34),
        rttMs = c.optDouble(35),
        lat = c.optDouble(36),
        lon = c.optDouble(37),
        accM = c.optFloat(38),
        neighbours = neighbours,
    )

    /**
     * Sample count of [s]. Counting walks the session's whole range, and the list is refreshed after
     * every write while the logs are open, so closed sessions are counted once per process: retention
     * never deletes their rows, and [forgetCountsCovering] handles late inserts.
     */
    private fun sampleCount(s: SessionRecord): Int = synchronized(closedCounts) {
        closedCounts[s.id]?.let { if (it.startT == s.startT && it.endT == s.endT && it.subId == s.subId) return it.sampleCount }
        val where = if (s.subId != null) "sub_id = ${s.subId}" else "passive = 0"
        val count = readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM samples WHERE t >= ? AND t <= ? AND $where",
            arrayOf(s.startT.toString(), (s.endT ?: Long.MAX_VALUE).toString()),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        if (s.endT != null) closedCounts[s.id] = s.copy(sampleCount = count)
        count
    }

    private fun readSessionRow(c: Cursor): SessionRecord = SessionRecord(
        id = c.getLong(0),
        startT = c.getLong(1),
        endT = c.optLong(2),
        kind = SessionKind.fromDb(c.optString(3)),
        name = c.getString(4),
        subId = c.optInt(5),
    ).let { it.copy(sampleCount = sampleCount(it)) }

    private fun SQLiteStatement.bindOptInt(idx: Int, v: Int?) {
        if (v != null) bindLong(idx, v.toLong()) else bindNull(idx)
    }

    private fun SQLiteStatement.bindOptLong(idx: Int, v: Long?) {
        if (v != null) bindLong(idx, v) else bindNull(idx)
    }

    private fun SQLiteStatement.bindOptDouble(idx: Int, v: Double?) {
        if (v != null && v.isFinite()) bindDouble(idx, v) else bindNull(idx)
    }

    private fun SQLiteStatement.bindOptString(idx: Int, v: String?) {
        if (v != null) bindString(idx, v) else bindNull(idx)
    }

    private fun Cursor.optInt(idx: Int): Int? = if (isNull(idx)) null else getInt(idx)
    private fun Cursor.optLong(idx: Int): Long? = if (isNull(idx)) null else getLong(idx)
    private fun Cursor.optDouble(idx: Int): Double? = if (isNull(idx)) null else getDouble(idx)
    private fun Cursor.optFloat(idx: Int): Float? = if (isNull(idx)) null else getFloat(idx)
    private fun Cursor.optString(idx: Int): String? = if (isNull(idx)) null else getString(idx)

    companion object {
        const val DB_NAME = "cellscope.db"
        const val SCHEMA_VERSION = CellScopeSchema.SCHEMA_VERSION

        private const val VISITED_CELL_COLUMNS =
            "cell_key, plmn, rat, cell_id, band, pci, arfcn, first_seen, last_seen, best_rsrp, " +
                "visits, sim_labels, note, modified_at, gnb_or_enb, sector_id"

        private const val VISITED_SITE_COLUMNS =
            "site_key, plmn, rat, site_id, obs_count, sum_w, sum_w_lat, sum_w_lon, m2_lat, m2_lon, " +
                "min_lat, max_lat, min_lon, max_lon, best_rsrp, best_rsrp_lat, best_rsrp_lon, " +
                "first_observed_at, last_observed_at, last_obs_lat, last_obs_lon, ta_samples"

        private const val SNAPSHOT_COLUMNS =
            "id, t, file_path, lat, lon, sub_id, sim_label, rat, band, pci, cell_id, rsrp, sinr, " +
                "serving_summary, session_id, detail_json"

        private const val SAMPLE_COLUMNS =
            "s.id, s.t, s.sub_id, s.slot, s.sim_label, s.passive, s.rat, s.override_type, s.nr_state, " +
                "s.mcc, s.mnc, s.operator, s.cell_id, s.site_id, s.sector_id, s.pci, s.tac, s.arfcn, " +
                "s.band, s.dl_mhz, s.bw_khz, s.rsrp, s.rsrq, s.sinr, s.cqi, s.ta, s.level, " +
                "s.nr_rsrp, s.nr_rsrq, s.nr_sinr, s.nr_pci, s.cc_lte, s.cc_nr, s.rx_bps, s.tx_bps, " +
                "s.rtt_ms, s.lat, s.lon, s.acc_m"

        private const val TRACK_COLUMNS =
            "t, rat, band, pci, rsrp, rsrq, sinr, nr_rsrp, nr_rsrq, nr_sinr, nr_pci, rx_bps, tx_bps, " +
                "cc_lte, cc_nr, rtt_ms, passive, lat, lon, acc_m"

        /** Fits one 2 MB CursorWindow at 21 columns of 16 bytes plus the two short strings. */
        private const val TRACK_PAGE_ROWS = 4_000

        private const val INSERT_SAMPLE_SQL =
            "INSERT INTO samples (" +
                "t, sub_id, slot, sim_label, passive, rat, override_type, nr_state, " +
                "mcc, mnc, operator, cell_id, site_id, sector_id, pci, tac, arfcn, " +
                "band, dl_mhz, bw_khz, rsrp, rsrq, sinr, cqi, ta, level, " +
                "nr_rsrp, nr_rsrq, nr_sinr, nr_pci, cc_lte, cc_nr, rx_bps, tx_bps, " +
                "rtt_ms, lat, lon, acc_m" +
                ") VALUES (" +
                "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, " +
                "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?" +
                ")"

        private const val INSERT_NEIGHBOUR_SQL =
            "INSERT INTO neighbours (sample_id, rat, band, pci, arfcn, rsrp, rsrq, sinr) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?)"

        private const val INSERT_EVENT_SQL =
            "INSERT INTO events (t, sub_id, kind, detail) VALUES (?, ?, ?, ?)"

        private const val SESSION_PROTECTS_SAMPLE =
            "SELECT 1 FROM sessions sess " +
                "WHERE samples.t >= sess.start_t " +
                "AND (sess.end_t IS NULL OR samples.t <= sess.end_t) " +
                "AND (sess.sub_id IS NULL OR samples.sub_id = sess.sub_id)"

        private const val SESSION_PROTECTS_SAMPLE_ALIAS =
            "SELECT 1 FROM sessions sess " +
                "WHERE s.t >= sess.start_t " +
                "AND (sess.end_t IS NULL OR s.t <= sess.end_t) " +
                "AND (sess.sub_id IS NULL OR s.sub_id = sess.sub_id)"

        private const val SESSION_PROTECTS_EVENT =
            "SELECT 1 FROM sessions sess " +
                "WHERE events.t >= sess.start_t " +
                "AND (sess.end_t IS NULL OR events.t <= sess.end_t) " +
                "AND (sess.sub_id IS NULL OR events.sub_id = sess.sub_id)"
    }
}
