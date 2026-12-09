package dev.satotek.cellscope.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset

/**
 * A reading whose digits roll like an odometer when it changes: up when the value rises, down when
 * it falls, so the direction of a change registers before the new figure is read. Only the digits
 * that changed move.
 *
 * Characters are keyed by their place from the right, so going from -99 to -100 rolls the ones and
 * tens and adds the hundreds rather than shifting every digit one place along.
 */
@Composable
fun RollingNumber(value: Int?, text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val trend = remember { Trend(value) }
    trend.update(value)
    Row(modifier.clearAndSetSemantics { contentDescription = text }) {
        val chars = text.toList()
        chars.forEachIndexed { i, ch ->
            key(chars.size - i) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        val d = trend.direction
                        val motion = spring<IntOffset>(dampingRatio = 0.8f, stiffness = 500f)
                        (slideInVertically(motion) { h -> h * d } + fadeIn()) togetherWith
                            (slideOutVertically(motion) { h -> -h * d } + fadeOut()) using SizeTransform(clip = true)
                    },
                    label = "digit",
                ) { c -> Text(c.toString(), style = style, color = color) }
            }
        }
    }
}

/**
 * Which way the last change went. A plain holder rather than state: it is written once per new
 * value during composition and only read by the transition that same change starts.
 */
private class Trend(private var last: Int?) {
    var direction = 1
        private set

    fun update(value: Int?) {
        if (value == last) return
        // A rise brings the new digit up from below; a fall drops it in from above.
        direction = if ((value ?: Int.MIN_VALUE) > (last ?: Int.MIN_VALUE)) 1 else -1
        last = value
    }
}
