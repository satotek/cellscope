package dev.satotek.cellscope.ui.overview

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.theme.Palette
import kotlinx.coroutines.withTimeoutOrNull
import sh.calvin.reorderable.ReorderableCollectionItemScope
import kotlin.math.hypot

/** The bar that replaces Home's header while its cards are being arranged. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HomeEditBar(onReset: () -> Unit, onDone: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_edit_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = Palette.text,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReset) { Text(stringResource(R.string.home_edit_reset)) }
            Button(onClick = onDone, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.home_edit_done)) }
        }
        Text(stringResource(R.string.home_edit_hint), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
    }
}

/**
 * One card while Home is being arranged: the real card under a strip with its name, a grip and a
 * hide button. Taps on the card itself are swallowed so arranging never opens anything, but a drag
 * still scrolls the page. A card with nothing to show right now (one SIM, no events yet) keeps a
 * place-holder so it can still be put where it should appear once it has something.
 */
@Composable
internal fun ReorderableCollectionItemScope.EditableCard(
    card: HomeCard,
    dragging: Boolean,
    onHide: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    content: (@Composable () -> Unit)?,
) {
    val haptics = LocalHapticFeedback.current
    val elevation by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "lift")
    val label = stringResource(card.labelRes)
    val up = stringResource(R.string.home_cards_up, label)
    val down = stringResource(R.string.home_cards_down, label)
    val shape = RoundedCornerShape(28.dp)
    Surface(
        shape = shape,
        color = Palette.bg,
        border = BorderStroke(1.dp, if (dragging) Palette.accent else Palette.outline),
        modifier = Modifier
            .shadow(elevation, shape)
            .longPressDraggableHandle(
                onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                onDragStopped = { haptics.performHapticFeedback(HapticFeedbackType.GestureEnd) },
            )
            .semantics {
                customActions = listOfNotNull(
                    onMoveUp?.let { CustomAccessibilityAction(up) { it().let { true } } },
                    onMoveDown?.let { CustomAccessibilityAction(down) { it().let { true } } },
                )
            },
    ) {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.DragIndicator,
                    stringResource(R.string.home_edit_drag, label),
                    tint = Palette.textDim,
                    modifier = Modifier
                        .draggableHandle(
                            onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                            onDragStopped = { haptics.performHapticFeedback(HapticFeedbackType.GestureEnd) },
                        )
                        .padding(12.dp)
                        .size(24.dp),
                )
                Text(label, style = MaterialTheme.typography.titleSmall, color = Palette.text, modifier = Modifier.weight(1f))
                if (card.canHide) {
                    IconButton(onClick = onHide) { Icon(Icons.Outlined.VisibilityOff, stringResource(R.string.home_edit_hide, label), tint = Palette.textDim) }
                } else {
                    Text(
                        stringResource(R.string.home_cards_always),
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.textDim,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }
            }
            if (content != null) {
                Box(Modifier.padding(horizontal = 8.dp)) {
                    content()
                    Box(Modifier.matchParentSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {})
                }
            } else {
                Text(
                    stringResource(R.string.home_edit_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textDim,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .background(Palette.surface, RoundedCornerShape(20.dp))
                        .padding(16.dp),
                )
            }
        }
    }
}

/** The hidden cards, each with a button to put it back at the end of the page. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HiddenCards(hidden: List<HomeCard>, onShow: (HomeCard) -> Unit) {
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.home_edit_hidden), style = MaterialTheme.typography.titleSmall, color = Palette.accent)
        if (hidden.isEmpty()) {
            Text(stringResource(R.string.home_edit_hidden_none), style = MaterialTheme.typography.bodySmall, color = Palette.textDim)
        }
        for (card in hidden) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, Palette.outline, RoundedCornerShape(20.dp))
                    .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(card.labelRes), color = Palette.textDim, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = { onShow(card) }, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ExtraSmallContentPadding) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.home_edit_show))
                }
            }
        }
    }
}

/**
 * A long press anywhere on a card, children's own buttons included, that the children cannot
 * swallow: it watches the initial pass, before they see the touch. Moving past the touch slop
 * (a scroll) or lifting early cancels it.
 */
internal fun Modifier.onLongPressAnywhere(onLongPress: () -> Unit): Modifier = pointerInput(Unit) {
    val slop = viewConfiguration.touchSlop
    val timeout = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        // Completes (non-null) as soon as the touch lifts or wanders; only a timeout means a hold.
        val ended = withTimeoutOrNull(timeout) {
            var still = true
            while (still) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                val d = change?.let { it.position - down.position }
                still = change != null && change.pressed && d != null && hypot(d.x, d.y) <= slop
            }
        }
        if (ended == null) onLongPress()
    }
}
