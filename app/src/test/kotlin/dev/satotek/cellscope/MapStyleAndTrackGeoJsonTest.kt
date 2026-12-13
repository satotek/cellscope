package dev.satotek.cellscope

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.google.gson.JsonParser
import dev.satotek.cellscope.data.map.MapPalette
import dev.satotek.cellscope.data.map.MapShareRenderer
import dev.satotek.cellscope.data.map.MapStyle
import dev.satotek.cellscope.data.map.TrackGeoJson
import dev.satotek.cellscope.data.model.CellEvent
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.model.SignalSample
import dev.satotek.cellscope.data.replay.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.geojson.LineString

class MapStyleAndTrackGeoJsonTest {

    @Test fun styleJsonIsValidAndUsesOpenFreeMapInLightDarkAndPureBlack() {
        val lightPalette = MapPalette.from(lightColorScheme())
        val darkScheme = darkColorScheme()
        val darkPalette = MapPalette.from(darkScheme)
        val pureBlackPalette = MapPalette.from(
            darkScheme.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceContainerLowest = Color.Black,
            ),
        )

        assertEquals(0xFF000000.toInt(), pureBlackPalette.background)
        assertNotEquals(lightPalette.background, darkPalette.background)
        assertNotEquals(darkPalette.background, pureBlackPalette.background)

        for ((palette, lang) in listOf(lightPalette to "en", darkPalette to "ja", pureBlackPalette to "fr")) {
            val json = MapStyle.buildJson(palette, lang)
            val root = JsonParser.parseString(json).asJsonObject
            assertEquals(8, root.get("version").asInt)
            val src = root.getAsJsonObject("sources").getAsJsonObject(MapStyle.SOURCE_ID)
            assertEquals("vector", src.get("type").asString)
            assertEquals(MapStyle.TILEJSON_URL, src.get("url").asString)
            assertEquals(MapStyle.GLYPHS_URL, root.get("glyphs").asString)
            val layers = root.getAsJsonArray("layers")
            assertTrue("has basemap layers", layers.size() >= 15)
            val bgLayer = layers[0].asJsonObject
            assertEquals("background", bgLayer.get("id").asString)
            assertEquals(MapStyle.hex(palette.background), bgLayer.getAsJsonObject("paint").get("background-color").asString)
        }
    }

    @Test fun labelExpressionFollowsAppLanguageWithFallback() {
        assertEquals("""["coalesce", ["get", "name:ja"], ["get", "name"]]""", MapStyle.labelExpression("ja"))
        assertEquals("""["coalesce", ["get", "name:en"], ["get", "name"]]""", MapStyle.labelExpression("en"))
        assertEquals("""["coalesce", ["get", "name:en"], ["get", "name"]]""", MapStyle.labelExpression(""))
        assertEquals(
            """["coalesce", ["get", "name:de"], ["get", "name:en"], ["get", "name"]]""",
            MapStyle.labelExpression("de-DE".substringBefore('-')),
        )
    }

    @Test fun trackGeoJsonCoalescesSameRsrpSplitsChangesAndHonoursGaps() {
        val pts = listOf(
            TrackPoint(0L, 35.680, 139.760, -85),
            TrackPoint(1_000L, 35.681, 139.761, -85),
            TrackPoint(2_000L, 35.682, 139.762, -85),
            TrackPoint(3_000L, 35.683, 139.763, -100),
            // Gap > 60s leaves a break rather than a straight line across the map.
            TrackPoint(70_000L, 35.690, 139.770, null),
            TrackPoint(71_000L, 35.691, 139.771, null),
        )
        val fc = TrackGeoJson.trackLines(pts)
        val features = fc.features().orEmpty()
        assertEquals(3, features.size)

        // First run: 3 points (0 -> 1 -> 2) with rsrp -85.
        assertEquals(-85, features[0].getNumberProperty(TrackGeoJson.PROP_RSRP).toInt())
        assertEquals(3, (features[0].geometry() as LineString).coordinates().size)

        // Second run: 2 points (2 -> 3) with rsrp -100.
        assertEquals(-100, features[1].getNumberProperty(TrackGeoJson.PROP_RSRP).toInt())
        assertEquals(2, (features[1].geometry() as LineString).coordinates().size)

        // Third run after gap: 2 points (4 -> 5) with no rsrp property.
        assertFalse(features[2].hasProperty(TrackGeoJson.PROP_RSRP))
        assertEquals(2, (features[2].geometry() as LineString).coordinates().size)
    }

    @Test fun aPositionJumpFasterThanATrainBreaksTheTrack() {
        val pts = listOf(
            // Held at home while GPS was paused, then the first fresh fix 20 km away a second later.
            TrackPoint(0L, 35.6944, 139.7651, -85),
            TrackPoint(1_000L, 35.6944, 139.7651, -85),
            TrackPoint(2_000L, 35.5164, 139.6928, -85),
            TrackPoint(3_000L, 35.5165, 139.6929, -85),
        )
        val lines = TrackGeoJson.trackLines(pts).features().orEmpty()
        assertEquals(2, lines.size)
        lines.forEach { assertEquals(2, (it.geometry() as LineString).coordinates().size) }

        // An express covering 2 km in a minute is real movement and stays joined.
        assertFalse(TrackGeoJson.breaksBetween(TrackPoint(0L, 35.60, 139.70, null), TrackPoint(60_000L, 35.618, 139.70, null)))
    }

    @Test fun eventPointsDeduplicateNearestTrackPoint() {
        val pts = listOf(
            TrackPoint(1000L, 35.680, 139.760, -85),
            TrackPoint(2000L, 35.681, 139.761, -90),
            TrackPoint(3000L, 35.682, 139.762, -110),
        )
        val a = SignalSample(1000L, Rat.LTE, "B1", 10, -85, -10, 12)
        val b = SignalSample(2000L, Rat.NR, "n77", 20, -90, -11, 15)
        val events = listOf(
            CellEvent(1100L, a, b),
            CellEvent(1200L, b, a),
            CellEvent(2900L, a, b),
        )
        val fc = TrackGeoJson.eventPoints(pts, events)
        assertEquals(2, fc.features().orEmpty().size)
    }

    @Test fun headingArrowRequiresMovingSpeedAndValidBearing() {
        assertFalse(TrackGeoJson.shouldShowHeadingArrow(null, true, 90f))
        assertFalse(TrackGeoJson.shouldShowHeadingArrow(0.5f, true, 90f))
        assertFalse(TrackGeoJson.shouldShowHeadingArrow(1.0f, true, 90f))
        assertFalse(TrackGeoJson.shouldShowHeadingArrow(2.5f, false, 90f))
        assertFalse(TrackGeoJson.shouldShowHeadingArrow(2.5f, true, null))
        assertFalse(TrackGeoJson.shouldShowHeadingArrow(2.5f, true, Float.NaN))
        assertTrue(TrackGeoJson.shouldShowHeadingArrow(1.1f, true, 180f))

        val pt = TrackPoint(1000L, 35.68, 139.76, -85)
        val headingFc = TrackGeoJson.headingPoint(pt, 245.5f)
        val features = headingFc.features().orEmpty()
        assertEquals(1, features.size)
        assertEquals(245.5, features[0].getNumberProperty(TrackGeoJson.PROP_BEARING).toDouble(), 1e-6)
        assertTrue(TrackGeoJson.headingPoint(null, 90f).features().orEmpty().isEmpty())
    }

    @Test fun okHttp5RetainsHttpUrlParseRequiredByMapLibreHttpRequestImpl() {
        val method = okhttp3.HttpUrl::class.java.getMethod("parse", String::class.java)
        assertNotNull(method)
        assertNotNull(method.invoke(null, MapStyle.TILEJSON_URL))
    }

    @Test fun mapShareRendererFormatsFileNameSubtitleAndWrapsLegendRows() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        // 2026-12-08 06:30:45 UTC
        val ts = 1796711445000L
        assertEquals("cellscope-map-20261208-063045.png", MapShareRenderer.fileName(ts, utc))
        assertEquals("2026-12-08 06:30", MapShareRenderer.formatTimestamp(ts, utc))
        assertEquals("Today · 2026-12-08 06:30", MapShareRenderer.formatSubtitle("Today", "2026-12-08 06:30"))
        assertEquals("Today", MapShareRenderer.formatSubtitle("Today", ""))

        val rows = MapShareRenderer.wrapTokenWidths(listOf(40f, 50f, 60f, 55f, 30f), maxWidth = 110f, gap = 10f)
        assertEquals(listOf(listOf(0, 1), listOf(2), listOf(3, 4)), rows)
    }
}
