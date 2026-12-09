package dev.satotek.cellscope

import android.content.Context
import dev.satotek.cellscope.data.update.ReleaseInfo
import dev.satotek.cellscope.data.update.Releases
import dev.satotek.cellscope.data.update.UpdateRepository
import dev.satotek.cellscope.data.update.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ReleasesParseTest {

    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun clearCachedUpdate() {
        app.getSharedPreferences("update", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun parsePicksTheAssetNamedAfterTheReleaseTag() {
        val info = Releases.parse(
            """
            {
              "tag_name": "v1.2.3",
              "html_url": "https://github.com/satotek/cellscope/releases/tag/v1.2.3",
              "assets": [
                {"name": "cellscope-v1.2.2.apk", "browser_download_url": "https://example/v1.2.2.apk"},
                {"name": "cellscope-v1.2.3.apk", "browser_download_url": "https://example/v1.2.3.apk"},
                {"name": "notes.txt", "browser_download_url": "https://example/notes.txt"}
              ],
              "body": "## Changes\n- fix a thing (abc1234)"
            }
            """.trimIndent(),
        )
        assertEquals(
            ReleaseInfo(
                "v1.2.3",
                "https://github.com/satotek/cellscope/releases/tag/v1.2.3",
                "https://example/v1.2.3.apk",
                "## Changes\n- fix a thing (abc1234)",
            ),
            info,
        )
    }

    @Test fun parseWithoutAMatchingAssetOrBodyLeavesThoseFieldsNull() {
        val info = Releases.parse(
            """
            {"tag_name":"v2.0.0","html_url":"https://example/tag","assets":[{"name":"other.apk","browser_download_url":"https://example/other.apk"}],"body":"   "}
            """.trimIndent(),
        )
        assertEquals("v2.0.0", info.version)
        assertNull(info.apkUrl)
        assertNull(info.notes)

        val noAssets = Releases.parse("""{"tag_name":"v2.0.0","html_url":"https://example/tag"}""")
        assertNull(noAssets.apkUrl)
        assertNull(noAssets.notes)
    }

    @Test fun cachedStateIsUnknownUntilBothVersionAndUrlAreKnown() {
        assertEquals(UpdateState.Unknown, UpdateRepository(app, now = { 0L }).state.value)

        val prefs = app.getSharedPreferences("update", Context.MODE_PRIVATE)
        prefs.edit().putString("latest_version", "999.0.0").commit()
        assertEquals(UpdateState.Unknown, UpdateRepository(app, now = { 0L }).state.value)
    }

    @Test fun cachedNewerReleaseIsAvailableAndOlderOneIsUpToDate() {
        val prefs = app.getSharedPreferences("update", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("latest_version", "999.0.0")
            .putString("latest_url", "https://example/tag")
            .putString("latest_apk", "https://example/app.apk")
            .putString("latest_notes", "- note")
            .putLong("checked_at", 123L)
            .commit()
        assertEquals(
            UpdateState.Available(
                ReleaseInfo("999.0.0", "https://example/tag", "https://example/app.apk", "- note"),
                123L,
            ),
            UpdateRepository(app, now = { 0L }).state.value,
        )

        prefs.edit().putString("latest_version", "0.0.0").commit()
        assertEquals(
            UpdateState.UpToDate(
                ReleaseInfo("0.0.0", "https://example/tag", "https://example/app.apk", "- note"),
                123L,
            ),
            UpdateRepository(app, now = { 0L }).state.value,
        )
    }

    @Test fun checkIsDueAfterADayWithoutAskingAgain() {
        val day = 24 * 60 * 60_000L
        assertFalse(UpdateRepository(app, now = { day - 1 }).isDue())
        assertTrue(UpdateRepository(app, now = { day }).isDue())

        app.getSharedPreferences("update", Context.MODE_PRIVATE).edit()
            .putLong("checked_at", 1_000L).commit()
        assertFalse(UpdateRepository(app, now = { 1_000L + day - 1 }).isDue())
        assertTrue(UpdateRepository(app, now = { 1_000L + day }).isDue())
    }
}
