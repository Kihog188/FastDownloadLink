package com.fdv.videodownloader.core.common

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hand-off of text received through ACTION_SEND from MainActivity to the Home screen.
 * Holds at most one pending text; the consumer must call [consume] after handling it.
 */
@Singleton
class SharedTextInbox @Inject constructor() {
    private val _pending = MutableStateFlow<SharedText?>(null)
    val pending: StateFlow<SharedText?> = _pending.asStateFlow()

    fun offer(text: String) {
        _pending.value = SharedText(id = System.nanoTime(), text = text)
    }

    fun consume(id: Long) {
        _pending.compareAndSet(_pending.value?.takeIf { it.id == id }, null)
    }
}

data class SharedText(val id: Long, val text: String)
