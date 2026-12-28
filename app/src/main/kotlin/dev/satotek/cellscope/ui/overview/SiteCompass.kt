package dev.satotek.cellscope.ui.overview

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.map.SiteMapGeoJson
import dev.satotek.cellscope.data.visits.EstimationMethod
import dev.satotek.cellscope.data.visits.SiteLocationEstimator
import dev.satotek.cellscope.data.visits.SiteSummary
import dev.satotek.cellscope.ui.components.groupItemShape
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Initial great-circle bearing from one point to another, in degrees clockwise from north. */
internal fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val dl = Math.toRadians(lon2 - lon1)
    val y = sin(dl) * cos(p2)
    val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

/** Index into the eight compass points (N, NE, … NW) for a bearing. */
internal fun compassPoint(bearing: Double): Int = ((bearing / 45.0).roundToInt()) % 8

/**
 * Which way the top of the phone points, in degrees from north, or null without a rotation sensor.
 * Listens only while the screen is started, so a backgrounded app does not keep the sensor awake,
 * and eases each reading in so the needle does not jitter with the hand.
 */
@Composable
internal fun rememberHeading(): State<Float?> {
    val context = LocalContext.current
    val heading = remember { mutableStateOf<Float?>(null) }
    LifecycleStartEffect(context) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val rotation = FloatArray(9)
        val orientation = FloatArray(3)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
                SensorManager.getOrientation(rotation, orientation)
                // Turned sideways, the top of the screen is a quarter turn from the top of the phone.
                val screenTurn = (context.display?.rotation ?: 0) * 90f
                val now = (Math.toDegrees(orientation[0].toDouble()).toFloat() + screenTurn + 360f) % 360f
                val prev = heading.value
                heading.value = if (prev == null) {
                    now
                } else {
                    // The short way round, so easing across north does not swing through south.
                    val delta = ((now - prev + 540f) % 360f) - 180f
                    (prev + delta * 0.2f + 360f) % 360f
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (sensor != null) sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onStopOrDispose { sensors?.unregisterListener(listener) }
    }
    return heading
}

/**
 * Where the serving site is from here: a needle that turns with the phone, the compass point and
 * the distance. Built from the site estimate CellScope already keeps for the map, so it shows only
 * once the site has been located, and says how sure that estimate is.
 */
@Composable
internal fun SiteCompassCard(site: SiteSummary, here: Pair<Double, Double>, fromLastFix: Boolean, onOpen: () -> Unit = {}) {
    val est = site.estimate ?: return
    val (lat, lon) = here
    val bearing = bearingDegrees(lat, lon, est.lat, est.lon)
    val distance = SiteLocationEstimator.distanceMeters(lat, lon, est.lat, est.lon)
    val point = stringArrayResource(R.array.compass_points)[compassPoint(bearing)]
    val heading = rememberHeading()
    val method = stringResource(if (est.method == EstimationMethod.TA_MULTILATERATION) R.string.compass_method_ta else R.string.compass_method_centroid)
    val summary = "${site.title} · $point ${SiteMapGeoJson.formatDistance(distance)}"
    Row(
        Modifier.fillMaxWidth().clip(groupItemShape(0, 1, outer = 28.dp)).background(Palette.surface)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.site_open), onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = summary }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dial(bearing.toFloat(), heading, Modifier.size(72.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "${stringResource(R.string.compass_title)} · ${site.title}",
                style = MaterialTheme.typography.labelMedium,
                color = Palette.textDim,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(point, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Spacer(Modifier.width(10.dp))
                Text(SiteMapGeoJson.formatDistance(distance), fontFamily = Numeric, style = MaterialTheme.typography.titleLarge, color = Palette.accent)
            }
            Text(
                listOfNotNull(
                    stringResource(R.string.compass_accuracy, SiteMapGeoJson.formatDistance(est.confidenceRadiusM), method),
                    if (fromLastFix) stringResource(R.string.compass_from_last_fix) else null,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (fromLastFix) Palette.fair else Palette.textDim,
            )
        }
    }
}

/**
 * The needle points at the site as the phone is held: bearing minus heading. Without a rotation
 * sensor the dial stays north-up and the needle shows the plain bearing. The heading is read in the
 * draw phase only, so turning the phone redraws the dial without recomposing the card.
 */
@Composable
private fun Dial(bearing: Float, heading: State<Float?>, modifier: Modifier) {
    val ring = Palette.outline
    val north = Palette.poor
    val needle = Palette.accent
    val tick = Palette.textDim
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val h = heading.value ?: 0f
            val r = size.minDimension / 2f
            val c = center
            drawCircle(ring, radius = r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            // The card turns under the needle the way a compass rose does, so N stays on north.
            rotate(-h, c) {
                for (i in 0 until 8) {
                    rotate(i * 45f, c) {
                        val len = if (i % 2 == 0) 7.dp.toPx() else 4.dp.toPx()
                        drawLine(if (i == 0) north else tick, Offset(c.x, c.y - r + 2.dp.toPx()), Offset(c.x, c.y - r + 2.dp.toPx() + len), strokeWidth = 2.dp.toPx())
                    }
                }
            }
            rotate(bearing - h, c) {
                val tip = Offset(c.x, c.y - r + 12.dp.toPx())
                val path = Path().apply {
                    moveTo(tip.x, tip.y)
                    lineTo(c.x - 7.dp.toPx(), c.y + 6.dp.toPx())
                    lineTo(c.x, c.y + 2.dp.toPx())
                    lineTo(c.x + 7.dp.toPx(), c.y + 6.dp.toPx())
                    close()
                }
                drawPath(path, needle)
            }
            drawCircle(needle, radius = 3.dp.toPx(), center = c)
        }
    }
}
