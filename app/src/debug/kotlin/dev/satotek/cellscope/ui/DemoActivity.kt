package dev.satotek.cellscope.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSummary
import dev.satotek.cellscope.ui.cells.CellsScreen
import dev.satotek.cellscope.ui.overview.OverviewScreen
import dev.satotek.cellscope.ui.signal.DEFAULT_STACKED_PANELS
import dev.satotek.cellscope.ui.signal.SignalScreen
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import dev.satotek.cellscope.ui.theme.Palette

/**
 * Shows the home screen over [PreviewData] on a real device, for states the test phones cannot
 * produce on demand. `adb shell am start -n <pkg>/dev.satotek.cellscope.ui.DemoActivity --ez dual true`
 * (`--es screen cells` or `signal` for those tabs).
 */
class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val dual = intent.getBooleanExtra("dual", false)
        val screen = intent.getStringExtra("screen")
        val base = PreviewData.snapshot
        val snapshot = if (!dual) {
            base
        } else {
            val povo = SimInfo(1, 0, 0, "povo", isEmbedded = false, isDds = true, isDefaultVoice = true)
            val iij = SimInfo(2, 1, 0, "IIJmio", isEmbedded = true, isDds = false, isDefaultVoice = false)
            base.copy(
                sim = povo,
                sims = listOf(povo, iij),
                simSummaries = mapOf(
                    1 to SimSummary(1, "KDDI", "LTE", "NR_ADVANCED", "IN_SERVICE", "CONNECTED", -89, -11, 7, -108, -13, 1),
                    2 to SimSummary(2, "docomo", "LTE", "NONE", "IN_SERVICE", "NONE", -97, -12, 4),
                ),
            )
        }
        setContent {
            CellScopeTheme {
                Box(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding()) {
                    when (screen) {
                        "cells" -> CellsScreen(snapshot, PreviewData.historyWindow)

                        "signal" -> {
                            var panels by remember { mutableStateOf(DEFAULT_STACKED_PANELS) }
                            SignalScreen(snapshot, PreviewData.historyWindow, panels, { panels = it })
                        }

                        else -> OverviewScreen(snapshot, PreviewData.historyWindow)
                    }
                }
            }
        }
    }
}
