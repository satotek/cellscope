package dev.satotek.cellscope.ui.components

import dev.satotek.cellscope.data.map.SiteMapGeoJson
import org.maplibre.android.style.expressions.Expression

internal data class SiteMapColours(
    val nr: Int,
    val lte: Int,
    val wcdma: Int,
    val accent: Int,
    val labelPrimary: Int,
    val labelHalo: Int,
)

internal fun ratColorExpression(colours: SiteMapColours): Expression = Expression.match(
    Expression.get(SiteMapGeoJson.PROP_RAT),
    Expression.color(colours.accent),
    Expression.stop("NR", Expression.color(colours.nr)),
    Expression.stop("LTE", Expression.color(colours.lte)),
    Expression.stop("WCDMA", Expression.color(colours.wcdma)),
)
