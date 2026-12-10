package dev.satotek.cellscope.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import dev.satotek.cellscope.data.model.HistoryWindow
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.model.PrivilegeLevel
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSummary
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteLocationEstimate
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.data.visits.VisitedCell
import dev.satotek.cellscope.ui.theme.Appearance
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import dev.satotek.cellscope.ui.theme.Palette
import java.util.Locale
import java.util.TimeZone

@Preview(
    name = "dark",
    widthDp = 412,
    heightDp = 915,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Preview(
    name = "light",
    widthDp = 412,
    heightDp = 915,
    uiMode = Configuration.UI_MODE_NIGHT_NO,
    showBackground = true,
)
annotation class DarkLightPhonePreviews

@Preview(
    name = "dark",
    widthDp = 412,
    heightDp = 1240,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Preview(
    name = "light",
    widthDp = 412,
    heightDp = 1240,
    uiMode = Configuration.UI_MODE_NIGHT_NO,
    showBackground = true,
)
annotation class DarkLightTallPreviews

/** Deterministic test fixtures derived from [PreviewData] so debug previews and tests stay in sync. */
object ScreenshotFixtures {
    // Pin timezone and locale so SimpleDateFormat / String.format produce identical images on any host.
    private val pinClockAndLocale: Unit = run {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    /** Fixed wall-clock time 2 s after the last fake sample so "Updated 2s ago" never drifts. */
    val nowMillis: Long = PreviewData.snapshot.lastUpdate + 2_000L

    /** Handover timestamp from [PreviewData.historyWindow] (08:03:00 UTC), used for cursor previews. */
    val cursorTimestamp: Long = PreviewData.history[180].t

    val outOfServiceSnapshot: Snapshot = Snapshot(
        cells = emptyList(),
        network = NetworkState(
            serviceState = "OUT_OF_SERVICE",
            operatorName = "KDDI",
            simOperator = "povo",
            plmn = "44054",
            dataState = "DISCONNECTED",
        ),
        privilege = PrivilegeLevel.ROOT,
        permissionsGranted = true,
        lastUpdate = PreviewData.snapshot.lastUpdate,
        updateCount = 12,
    )

    val noDataSnapshot: Snapshot = Snapshot(
        permissionsGranted = true,
    )

    val servingVisitedCell: VisitedCell = PreviewData.cells.first().let { c ->
        VisitedCell(
            key = "440-54:LTE:${c.cellId}",
            plmn = "440-54",
            rat = "LTE",
            cellId = c.cellId!!,
            band = c.bandLabel,
            pci = c.pci,
            arfcn = c.arfcn,
            firstSeen = PreviewData.history.first().t - 86_400_000L,
            lastSeen = PreviewData.snapshot.lastUpdate,
            bestRsrp = -82,
            visits = 14,
            simLabels = setOf("povo"),
            gnbOrEnb = c.gnbOrEnb,
            sectorId = c.sectorId,
        )
    }

    val servingSiteSummary: SiteSummary = PreviewData.cells.first().let { c ->
        SiteSummary(
            key = "440-54:LTE:${c.gnbOrEnb}",
            plmn = "440-54",
            rat = "LTE",
            siteId = c.gnbOrEnb!!,
            label = "eNB ${c.gnbOrEnb}",
            bands = listOf("B1", "B3"),
            pcis = listOf(163, 179),
            cellIds = listOf(c.cellId!!),
            simLabels = setOf("povo"),
            bestRsrp = -82,
            firstSeen = servingVisitedCell.firstSeen,
            lastSeen = servingVisitedCell.lastSeen,
            site = null,
            estimate = SiteLocationEstimate(
                lat = 35.6812,
                lon = 139.7671,
                confidenceRadiusM = 120.0,
                method = EstimationMethod.TA_MULTILATERATION,
                observationCount = 24,
                taSampleCount = 6,
            ),
        )
    }

    /** Two SIMs with the second one scanned on standby, for the card that shows the other line. */
    val dualSimSnapshot: Snapshot = run {
        val povo = SimInfo(1, 0, 0, "povo", isEmbedded = false, isDds = true, isDefaultVoice = true)
        val iij = SimInfo(5, 1, 0, "IIJ", isEmbedded = true, isDds = false, isDefaultVoice = false)
        val camped = PreviewData.cells[2].copy(registered = true, isPrimary = true, pci = 25, bands = listOf(19), arfcn = 6000, ta = 4, rsrp = -106, timestampNanos = 1)
        PreviewData.snapshot.copy(
            sims = listOf(povo, iij),
            sim = povo,
            simSummaries = mapOf(
                5 to SimSummary(5, "IIJ", "LTE", "NONE", "IN_SERVICE", "NONE", rsrp = -106, rsrq = -9, sinr = 5, cell = camped, neighbours = listOf(PreviewData.cells[3])),
            ),
        )
    }

    val emptyHistory: HistoryWindow = HistoryWindow.EMPTY

    fun ensureDeterministicLocale() {
        pinClockAndLocale
    }
}

/** Wraps a screen in the app's [CellScopeTheme]: pure black in dark, dynamic in light unless [seed] picks an accent. */
@Composable
fun ScreenshotFrame(seed: Int = 0, content: @Composable () -> Unit) {
    ScreenshotFixtures.ensureDeterministicLocale()
    CellScopeTheme(Appearance(seed = seed)) {
        Box(Modifier.fillMaxSize().background(Palette.bg)) {
            content()
        }
    }
}
