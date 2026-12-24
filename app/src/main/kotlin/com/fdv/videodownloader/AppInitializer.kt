package com.fdv.videodownloader

import com.fdv.videodownloader.core.common.di.ApplicationScope
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.download.DownloadNotifier
import com.fdv.videodownloader.core.download.DownloadQueueManager
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Process start work, all off the main thread so Home is interactive at once:
 * 1. Room reconciliation: DOWNLOADING/PROCESSING/CONVERTING -> INTERRUPTED, temp-dir sweep; the queue waits for it.
 * 2. Engine init (Python / yt-dlp / ffmpeg extraction), in parallel with 1.
 * 3. Notification channels.
 */
@Singleton
class AppInitializer @Inject constructor(
    private val queueManager: DownloadQueueManager,
    private val engineRepository: EngineRepository,
    private val notifier: DownloadNotifier,
    @ApplicationScope private val appScope: CoroutineScope,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        appScope.launch(ioDispatcher) { queueManager.reconcileOnStartup() }
        appScope.launch(ioDispatcher) { engineRepository.initialize() }
        appScope.launch(ioDispatcher) { notifier.ensureChannels() }
    }
}
