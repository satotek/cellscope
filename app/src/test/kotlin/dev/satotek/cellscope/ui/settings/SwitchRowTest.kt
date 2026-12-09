package dev.satotek.cellscope.ui.settings

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.components.SwitchRow
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The measurement settings page is driven by [dev.satotek.cellscope.MainViewModel], so its Ping
 * switch is covered through the same [SwitchRow] the page builds it from, with plain state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w411dp-h891dp")
class SwitchRowTest {

    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun pingSwitchReportsTogglesAndFollowsTheShownState() {
        val changes = mutableListOf<Boolean>()
        compose.setContent {
            CellScopeTheme {
                var on by remember { mutableStateOf(false) }
                SwitchRow(
                    title = context.getString(R.string.ping),
                    icon = Icons.Outlined.NetworkPing,
                    checked = on,
                    onCheckedChange = {
                        on = it
                        changes += it
                    },
                    subtitle = context.getString(R.string.ping_summary),
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.ping)).assertExists()

        val toggle = compose.onNode(isToggleable())
        toggle.assertIsOff()
        toggle.performClick()
        toggle.assertIsOn()
        assertEquals(listOf(true), changes)

        toggle.performClick()
        toggle.assertIsOff()
        assertEquals(listOf(true, false), changes)
    }
}
