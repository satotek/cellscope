package dev.satotek.cellscope.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * A value re-read on a timer while the screen is started. A stopped activity keeps its
 * composition, and a bare `while (true) delay` loop kept recomposing it every second with the
 * screen off; on a Pixel that was a fifth of the app's screen-off main-thread time.
 */
@Composable
fun <T> tickingState(vararg keys: Any?, nextDelayMs: (T) -> Long = { 1_000L }, read: () -> T): State<T> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(read(), lifecycle, *keys) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = read()
                delay(nextDelayMs(value))
            }
        }
    }
}
