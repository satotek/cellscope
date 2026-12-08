package dev.satotek.cellscope.data.map

import android.app.LocaleManager
import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.util.Locale

/**
 * Colours for the in-app MapLibre vector style, stored as plain ARGB integers so style generation
 * stays decoupled from Compose runtime and works both on-screen and offscreen (MapSnapshotter).
 */
data class MapPalette(
    val background: Int,
    val landuse: Int,
    val park: Int,
    val water: Int,
    val building: Int,
    val buildingOutline: Int,
    val roadPath: Int,
    val roadMinor: Int,
    val roadMinorCasing: Int,
    val roadMajor: Int,
    val roadMajorCasing: Int,
    val roadMotorway: Int,
    val roadMotorwayCasing: Int,
    val rail: Int,
    val boundary: Int,
    val labelPrimary: Int,
    val labelSecondary: Int,
    val labelWater: Int,
    val labelHalo: Int,
) {
    companion object {
        /**
         * Derives every basemap colour from Material 3's active [ColorScheme], covering light,
         * dark, and pure-black OLED modes. Basemap roads stay neutral/tonal so the green/amber/red
         * RSRP drive track remains clearly legible on top.
         */
        fun from(scheme: ColorScheme): MapPalette {
            val isDark = scheme.background.luminance() < 0.5f
            val isPureBlack = isDark && scheme.background == Color.Black

            val bg = when {
                isPureBlack -> Color.Black
                isDark -> scheme.surfaceContainerLowest
                else -> scheme.surfaceContainerLow
            }
            val landuse = when {
                isPureBlack -> lerp(Color.Black, scheme.surfaceContainerLow, 0.40f)
                isDark -> lerp(bg, scheme.surfaceContainerLow, 0.50f)
                else -> lerp(bg, scheme.surfaceContainer, 0.55f)
            }
            val park = when {
                isPureBlack -> lerp(Color.Black, scheme.tertiaryContainer, 0.18f)
                isDark -> lerp(bg, scheme.tertiaryContainer, 0.24f)
                else -> lerp(bg, scheme.tertiaryContainer, 0.36f)
            }
            val water = when {
                isPureBlack -> lerp(Color.Black, scheme.primaryContainer, 0.34f)
                isDark -> lerp(bg, scheme.primaryContainer, 0.45f)
                else -> lerp(bg, scheme.primaryContainer, 0.52f)
            }
            val building = when {
                isPureBlack -> lerp(Color.Black, scheme.surfaceContainer, 0.60f)
                isDark -> lerp(bg, scheme.surfaceContainer, 0.72f)
                else -> lerp(bg, scheme.surfaceContainerHigh, 0.85f)
            }
            val buildingOutline = when {
                isPureBlack -> lerp(Color.Black, scheme.outlineVariant, 0.50f)
                isDark -> lerp(bg, scheme.outlineVariant, 0.55f)
                else -> lerp(bg, scheme.outlineVariant, 0.60f)
            }
            // Dark roads are tuned against outlineVariant/outline rather than the surface ramp: the
            // surface tones sit within a few percent of the ground, so streets vanished on black.
            // They stay greyer than the saturated drive track, which is what has to stand out.
            val roadPath = when {
                isPureBlack -> lerp(Color.Black, scheme.outlineVariant, 0.60f)
                isDark -> lerp(bg, scheme.outlineVariant, 0.65f)
                else -> lerp(bg, scheme.outlineVariant, 0.55f)
            }
            val roadMinor = when {
                isPureBlack -> lerp(Color.Black, scheme.outlineVariant, 0.85f)
                isDark -> lerp(bg, scheme.outlineVariant, 0.90f)
                else -> scheme.surface
            }
            val roadMinorCasing = when {
                isPureBlack -> Color.Black
                isDark -> bg
                else -> lerp(bg, scheme.outlineVariant, 0.70f)
            }
            val roadMajor = when {
                isDark -> lerp(scheme.outlineVariant, scheme.outline, 0.30f)
                else -> scheme.surface
            }
            val roadMajorCasing = when {
                isPureBlack -> Color.Black
                isDark -> scheme.surfaceContainerLowest
                else -> lerp(scheme.outlineVariant, scheme.outline, 0.40f)
            }
            val roadMotorway = when {
                isDark -> lerp(lerp(scheme.outlineVariant, scheme.outline, 0.30f), scheme.primaryContainer, 0.45f)
                else -> lerp(scheme.surface, scheme.primaryContainer, 0.60f)
            }
            val roadMotorwayCasing = when {
                isPureBlack -> Color.Black
                isDark -> scheme.surfaceContainerLowest
                else -> lerp(scheme.outline, scheme.primary, 0.25f)
            }
            val rail = when {
                isPureBlack -> lerp(scheme.surfaceContainerHigh, scheme.outline, 0.45f)
                isDark -> lerp(scheme.surfaceContainerHighest, scheme.outline, 0.45f)
                else -> lerp(scheme.outlineVariant, scheme.outline, 0.55f)
            }
            val boundary = lerp(bg, scheme.outlineVariant, if (isPureBlack) 0.70f else 0.85f)
            val labelPrimary = lerp(scheme.onSurface, scheme.onSurfaceVariant, 0.12f)
            val labelSecondary = scheme.onSurfaceVariant
            val labelWater = lerp(scheme.onPrimaryContainer, scheme.onSurfaceVariant, 0.45f)

            return MapPalette(
                background = bg.toArgb(),
                landuse = landuse.toArgb(),
                park = park.toArgb(),
                water = water.toArgb(),
                building = building.toArgb(),
                buildingOutline = buildingOutline.toArgb(),
                roadPath = roadPath.toArgb(),
                roadMinor = roadMinor.toArgb(),
                roadMinorCasing = roadMinorCasing.toArgb(),
                roadMajor = roadMajor.toArgb(),
                roadMajorCasing = roadMajorCasing.toArgb(),
                roadMotorway = roadMotorway.toArgb(),
                roadMotorwayCasing = roadMotorwayCasing.toArgb(),
                rail = rail.toArgb(),
                boundary = boundary.toArgb(),
                labelPrimary = labelPrimary.toArgb(),
                labelSecondary = labelSecondary.toArgb(),
                labelWater = labelWater.toArgb(),
                labelHalo = bg.toArgb(),
            )
        }

        /** Resolves the app's active language code (respecting per-app LocaleManager override). */
        fun appLanguage(context: Context): String {
            val perApp = runCatching {
                context.getSystemService(LocaleManager::class.java)?.applicationLocales
            }.getOrNull()
            val locale = if (perApp != null && !perApp.isEmpty) {
                perApp[0]
            } else {
                context.resources.configuration.locales.let { list ->
                    if (list.isEmpty) Locale.getDefault() else list[0]
                }
            }
            return locale?.language?.lowercase(Locale.ROOT).orEmpty().ifEmpty { "en" }
        }
    }
}

/**
 * Generates an in-app MapLibre Style Spec v8 document backed by OpenFreeMap's OpenMapTiles vector
 * tiles (no API key required). Generating the style locally lets the basemap follow Material You
 * light/dark/pure-black themes immediately and renders labels in the active app language.
 */
object MapStyle {
    const val SOURCE_ID = "openmaptiles"
    const val TILEJSON_URL = "https://tiles.openfreemap.org/planet"
    const val GLYPHS_URL = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"

    fun buildJson(palette: MapPalette, language: String): String {
        val nameExpr = labelExpression(language)
        val bg = hex(palette.background)
        val landuse = hex(palette.landuse)
        val park = hex(palette.park)
        val water = hex(palette.water)
        val building = hex(palette.building)
        val buildingOutline = hex(palette.buildingOutline)
        val roadPath = hex(palette.roadPath)
        val roadMinor = hex(palette.roadMinor)
        val roadMinorCasing = hex(palette.roadMinorCasing)
        val roadMajor = hex(palette.roadMajor)
        val roadMajorCasing = hex(palette.roadMajorCasing)
        val roadMotorway = hex(palette.roadMotorway)
        val roadMotorwayCasing = hex(palette.roadMotorwayCasing)
        val rail = hex(palette.rail)
        val boundary = hex(palette.boundary)
        val labelPrimary = hex(palette.labelPrimary)
        val labelSecondary = hex(palette.labelSecondary)
        val labelWater = hex(palette.labelWater)
        val labelHalo = hex(palette.labelHalo)

        return """
        {
          "version": 8,
          "name": "CellScope",
          "sources": {
            "$SOURCE_ID": {
              "type": "vector",
              "url": "$TILEJSON_URL"
            }
          },
          "glyphs": "$GLYPHS_URL",
          "layers": [
            {
              "id": "background",
              "type": "background",
              "paint": {
                "background-color": "$bg"
              }
            },
            {
              "id": "landuse-residential",
              "type": "fill",
              "source": "$SOURCE_ID",
              "source-layer": "landuse",
              "maxzoom": 15,
              "filter": ["all", ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], true, false], ["==", ["get", "class"], "residential"]],
              "paint": {
                "fill-color": "$landuse"
              }
            },
            {
              "id": "park",
              "type": "fill",
              "source": "$SOURCE_ID",
              "source-layer": "park",
              "filter": ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], true, false],
              "paint": {
                "fill-color": "$park"
              }
            },
            {
              "id": "landcover-green",
              "type": "fill",
              "source": "$SOURCE_ID",
              "source-layer": "landcover",
              "minzoom": 10,
              "filter": ["all", ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], true, false], ["match", ["get", "class"], ["wood", "grass"], true, false]],
              "paint": {
                "fill-color": "$park",
                "fill-opacity": 0.65
              }
            },
            {
              "id": "water",
              "type": "fill",
              "source": "$SOURCE_ID",
              "source-layer": "water",
              "filter": ["all", ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], true, false], ["!=", ["get", "brunnel"], "tunnel"]],
              "paint": {
                "fill-color": "$water"
              }
            },
            {
              "id": "waterway",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "waterway",
              "filter": ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$water",
                "line-width": ["interpolate", ["exponential", 1.3], ["zoom"], 6, 0.5, 14, 2.5, 18, 6]
              }
            },
            {
              "id": "aeroway-area",
              "type": "fill",
              "source": "$SOURCE_ID",
              "source-layer": "aeroway",
              "minzoom": 10,
              "filter": ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], true, false],
              "paint": {
                "fill-color": "$landuse"
              }
            },
            {
              "id": "aeroway-runway",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "aeroway",
              "minzoom": 11,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["runway", "taxiway"], true, false]],
              "paint": {
                "line-color": "$roadMajor",
                "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 11, 1.5, 16, 12]
              }
            },
            {
              "id": "building",
              "type": "fill",
              "source": "$SOURCE_ID",
              "source-layer": "building",
              "minzoom": 13,
              "paint": {
                "fill-color": "$building",
                "fill-outline-color": "$buildingOutline",
                "fill-opacity": ["interpolate", ["linear"], ["zoom"], 13, 0.35, 15, 0.9]
              }
            },
            {
              "id": "road-path",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 14,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["path", "track", "service"], true, false]],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$roadPath",
                "line-width": ["interpolate", ["exponential", 1.4], ["zoom"], 14, 0.6, 18, 3]
              }
            },
            {
              "id": "road-minor-casing",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 13,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["minor", "street", "street_limited"], true, false]],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$roadMinorCasing",
                "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 13, 2, 18, 12]
              }
            },
            {
              "id": "road-minor",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 11,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["minor", "street", "street_limited"], true, false]],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$roadMinor",
                "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 11, 0.5, 13, 1.2, 18, 10]
              }
            },
            {
              "id": "rail",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 10,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["rail", "transit"], true, false]],
              "paint": {
                "line-color": "$rail",
                "line-width": ["interpolate", ["linear"], ["zoom"], 10, 0.8, 16, 2.4]
              }
            },
            {
              "id": "rail-dash",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 12,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["rail", "transit"], true, false]],
              "paint": {
                "line-color": "$bg",
                "line-dasharray": [3, 3],
                "line-width": ["interpolate", ["linear"], ["zoom"], 12, 0.8, 16, 1.4]
              }
            },
            {
              "id": "road-major-casing",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 10,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["primary", "secondary", "tertiary"], true, false]],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$roadMajorCasing",
                "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 10, 1.6, 14, 5.5, 18, 18]
              }
            },
            {
              "id": "road-major",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 7,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["primary", "secondary", "tertiary"], true, false]],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$roadMajor",
                "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 7, 0.5, 10, 1.0, 14, 4.0, 18, 15]
              }
            },
            {
              "id": "road-motorway-casing",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 6,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["motorway", "trunk"], true, false]],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$roadMotorwayCasing",
                "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 6, 1.4, 14, 7.5, 18, 22]
              }
            },
            {
              "id": "road-motorway",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "transportation",
              "minzoom": 5,
              "filter": ["all", ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false], ["match", ["get", "class"], ["motorway", "trunk"], true, false]],
              "layout": {
                "line-cap": "round",
                "line-join": "round"
              },
              "paint": {
                "line-color": "$roadMotorway",
                "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 5, 0.6, 6, 1.0, 14, 5.5, 18, 19]
              }
            },
            {
              "id": "boundary-admin",
              "type": "line",
              "source": "$SOURCE_ID",
              "source-layer": "boundary",
              "filter": ["all", ["!=", ["get", "maritime"], 1], ["match", ["get", "admin_level"], [2, 3, 4], true, false]],
              "paint": {
                "line-color": "$boundary",
                "line-dasharray": [4, 2],
                "line-width": ["interpolate", ["linear"], ["zoom"], 2, 0.6, 10, 1.4]
              }
            },
            {
              "id": "water-name",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "water_name",
              "minzoom": 8,
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Regular"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 8, 10, 14, 13]
              },
              "paint": {
                "text-color": "$labelWater",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.2
              }
            },
            {
              "id": "road-label",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "transportation_name",
              "minzoom": 13,
              "filter": ["match", ["geometry-type"], ["LineString", "MultiLineString"], true, false],
              "layout": {
                "symbol-placement": "line",
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Regular"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 13, 10, 16, 12],
                "text-max-angle": 30
              },
              "paint": {
                "text-color": "$labelSecondary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.4
              }
            },
            {
              "id": "poi-station",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "poi",
              "minzoom": 12,
              "filter": ["any", ["==", ["get", "class"], "railway"], ["==", ["get", "subclass"], "station"]],
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Bold"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 12, 10.5, 16, 12.5],
                "text-max-width": 8
              },
              "paint": {
                "text-color": "$labelPrimary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.5
              }
            },
            {
              "id": "aerodrome-label",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "aerodrome_label",
              "minzoom": 10,
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Regular"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 10, 10, 14, 12]
              },
              "paint": {
                "text-color": "$labelSecondary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.4
              }
            },
            {
              "id": "place-neighbourhood",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "place",
              "minzoom": 12,
              "filter": ["match", ["get", "class"], ["suburb", "quarter", "neighbourhood", "hamlet"], true, false],
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Regular"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 12, 10.5, 16, 13],
                "text-max-width": 8
              },
              "paint": {
                "text-color": "$labelSecondary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.4
              }
            },
            {
              "id": "place-village",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "place",
              "minzoom": 10,
              "filter": ["==", ["get", "class"], "village"],
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Regular"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 10, 10.5, 14, 13],
                "text-max-width": 8
              },
              "paint": {
                "text-color": "$labelSecondary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.4
              }
            },
            {
              "id": "place-town",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "place",
              "minzoom": 7,
              "filter": ["==", ["get", "class"], "town"],
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Regular"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 7, 11, 14, 14],
                "text-max-width": 8
              },
              "paint": {
                "text-color": "$labelPrimary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.5
              }
            },
            {
              "id": "place-city",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "place",
              "minzoom": 4,
              "filter": ["==", ["get", "class"], "city"],
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Bold"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 4, 11, 12, 16],
                "text-max-width": 8
              },
              "paint": {
                "text-color": "$labelPrimary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.6
              }
            },
            {
              "id": "place-state",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "place",
              "minzoom": 4,
              "maxzoom": 9,
              "filter": ["==", ["get", "class"], "state"],
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Regular"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 4, 10, 8, 13],
                "text-max-width": 8
              },
              "paint": {
                "text-color": "$labelSecondary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.5
              }
            },
            {
              "id": "place-country",
              "type": "symbol",
              "source": "$SOURCE_ID",
              "source-layer": "place",
              "maxzoom": 8,
              "filter": ["==", ["get", "class"], "country"],
              "layout": {
                "text-field": $nameExpr,
                "text-font": ["Noto Sans Bold"],
                "text-size": ["interpolate", ["linear"], ["zoom"], 2, 11, 7, 15],
                "text-max-width": 8
              },
              "paint": {
                "text-color": "$labelPrimary",
                "text-halo-color": "$labelHalo",
                "text-halo-width": 1.6
              }
            }
          ]
        }
        """.trimIndent()
    }

    /**
     * MapLibre expression choosing localized OpenMapTiles names (`name:ja`, `name:en`, or another
     * sanitized BCP-47 primary tag) before falling back to the local `name` tag.
     */
    internal fun labelExpression(language: String): String {
        val code = language.lowercase(Locale.ROOT).filter { it in 'a'..'z' }
        return when (code) {
            "ja" -> """["coalesce", ["get", "name:ja"], ["get", "name"]]"""
            "en", "" -> """["coalesce", ["get", "name:en"], ["get", "name"]]"""
            else -> """["coalesce", ["get", "name:$code"], ["get", "name:en"], ["get", "name"]]"""
        }
    }

    internal fun hex(argb: Int): String = String.format(Locale.US, "#%06X", argb and 0xFFFFFF)
}
