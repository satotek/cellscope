package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.speed.DbSpeedResultStore
import dev.satotek.cellscope.data.speed.SpeedPhase
import dev.satotek.cellscope.data.speed.SpeedProgress
import dev.satotek.cellscope.data.speed.SpeedResult
import dev.satotek.cellscope.data.speed.SpeedTestController
import dev.satotek.cellscope.data.telephony.SimInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.TimeZone

class SpeedTestControllerTest {

    private fun sim(id: Int, label: String) = SimInfo(id, id, 0, label, false, id == 1, false)

    private fun result(t: Long = 1, subId: Int? = 2) = SpeedResult(
        t, 100.0, 20.0, 10.0, "test", "LTE", "B3", 10, -90, subId = subId,
    )

    private fun servingCell() = CellEntry(
        rat = Rat.LTE,
        registered = true,
        isPrimary = true,
        isSecondary = false,
        mcc = "440",
        mnc = "54",
        operator = "KDDI",
        cellId = 987654321L,
        gnbOrEnb = 385802L,
        sectorId = 17,
        pci = 179,
        tac = 12345,
        arfcn = 1300,
        bands = listOf(3),
        bandwidthKhz = 20_000,
        dlMhz = 1815.0,
        ulMhz = 1720.0,
        rssi = -75,
        rsrp = -88,
        rsrq = -10,
        sinr = 15,
        cqi = 12,
        ta = 4,
        csiRsrp = null,
        csiRsrq = null,
        csiSinr = null,
        level = 4,
        asuLevel = 50,
        timestampNanos = 10_000_000_000L,
    )

    @Test fun labelsFollowTheMeasuredNetworkEvenAfterSelectionChanges() = runBlocking {
        val first = sim(1, "first")
        val second = sim(2, "second")
        var snapshot = Snapshot(sim = first, sims = listOf(first, second))
        val events = Channel<SpeedProgress>(Channel.UNLIMITED)
        val db = FakeMeasurementDb()
        val store = DbSpeedResultStore(db)
        var requestedSub: Int? = null
        var requestedServer: String? = "unset"
        val controller = SpeedTestController(
            scope = this,
            store = store,
            snapshot = { snapshot },
            server = { "" },
            elapsedRealtimeNanos = { 0 },
            ioDispatcher = Dispatchers.Unconfined,
        ) { server, _, sub, _ ->
            requestedSub = sub
            requestedServer = server
            events.receiveAsFlow()
        }
        controller.start()
        yield()
        snapshot = Snapshot(sim = second, sims = listOf(second))
        events.send(SpeedProgress(SpeedPhase.DONE, result = result()))
        yield()
        assertEquals(1, requestedSub)
        assertNull(requestedServer)
        val stored = db.listSpeedTests().single()
        assertEquals("second", stored.simLabel)
        assertEquals(2, stored.subId)
        controller.cancel()
    }

    @Test fun storesServingCellContextAndCoordinatesAtWriteTime() = runBlocking {
        val sim1 = sim(1, "povo")
        val snapshot = Snapshot(
            cells = listOf(servingCell()),
            sim = sim1,
            sims = listOf(sim1),
            location = 35.6812 to 139.7671,
        )
        val events = Channel<SpeedProgress>(Channel.UNLIMITED)
        val db = FakeMeasurementDb()
        val controller = SpeedTestController(
            scope = this,
            store = DbSpeedResultStore(db),
            snapshot = { snapshot },
            server = { "" },
            elapsedRealtimeNanos = { 15_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        ) { _, _, _, _ -> events.receiveAsFlow() }

        controller.start()
        yield()
        events.send(SpeedProgress(SpeedPhase.DONE, result = result(t = 1_767_268_800_000L, subId = 1)))
        yield()

        val saved = db.listSpeedTests().single()
        assertEquals(987654321L, saved.cellId)
        assertEquals(15, saved.sinr)
        assertEquals(35.6812, saved.lat!!, 1e-6)
        assertEquals(139.7671, saved.lon!!, 1e-6)
        controller.cancel()
    }

    @Test fun unknownNetworkDoesNotBorrowTheSelectedSimLabel() = runBlocking {
        val selected = sim(1, "selected")
        val events = Channel<SpeedProgress>(Channel.UNLIMITED)
        val db = FakeMeasurementDb()
        val controller = SpeedTestController(
            scope = this,
            store = DbSpeedResultStore(db),
            snapshot = { Snapshot(sim = selected, sims = listOf(selected)) },
            server = { "" },
            elapsedRealtimeNanos = { 0 },
            ioDispatcher = Dispatchers.Unconfined,
        ) { _, _, _, _ -> events.receiveAsFlow() }
        controller.start()
        yield()
        events.send(SpeedProgress(SpeedPhase.DONE, result = result(subId = null)))
        yield()
        assertNull(db.listSpeedTests().single().simLabel)
        controller.cancel()
    }

    @Test fun aOneOffPlanOverridesTheSavedOneAndTagsProgress() = runBlocking {
        val events = Channel<SpeedProgress>(Channel.UNLIMITED)
        val seen = ArrayList<dev.satotek.cellscope.data.speed.SpeedPlan>()
        val saved = dev.satotek.cellscope.data.speed.SpeedPlan(dev.satotek.cellscope.data.speed.SpeedKind.FULL)
        val oneOff = dev.satotek.cellscope.data.speed.SpeedPlan(dev.satotek.cellscope.data.speed.SpeedKind.LATENCY)
        val controller = SpeedTestController(
            scope = this,
            store = DbSpeedResultStore(FakeMeasurementDb()),
            snapshot = { Snapshot() },
            server = { "" },
            elapsedRealtimeNanos = { 0 },
            ioDispatcher = Dispatchers.Unconfined,
            plan = { saved },
        ) { _, _, _, plan ->
            seen.add(plan)
            events.receiveAsFlow()
        }
        controller.start(oneOff)
        yield()
        events.send(SpeedProgress(SpeedPhase.LATENCY))
        yield()
        assertEquals(dev.satotek.cellscope.data.speed.SpeedKind.LATENCY, controller.speedState.value?.kind)
        controller.cancel()
        controller.start()
        yield()
        assertEquals(listOf(oneOff, saved), seen)
        controller.cancel()
    }

    @Test fun duplicateStartsAreIgnoredAndCancellationAllowsRestart() = runBlocking {
        val events = Channel<SpeedProgress>(Channel.UNLIMITED)
        var starts = 0
        val controller = SpeedTestController(
            scope = this,
            store = DbSpeedResultStore(FakeMeasurementDb()),
            snapshot = { Snapshot() },
            server = { "custom" },
            elapsedRealtimeNanos = { 0 },
            ioDispatcher = Dispatchers.Unconfined,
        ) { server, _, _, _ ->
            assertEquals("custom", server)
            starts++
            events.receiveAsFlow()
        }
        controller.start()
        controller.start()
        yield()
        assertEquals(1, starts)
        events.send(SpeedProgress(SpeedPhase.DOWNLOAD))
        yield()
        assertEquals(SpeedPhase.DOWNLOAD, controller.speedState.value?.phase)
        controller.cancel()
        assertNull(controller.speedState.value)
        controller.start()
        yield()
        assertEquals(2, starts)
        controller.cancel()
    }

    @Test fun dbHistoryRetainsAllResultsAndSupportsDeletionAndReload() = runBlocking {
        val db = FakeMeasurementDb()
        db.insertSpeedTests((50L downTo 1L).map { result(it) })
        val events = Channel<SpeedProgress>(Channel.UNLIMITED)
        val controller = SpeedTestController(
            scope = this,
            store = DbSpeedResultStore(db),
            snapshot = { Snapshot() },
            server = { "" },
            elapsedRealtimeNanos = { 0 },
            ioDispatcher = Dispatchers.Unconfined,
        ) { _, _, _, _ -> events.receiveAsFlow() }

        controller.start()
        yield()
        events.send(SpeedProgress(SpeedPhase.DONE, result = result(51)))
        yield()
        assertEquals(51, db.listSpeedTests().size)
        assertEquals(51L, controller.speedResults.value.first().t)
        assertTrue(db.listSpeedTests().any { it.t == 1L })

        controller.delete(controller.speedResults.value.first())
        yield()
        assertFalse(db.listSpeedTests().any { it.t == 51L })
        assertEquals(db.listSpeedTests(), controller.speedResults.value)

        db.insertSpeedTest(result(99))
        controller.reload()
        assertEquals(99L, controller.speedResults.value.first().t)
        controller.cancel()
    }

    @Test fun csvExportsFromDbWithServingContextAndEscapesSimLabels() = runBlocking {
        val db = FakeMeasurementDb()
        db.insertSpeedTests(
            listOf(
                result(2_000L).copy(simLabel = "SIM, \"two\"", cellId = 555L, sinr = 14, lat = 35.68, lon = 139.76),
                result(1_000L),
            ),
        )
        val controller = SpeedTestController(
            scope = this,
            store = DbSpeedResultStore(db),
            snapshot = { Snapshot() },
            server = { "" },
            elapsedRealtimeNanos = { 0 },
            ioDispatcher = Dispatchers.Unconfined,
        ) { _, _, _, _ -> error("unused") }
        val dir = Files.createTempDirectory("cellscope-csv").toFile()
        try {
            val rows = controller.writeSpeedCsv(dir, TimeZone.getTimeZone("UTC")).readLines()
            assertEquals(3, rows.size)
            assertTrue(rows[0].startsWith("time,dl_mbps,ul_mbps,"))
            assertTrue(rows[0].endsWith(",cell_id,sinr,lat,lon"))
            assertTrue(rows[1].endsWith(",2,,,,,"))
            assertTrue(rows[2].contains(",\"SIM, \"\"two\"\"\",555,14,35.68,139.76"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
