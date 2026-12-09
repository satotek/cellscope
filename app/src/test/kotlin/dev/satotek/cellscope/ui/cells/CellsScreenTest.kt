package dev.satotek.cellscope.ui.cells

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.PreviewData
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A cell row is a shortcut to that cell's identity; the list itself only shows band and PCI. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w411dp-h891dp")
class CellsScreenTest {

    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun tappingCellRowOpensSheetWithThatCellsIdentity() {
        compose.setContent {
            CellScopeTheme {
                CellsScreen(PreviewData.snapshot, PreviewData.historyWindow)
            }
        }
        compose.waitForIdle()

        // The serving cell in PreviewData is LTE B3 / PCI 179; the sheet lists its PLMN and IDs.
        compose.onNodeWithText("PCI 179").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.cell_sheet_min_avg_max)).assertExists()
        // Once behind the row and once in the sheet's header, with the full identity below it.
        compose.onAllNodesWithText("PCI 179").assertCountEquals(2)
        compose.onNodeWithText("440-54 KDDI").assertExists()
        compose.onNodeWithText("ECI").assertExists()
    }
}
