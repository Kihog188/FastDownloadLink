package com.fdv.videodownloader.core.designsystem.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow

/**
 * Collects one-off effects (Channel-backed Flow) while the screen is at least STARTED.
 * [onEffect] runs on the main thread; launch long work elsewhere.
 */
@Composable
fun <T> CollectEffects(effects: Flow<T>, onEffect: suspend (T) -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnEffect by rememberUpdatedState(onEffect)
    LaunchedEffect(effects, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            effects.collect { currentOnEffect(it) }
        }
    }
}

/**
 * Shows a short one-line snackbar in the app-level host (design-system.md 4, 5.8). The host owns the coroutine,
 * so the snackbar survives navigation and never blocks effect collection.
 */
fun interface FdvMessenger {
    fun show(message: String, actionLabel: String?, onAction: (() -> Unit)?)

    companion object {
        /** For previews and tests. */
        val NoOp = FdvMessenger { _, _, _ -> }
    }
}
