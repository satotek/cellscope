package dev.satotek.cellscope.data.speed

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.storage.MeasurementDb
import dev.satotek.cellscope.data.storage.StructuredDataCodecs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone

interface SpeedResultStore {
    fun load(): List<SpeedResult>
    fun insert(result: SpeedResult)
    fun delete(t: Long)
}

/** SQLite-backed [SpeedResultStore] persisting each speed test as one row in `speed_tests`. */
class DbSpeedResultStore(private val db: MeasurementDb) : SpeedResultStore {
    override fun load(): List<SpeedResult> = db.listSpeedTests()
    override fun insert(result: SpeedResult) {
        db.insertSpeedTest(result)
    }
    override fun delete(t: Long) {
        db.deleteSpeedTest(t)
    }
}

/** Shares one measurement session across the activity and overlay hosts. */
class SpeedTestController(
    private val scope: CoroutineScope,
    private val store: SpeedResultStore,
    private val snapshot: () -> Snapshot,
    private val server: () -> String,
    private val elapsedRealtimeNanos: () -> Long,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onStoreChanged: () -> Unit = {},
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val plan: () -> SpeedPlan = { SpeedPlan() },
    private val measure: (String?, CellEntry?, Int?, SpeedPlan) -> Flow<SpeedProgress>,
) {
    private val _speedState = MutableStateFlow<SpeedProgress?>(null)
    val speedState: StateFlow<SpeedProgress?> = _speedState
    private val _speedResults = MutableStateFlow<List<SpeedResult>>(emptyList())
    val speedResults: StateFlow<List<SpeedResult>> = _speedResults
    private var speedJob: Job? = null

    init {
        _speedResults.value = store.load()
    }

    /** [override] runs this one test differently without touching the saved defaults. */
    fun start(override: SpeedPlan? = null) {
        if (speedJob?.isActive == true) return
        val startSnapshot = snapshot()
        val serving = startSnapshot.serving?.takeIf {
            it.timestampNanos > 0 && elapsedRealtimeNanos() - it.timestampNanos in 0L until 30_000_000_000L
        }
        val server = server().ifBlank { null }
        val shownSubId = startSnapshot.sim?.subId
        // The test runs on the data SIM; the shown SIM's cells describe it only when they are the same.
        val watchCells = startSnapshot.sims.firstOrNull { it.subId == shownSubId }?.isDds ?: (startSnapshot.sims.size <= 1)
        val marks = ArrayList<CellMark>()
        val runPlan = override ?: plan()
        speedJob = scope.launch {
            measure(server, serving, shownSubId, runPlan).collect { raw ->
                val p = raw.copy(kind = runPlan.kind)
                if (watchCells && p.result == null) cellMark(snapshot(), wallClock())?.let { m -> if (marks.lastOrNull()?.sameAs(m) != true) marks.add(m) }
                _speedState.value = p.copy(live = p.live?.copy(cells = marks.toList()))
                p.result?.let { r ->
                    val currentSnapshot = snapshot()
                    val measuredSim = startSnapshot.sims.firstOrNull { it.subId == r.subId }
                        ?: currentSnapshot.sims.firstOrNull { it.subId == r.subId }
                    val contextCell = serving.takeIf { r.subId != null && r.subId == startSnapshot.sim?.subId }
                    val loc = startSnapshot.location ?: currentSnapshot.location
                    val stamped = r.copy(
                        simLabel = measuredSim?.label,
                        cellId = r.cellId ?: contextCell?.cellId,
                        sinr = r.sinr ?: contextCell?.sinr,
                        lat = r.lat?.takeIf { it.isFinite() } ?: loc?.first?.takeIf { it.isFinite() },
                        lon = r.lon?.takeIf { it.isFinite() } ?: loc?.second?.takeIf { it.isFinite() },
                        detail = r.detail?.copy(cells = if (r.subId != null && r.subId == shownSubId) marks.toList() else emptyList()),
                    )
                    _speedState.value = p.copy(result = stamped, live = stamped.detail)
                    withContext(ioDispatcher) { store.insert(stamped) }
                    _speedResults.value = (listOf(stamped) + _speedResults.value.filterNot { it.t == stamped.t })
                        .sortedByDescending { it.t }
                    onStoreChanged()
                }
            }
        }
    }

    private fun cellMark(s: Snapshot, t: Long): CellMark? {
        val c = s.serving ?: return null
        val bands = (listOf(c) + s.secondaries).joinToString("+") { it.bandLabel }
        return CellMark(t, c.rat.name, bands, c.pci, c.rsrp, c.sinr)
    }

    private fun CellMark.sameAs(o: CellMark) = rat == o.rat && bands == o.bands && pci == o.pci && rsrp == o.rsrp && sinr == o.sinr

    fun cancel() {
        speedJob?.cancel()
        speedJob = null
        _speedState.value = null
    }

    fun delete(r: SpeedResult) {
        _speedResults.value = _speedResults.value.filter { it.t != r.t }
        scope.launch(ioDispatcher) {
            store.delete(r.t)
            onStoreChanged()
        }
    }

    /** Generates `speed.csv` from the persisted database rows into [dir] (typically `cacheDir/exports`). */
    fun writeSpeedCsv(dir: File, tz: TimeZone = TimeZone.getDefault()): File {
        dir.mkdirs()
        val f = File(dir, "speed.csv")
        val rows = store.load()
        f.writeText(StructuredDataCodecs.formatSpeedCsv(rows, tz))
        return f
    }

    fun reload() {
        _speedResults.value = store.load()
    }

    suspend fun reloadAsync() {
        val loaded = withContext(ioDispatcher) { store.load() }
        _speedResults.value = loaded
    }
}
