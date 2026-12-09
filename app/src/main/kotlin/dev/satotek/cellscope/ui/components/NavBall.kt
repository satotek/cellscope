package dev.satotek.cellscope.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

class NavBallItem(val label: String, val icon: ImageVector)

private val BallSize = 56.dp
private val BallMargin = 16.dp

private enum class Press { TAPPED, HELD, CANCELLED }
private val ItemSize = 48.dp

/** Far enough out that five 48dp items on a quarter circle keep a gap between them. */
private val FanRadius = 144.dp

/**
 * The fan spans a quarter circle from straight beside the ball (towards the middle of the screen)
 * to straight above it.
 */
private const val FAN_START_DEG = 180f
private const val FAN_SWEEP_DEG = 90f

/** Inside this share of the radius a drag selects nothing, so letting go near the ball cancels. */
private const val DEAD_ZONE = 0.45f

/**
 * Space a scrolling screen leaves at the bottom so its last item can scroll clear of the ball. The
 * ball's margin and a gap are included.
 */
val NavBallClearance = BallSize + 32.dp

/**
 * Navigation as one floating ball in the bottom corner, for people who would rather give the whole
 * screen to the readings than keep a bar. The tabs fan out on a quarter circle around it.
 *
 * Two ways in, one for speed and one that needs no dexterity: press and hold, slide to a tab and
 * let go (letting go near the ball cancels); or tap to open the fan, then tap a tab. Back and a tap
 * outside both close it.
 *
 * Fills its parent so the fan and the scrim have room; only the ball, and the fan while it is open,
 * take touches.
 */
@Composable
fun NavBall(items: List<NavBallItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, atStart: Boolean = false) {
    val haptics = LocalHapticFeedback.current
    var open by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var hovered by remember { mutableStateOf<Int?>(null) }
    val currentSelect by rememberUpdatedState(onSelect)
    val bloom = remember { Animatable(0f) }
    LaunchedEffect(open) {
        bloom.animateTo(if (open) 1f else 0f, spring(dampingRatio = if (open) 0.7f else 1f, stiffness = Spring.StiffnessMediumLow))
    }

    fun close() {
        open = false
        dragging = false
        hovered = null
    }

    fun pick(i: Int) {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        currentSelect(i)
        close()
    }

    BackHandler(enabled = open) { close() }

    val density = LocalDensity.current
    val radiusPx = with(density) { FanRadius.toPx() }
    val step = FAN_SWEEP_DEG / (items.size - 1).coerceAtLeast(1)
    // On the left the fan is the right-hand one mirrored: θ becomes 180° − θ.
    val angles = items.indices.map { i -> (FAN_START_DEG + i * step).let { if (atStart) (540f - it) % 360f else it } }
    val corner = if (atStart) Alignment.BottomStart else Alignment.BottomEnd

    /** Degrees between two directions the short way round, so 350° and 10° are 20° apart. */
    fun gap(a: Float, b: Float) = abs(((a - b + 540f) % 360f) - 180f)

    /** The tab a finger at [p] (relative to the ball's centre) points at, if any. */
    fun itemAt(p: Offset): Int? {
        if (hypot(p.x, p.y) < radiusPx * DEAD_ZONE) return null
        val deg = (Math.toDegrees(atan2(p.y, p.x).toDouble()).toFloat() + 360f) % 360f
        val nearest = angles.indices.minBy { gap(angles[it], deg) }
        // A little past each end still counts, so the first and last tabs are not hard to hit.
        return nearest.takeIf { gap(angles[it], deg) <= step / 2 + 12f }
    }

    Box(modifier) {
        val scrimAlpha = bloom.value.coerceIn(0f, 1f) * 0.5f
        if (open) {
            Box(
                Modifier.matchParentSize().background(Color.Black.copy(alpha = scrimAlpha))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() },
            )
        }
        // Tabs sit in this full-size box, not inside the ball: Compose only delivers a touch to a child
        // within its parent's bounds, so items drawn outside the ball could be seen but not tapped.
        if (bloom.value > 0f) {
            items.forEachIndexed { i, item ->
                // Each tab trails the one before it a little, so the fan unfolds rather than pops.
                val t = ((bloom.value - i * 0.06f) / (1f - (items.size - 1) * 0.06f)).coerceIn(0f, 1.2f)
                val rad = Math.toRadians(angles[i].toDouble())
                val dx = (cos(rad) * radiusPx * t).toFloat()
                val dy = (sin(rad) * radiusPx * t).toFloat()
                FanItem(
                    item = item,
                    angleDeg = angles[i],
                    selected = i == selected,
                    hovered = i == hovered,
                    enabled = open && !dragging,
                    onClick = { pick(i) },
                    modifier = Modifier.align(corner)
                        .padding(horizontal = BallMargin + (BallSize - ItemSize) / 2)
                        .padding(bottom = BallMargin + (BallSize - ItemSize) / 2)
                        .offset { IntOffset(dx.roundToInt(), dy.roundToInt()) }
                        .alpha(t.coerceIn(0f, 1f)),
                )
            }
        }
        Box(Modifier.align(corner).padding(horizontal = BallMargin).padding(bottom = BallMargin).size(BallSize)) {
            val current = items.getOrNull(selected)
            val navLabel = stringResource(R.string.nav_ball)
            val stateLabel = stringResource(if (open) R.string.nav_ball_open else R.string.nav_ball_closed)
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 6.dp,
                modifier = Modifier.size(BallSize)
                    .semantics {
                        role = Role.Button
                        contentDescription = listOfNotNull(navLabel, current?.label).joinToString(", ")
                        stateDescription = stateLabel
                        onClick {
                            open = !open
                            true
                        }
                    }
                    .pointerInput(items.size) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            // Lifted inside the ball before the hold time is a tap; slid off it or taken
                            // by something else before then is nothing.
                            var outcome = Press.HELD
                            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                outcome = if (waitForUpOrCancellation() != null) Press.TAPPED else Press.CANCELLED
                            }
                            if (outcome == Press.TAPPED) {
                                open = !open
                                if (open) haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                return@awaitEachGesture
                            }
                            if (outcome == Press.CANCELLED) return@awaitEachGesture
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            open = true
                            dragging = true
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val now = itemAt(change.position - centre)
                                if (now != hovered) {
                                    if (now != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    hovered = now
                                }
                                change.consume()
                            }
                            val target = hovered
                            if (target != null) pick(target) else close()
                        }
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    val turn by animateFloatAsState(if (open) 90f else 0f, label = "ball-turn")
                    Icon(
                        if (open) Icons.Filled.Close else current?.icon ?: Icons.Filled.Close,
                        contentDescription = null,
                        modifier = Modifier.rotate(turn),
                    )
                }
            }
        }
    }
}

@Composable
private fun FanItem(item: NavBallItem, angleDeg: Float, selected: Boolean, hovered: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val grow by animateFloatAsState(if (hovered) 1.18f else 1f, spring(dampingRatio = 0.6f), label = "fan-item")
    val colors = MaterialTheme.colorScheme
    val container = when {
        hovered -> colors.primary
        selected -> colors.secondaryContainer
        else -> colors.surfaceContainerHighest
    }
    val content = when {
        hovered -> colors.onPrimary
        selected -> colors.onSecondaryContainer
        else -> colors.onSurfaceVariant
    }
    Box(modifier.size(ItemSize), contentAlignment = Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = container,
            contentColor = content,
            shadowElevation = 3.dp,
            // A ring marks the open tab; the fill alone was too close to the other tabs to read.
            border = if (selected && !hovered) BorderStroke(2.dp, colors.primary) else null,
            modifier = Modifier.size(ItemSize).scale(grow)
                .semantics {
                    role = Role.Tab
                    this.selected = selected
                }
                .then(if (enabled) Modifier.clickable(onClickLabel = item.label, onClick = onClick) else Modifier),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(item.icon, contentDescription = item.label) }
        }
        // The label sits on the far side of its icon from the ball. Under the icon it ran into the
        // next tab on the arc; outward there is room, since the arc opens away from the ball.
        val rad = Math.toRadians(angleDeg.toDouble())
        val reach = with(LocalDensity.current) { (ItemSize / 2 + 8.dp).toPx() }
        Text(
            item.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (hovered) colors.onPrimary else Palette.text,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = Int.MAX_VALUE))
                    layout(constraints.minWidth, constraints.minHeight) {
                        // From the icon's centre, out along the ray, then far enough that the
                        // label's nearest edge clears the icon whatever the direction.
                        val cx = constraints.minWidth / 2f + (cos(rad) * (reach + placeable.width / 2f)).toFloat()
                        val cy = constraints.minHeight / 2f + (sin(rad) * (reach + placeable.height / 2f)).toFloat()
                        placeable.place((cx - placeable.width / 2f).roundToInt(), (cy - placeable.height / 2f).roundToInt())
                    }
                }
                .background(if (hovered) colors.primary else colors.surfaceContainerHighest, RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
