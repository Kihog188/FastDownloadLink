package com.fdv.videodownloader

import com.fdv.videodownloader.core.common.di.ApplicationScope
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.common.locale.AppLanguageController
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.download.DownloadNotifier
import com.fdv.videodownloader.core.domain.AutoUpdateEngineUseCase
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
 * 3. Notification channels, renamed whenever the app language changes.
 * 4. Background yt-dlp update once 1 and 2 are done, when due (see [AutoUpdateEngineUseCase.isDue]). Silent: the
 *    outcome is ignored and a skipped or failed run is retried on the next launch.
 */
@Singleton
class AppInitializer @Inject constructor(
    private val queueManager: DownloadQueueManager,
    private val engineRepository: EngineRepository,
    private val notifier: DownloadNotifier,
    private val appLanguage: AppLanguageController,
    private val autoUpdateEngine: AutoUpdateEngineUseCase,
    @ApplicationScope private val appScope: CoroutineScope,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        val reconcile = appScope.launch(ioDispatcher) { queueManager.reconcileOnStartup() }
        appScope.launch(ioDispatcher) {
            engineRepository.initialize()
            // Stale DOWNLOADING rows from a killed process would otherwise read as a running download (Busy).
            reconcile.join()
            autoUpdateEngine()
        }
        appScope.launch(ioDispatcher) { appLanguage.effectiveTag.collect { notifier.ensureChannels() } }
    }
}
