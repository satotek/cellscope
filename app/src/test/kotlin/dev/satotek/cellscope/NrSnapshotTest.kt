package dev.satotek.cellscope

import dev.satotek.cellscope.data.model.CarrierComponent
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.RootState
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.model.withNrConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NrSnapshotTest {

    private fun cell(
        rat: Rat = Rat.NR,
        registered: Boolean = false,
        primary: Boolean = false,
        secondary: Boolean = false,
        timestampNanos: Long = 0L,
    ) = CellEntry(
        rat = rat, registered = registered, isPrimary = primary, isSecondary = secondary,
        mcc = "440", mnc = "54", operator = "test",
        cellId = null, gnbOrEnb = null, sectorId = null,
        pci = 10, tac = null, arfcn = null, bands = emptyList(), bandwidthKhz = null,
        dlMhz = null, ulMhz = null,
        rssi = null, rsrp = null, rsrq = null, sinr = null, cqi = null, ta = null,
        csiRsrp = null, csiRsrq = null, csiSinr = null,
        level = 0, asuLevel = null, timestampNanos = timestampNanos,
    )

    private fun carrier(status: String = "PrimaryServing", rat: Rat = Rat.NR) = CarrierComponent(
        status = status, rat = rat,
        band = null, dlArfcn = null, ulArfcn = null,
        dlKhz = null, ulKhz = null, dlFreqKhz = null, ulFreqKhz = null,
        pci = 10, frequencyRange = null, contextIds = emptyList(),
    )

    @Test fun dataRatNrIsSa() {
        val snapshot = Snapshot(network = NetworkState(dataNetworkType = "NR", nrAnchorPci = 77))
        val result = snapshot.withNrConnection(now = 100_000_000_000L)
        assertEquals("SA", result.network.nrState)
        assertEquals("data_rat", result.network.nrStateSource)
        assertEquals(77, result.network.nrAnchorPci)
    }

    @Test fun saStillRequiresService() {
        val snapshot = Snapshot(
            network = NetworkState(dataNetworkType = "NR", serviceState = "OUT_OF_SERVICE", nrAnchorPci = 77),
        )
        val result = snapshot.withNrConnection(now = 100_000_000_000L)
        assertEquals("NONE", result.network.nrState)
        assertEquals("availability", result.network.nrStateSource)
        assertNull(result.network.nrAnchorPci)
    }

    @Test fun freshRegisteredNrCellProvesNsaConnection() {
        val snapshot = Snapshot(
            cells = listOf(cell(registered = true, timestampNanos = 80_000_000_000L)),
            network = NetworkState(dataNetworkType = "LTE", nrAnchorPci = 77),
        )
        val result = snapshot.withNrConnection(now = 100_000_000_000L)
        assertEquals("CONNECTED", result.network.nrState)
        assertEquals("cell_info", result.network.nrStateSource)
        assertEquals(77, result.network.nrAnchorPci)
    }

    @Test fun primaryAndSecondaryNrCellsBothCount() {
        for (primary in listOf(true to false, false to true)) {
            val snapshot = Snapshot(
                cells = listOf(cell(primary = primary.first, secondary = primary.second, timestampNanos = 90_000_000_000L)),
                network = NetworkState(dataNetworkType = "LTE"),
            )
            assertEquals("CONNECTED", snapshot.withNrConnection(now = 100_000_000_000L).network.nrState)
        }
    }

    @Test fun nrCellOlderThanThirtySecondsDoesNotCount() {
        val stale = Snapshot(
            cells = listOf(cell(registered = true, timestampNanos = 70_000_000_000L)),
            network = NetworkState(dataNetworkType = "LTE"),
        )
        assertEquals("UNKNOWN", stale.withNrConnection(now = 100_000_000_000L).network.nrState)

        // Future timestamps are equally untrustworthy, and a zero timestamp means "never measured".
        val future = Snapshot(cells = listOf(cell(registered = true, timestampNanos = 100_000_000_001L)))
        assertEquals("UNKNOWN", future.withNrConnection(now = 100_000_000_000L).network.nrState)
        val never = Snapshot(cells = listOf(cell(registered = true, timestampNanos = 0L)))
        assertEquals("UNKNOWN", never.withNrConnection(now = 1L).network.nrState)
    }

    @Test fun onlyServingOrRegisteredNrCellsAreEvidence() {
        val neighbour = Snapshot(cells = listOf(cell(registered = false, timestampNanos = 99_000_000_000L)))
        assertEquals("UNKNOWN", neighbour.withNrConnection(now = 100_000_000_000L).network.nrState)

        val lteServing = Snapshot(
            cells = listOf(cell(rat = Rat.LTE, registered = true, timestampNanos = 99_000_000_000L)),
            network = NetworkState(dataNetworkType = "LTE"),
        )
        assertEquals("UNKNOWN", lteServing.withNrConnection(now = 100_000_000_000L).network.nrState)
    }

    @Test fun callbackPhysicalChannelIsAlwaysCurrent() {
        val snapshot = Snapshot(
            network = NetworkState(dataNetworkType = "LTE"),
            root = RootState(
                physicalChannels = listOf(carrier("PrimaryServing")),
                physicalChannelsSource = "callback",
                physicalChannelsReadAt = 0L,
            ),
        )
        val result = snapshot.withNrConnection(now = 100_000_000_000L)
        assertEquals("CONNECTED", result.network.nrState)
        assertEquals("physical_channel", result.network.nrStateSource)
    }

    @Test fun rootPhysicalChannelReadsExpireAfterThirtySeconds() {
        fun snapshot(readAt: Long) = Snapshot(
            network = NetworkState(dataNetworkType = "LTE"),
            root = RootState(
                physicalChannels = listOf(carrier("SecondaryServing")),
                physicalChannelsSource = "root",
                physicalChannelsReadAt = readAt,
            ),
        )
        assertEquals("CONNECTED", snapshot(70_001L).withNrConnection(now = 100_000_000_000L).network.nrState)
        assertEquals("UNKNOWN", snapshot(70_000L).withNrConnection(now = 100_000_000_000L).network.nrState)
        assertEquals("UNKNOWN", snapshot(100_001L).withNrConnection(now = 100_000_000_000L).network.nrState)
    }

    @Test fun physicalChannelsFromAnotherSourceAreNotTrustedAsLive() {
        val snapshot = Snapshot(
            network = NetworkState(dataNetworkType = "LTE"),
            root = RootState(
                physicalChannels = listOf(carrier("PrimaryServing")),
                physicalChannelsSource = "dumpsys",
                physicalChannelsReadAt = 99_999L,
            ),
        )
        assertEquals("UNKNOWN", snapshot.withNrConnection(now = 100_000_000_000L).network.nrState)
    }

    @Test fun restrictedNrIsReportedWithoutServingEvidence() {
        val snapshot = Snapshot(network = NetworkState(dataNetworkType = "LTE", isDcNrRestricted = true))
        val result = snapshot.withNrConnection(now = 100_000_000_000L)
        assertEquals("RESTRICTED", result.network.nrState)
        assertEquals("availability", result.network.nrStateSource)
    }

    @Test fun advertisedNsaIsAvailabilityNotConnection() {
        val snapshot = Snapshot(network = NetworkState(dataNetworkType = "LTE", overrideNetworkType = "NR_NSA", nrAnchorPci = 77))
        val result = snapshot.withNrConnection(now = 100_000_000_000L)
        assertEquals("NR_AVAIL", result.network.nrState)
        assertEquals("availability", result.network.nrStateSource)
        assertNull(result.network.nrAnchorPci)
    }

    @Test fun explicitlyUnavailableNrIsNone() {
        val snapshot = Snapshot(
            network = NetworkState(dataNetworkType = "LTE", isNrAvailable = false, isEnDcAvailable = false),
        )
        assertEquals("NONE", snapshot.withNrConnection(now = 100_000_000_000L).network.nrState)
    }

    @Test fun noEvidenceRemainsUnknown() {
        val result = Snapshot(network = NetworkState(dataNetworkType = "LTE"))
            .withNrConnection(now = 100_000_000_000L)
        assertEquals("UNKNOWN", result.network.nrState)
        assertEquals("unknown", result.network.nrStateSource)
    }

    @Test fun everyOutOfServiceStateSuppressesNr() {
        for (state in listOf("OUT_OF_SERVICE", "POWER_OFF", "EMERGENCY_ONLY")) {
            val snapshot = Snapshot(network = NetworkState(dataNetworkType = "NR", overrideNetworkType = "NR_NSA", serviceState = state))
            assertEquals("state=$state", "NONE", snapshot.withNrConnection(now = 100_000_000_000L).network.nrState)
        }
    }
}
