package dev.satotek.cellscope.ui.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import dev.satotek.cellscope.ui.theme.Palette
import kotlin.coroutines.cancellation.CancellationException

/**
 * Pages one below another within a tab. Going deeper by [depthOf] moves forward, and the back
 * gesture leads to [parent], or is left to the system when that is null.
 */
@Composable
internal fun <P : Any> PagedContent(
    page: P,
    parent: P?,
    depthOf: (P) -> Int,
    onBack: () -> Unit,
    label: String,
    content: @Composable (P) -> Unit,
) {
    // Seekable so the back gesture can drive the transition to the parent page by hand: the page
    // shrinks under the finger with the real parent behind it, and letting go finishes the same
    // transition rather than starting a new one.
    val pages = remember { SeekableTransitionState(page) }
    var backGesture by remember { mutableStateOf(false) }
    LaunchedEffect(page) {
        pages.animateTo(page)
        backGesture = false
    }
    PredictiveBackHandler(enabled = parent != null) { events ->
        val target = parent ?: return@PredictiveBackHandler
        backGesture = true
        try {
            events.collect { pages.seekTo(it.progress, targetState = target) }
            onBack()
        } catch (e: CancellationException) {
            pages.animateTo(page)
            backGesture = false
            throw e
        }
    }
    rememberTransition(pages, label = label).AnimatedContent(
        transitionSpec = {
            if (backGesture) predictiveBack() else sharedAxisX(forward = depthOf(targetState) > depthOf(initialState))
        },
    ) { shown ->
        Box(Modifier.fillMaxSize().background(Palette.bg)) { content(shown) }
    }
}

/**
 * The system's predictive back look: the page shrinks under the finger with the parent already in
 * place behind it. The parent is drawn underneath (AnimatedContent puts the incoming page on top by
 * default) and each page has an opaque ground, so the two never show through each other. Linear,
 * because the gesture's progress is the clock here and easing would make the page lag the finger.
 */
private fun <S> AnimatedContentTransitionScope<S>.predictiveBack(): ContentTransform {
    val follow = tween<Float>(300, easing = LinearEasing)
    // The page stays opaque while the finger is down and only fades in the last stretch, after the
    // gesture has been committed, so the parent is seen around it rather than through it.
    val vanish = tween<Float>(90, delayMillis = 210, easing = LinearEasing)
    return ContentTransform(
        targetContentEnter = EnterTransition.None,
        initialContentExit = scaleOut(follow, targetScale = 0.85f) + fadeOut(vanish),
        targetContentZIndex = -1f,
    )
}

/**
 * Material's shared axis on X for a parent/child step: the child comes in from the side it will be
 * dismissed to, so opening and going back read as one axis rather than two unrelated cuts.
 */
private fun <S> AnimatedContentTransitionScope<S>.sharedAxisX(forward: Boolean): ContentTransform {
    val sign = if (forward) 1 else -1
    val move = tween<IntOffset>(300, easing = FastOutSlowInEasing)
    return (slideInHorizontally(move) { sign * it / 10 } + fadeIn(tween(210, delayMillis = 90, easing = LinearOutSlowInEasing))) togetherWith
        (slideOutHorizontally(move) { -sign * it / 10 } + fadeOut(tween(90, easing = FastOutLinearInEasing)))
}
