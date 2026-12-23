package com.fdv.videodownloader.core.data.scheduler

import com.fdv.videodownloader.core.model.DownloadProgress
import kotlinx.coroutines.flow.StateFlow

/**
 * Control surface of the download queue. Implemented by DownloadQueueManager in core:download
 * and bound with Hilt there.
 */
interface DownloadScheduler {
    /** Live progress keyed by item id. In memory only. */
    val progress: StateFlow<Map<Long, DownloadProgress>>

    /** Starts the foreground service if there is queued work. Call from the foreground only. */
    fun start()

    /** Called from MainActivity.onStart: starts the queue if QUEUED items exist and nothing runs. */
    fun resumeIfQueued()

    suspend fun cancel(id: Long)

    suspend fun cancelAll()
}
