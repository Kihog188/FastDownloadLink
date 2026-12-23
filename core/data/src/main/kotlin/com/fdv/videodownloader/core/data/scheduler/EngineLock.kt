package com.fdv.videodownloader.core.data.scheduler

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Mutex shared by EngineRepository.update() and the download queue: while yt-dlp is
 * being replaced, the queue does not start new downloads.
 */
@Singleton
class EngineLock @Inject constructor() {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
