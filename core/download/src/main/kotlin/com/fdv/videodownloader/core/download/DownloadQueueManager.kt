package com.fdv.videodownloader.core.download

import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.common.di.ApplicationScope
import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.queue.DownloadQueueStore
import com.fdv.videodownloader.core.data.queue.QueuedDownload
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.scheduler.EngineLock
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.engine.EngineDownloadRequest
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadProgress
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import java.io.File
import java.io.IOException
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** In-memory view of one running download, for the ongoing notification and the progress map. */
data class RunningDownload(
    val id: Long,
    val title: String,
    val progress: DownloadProgress?,
    /** Merging / converting / saving: indeterminate bar. */
    val processing: Boolean,
)

/**
 * Download queue. Room is the source of truth; this class only keeps the jobs
 * and live progress in memory.
 *
 * - Waits for startup reconciliation ([reconcileOnStartup]) before claiming anything.
 * - FIFO by row id, at most N = `maxConcurrentDownloads` (default 2) jobs; woken through a conflated channel
 *   on enqueue, job end, service start.
 * - Jobs run in the application scope; the foreground service only keeps the process alive.
 * - Cancelling a job cancels the engine flow, which destroys the yt-dlp process. The canceller decides the
 *   final status (CANCELED by the user, INTERRUPTED on the Android 15 FGS timeout).
 * - Does not start new downloads while EngineLock is held by an engine update.
 */
@Singleton
class DownloadQueueManager @Inject constructor(
    private val store: DownloadQueueStore,
    private val engine: DownloadEngine,
    private val saver: MediaStoreSaver,
    private val tempFiles: TempFileStore,
    private val errorLog: ErrorLogStore,
    private val preferences: UserPreferencesRepository,
    private val engineLock: EngineLock,
    private val permissionChecker: PermissionChecker,
    private val notifier: DownloadResultNotifier,
    private val serviceLauncher: DownloadServiceLauncher,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
) : DownloadScheduler {

    private val reconciled = CompletableDeferred<Unit>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val mutex = Mutex()

    /** Guarded by [mutex]. */
    private val jobs = mutableMapOf<Long, Job>()

    /** Set after the Android 15 dataSync timeout: QUEUED items wait until the app is in the foreground again. */
    @Volatile
    private var pausedUntilForeground = false

    private val _running = MutableStateFlow<Map<Long, RunningDownload>>(emptyMap())

    /** Running downloads, oldest first. */
    val runningDownloads: StateFlow<Map<Long, RunningDownload>> = _running.asStateFlow()

    override val progress: StateFlow<Map<Long, DownloadProgress>> = _running
        .map { running -> running.mapNotNull { (id, r) -> r.progress?.let { id to it } }.toMap() }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** True when nothing runs and nothing waits: the service may stop. */
    val idle: Flow<Boolean> = combine(_running, store.observePendingCount()) { running, pending ->
        running.isEmpty() && pending == 0
    }.distinctUntilChanged()

    init {
        scope.launch {
            reconciled.await()
            for (signal in wake) fillSlots()
        }
    }

    /**
     * Called once by AppInitializer at process start, before the queue may run.
     * Does not start anything by itself: QUEUED rows run once MainActivity.onStart -> [resumeIfQueued] has
     * started the foreground service (a wake-up sent earlier is buffered and handled right after this).
     */
    suspend fun reconcileOnStartup() {
        try {
            store.reconcileAfterProcessStart(clock.millis())
        } finally {
            reconciled.complete(Unit)
        }
    }

    override fun start() {
        pausedUntilForeground = false
        if (serviceLauncher.launch()) wake.trySend(Unit)
    }

    override fun resumeIfQueued() {
        scope.launch {
            reconciled.await()
            if (store.hasQueued()) start()
        }
    }

    /**
     * Synchronous re-check before the service stops: [idle] may deliver a stale `true` after a new
     * download was added. Enqueue inserts the QUEUED row before starting the service, so it is visible here.
     */
    suspend fun isIdleNow(): Boolean = mutex.withLock { jobs.isEmpty() } && !store.hasQueued()

    /** DownloadService.onStartCommand. */
    fun onServiceStarted() {
        wake.trySend(Unit)
    }

    /**
     * Runs in [NonCancellable]: callers are usually a `viewModelScope`. If the caller were cancelled while
     * joining the job (user taps close, then Back), the download would already be stopped but the row would
     * stay DOWNLOADING with no job, so the service would never stop.
     */
    override suspend fun cancel(id: Long): Unit = withContext(NonCancellable) {
        if (store.cancelIfQueued(id)) {
            tempFiles.delete(id)
            return@withContext
        }
        val job = mutex.withLock { jobs[id] }
        job?.cancelAndJoin()
        if (store.markCanceled(id)) tempFiles.delete(id)
    }

    override suspend fun cancelAll(): Unit = withContext(NonCancellable) {
        // Queued rows first so the loop cannot claim them meanwhile; their temp dirs go in the next startup sweep.
        store.cancelAllQueued()
        val runningIds = mutex.withLock { jobs.keys.toList() }
        runningIds.forEach { cancel(it) }
    }

    /**
     * Android 15+ `Service.onTimeout`: stop everything, keep .part files, mark INTERRUPTED.
     * [NonCancellable] for the same reason as [cancel]: the service scope is cancelled right after.
     */
    suspend fun interruptAllForTimeout(): Unit = withContext(NonCancellable) {
        pausedUntilForeground = true
        val snapshot = mutex.withLock { jobs.toMap() }
        snapshot.forEach { (id, job) ->
            job.cancelAndJoin()
            store.markInterrupted(id)
        }
    }

    private enum class StartResult { STARTED, RETRY, FULL, EMPTY }

    private suspend fun fillSlots() {
        while (!pausedUntilForeground) {
            val max = preferences.preferences.first().maxConcurrentDownloads.coerceIn(1, 3)
            when (engineLock.withLock { tryStartNext(max) }) {
                StartResult.STARTED, StartResult.RETRY -> continue
                StartResult.FULL, StartResult.EMPTY -> return
            }
        }
    }

    private suspend fun tryStartNext(max: Int): StartResult {
        mutex.withLock {
            // Re-checked under the mutex: interruptAllForTimeout may have paused the queue after fillSlots
            // checked the flag.
            if (pausedUntilForeground) return StartResult.EMPTY
            if (jobs.size >= max) return StartResult.FULL
            val next = store.nextQueued() ?: return StartResult.EMPTY
            if (!store.claim(next.item.id, clock.millis())) return StartResult.RETRY
            val id = next.item.id
            _running.update { it + (id to RunningDownload(id, next.item.title, progress = null, processing = false)) }
            val job = scope.launch(start = CoroutineStart.LAZY) { runDownload(next) }
            jobs[id] = job
            job.start()
            return StartResult.STARTED
        }
    }

    private suspend fun runDownload(task: QueuedDownload) {
        val item = task.item
        val id = item.id
        try {
            if (permissionChecker.isStoragePermissionMissing()) {
                // Android 8-9: permission may have been revoked after the item was added.
                throw FdvException(ErrorCode.STORAGE_PERMISSION_DENIED, "WRITE_EXTERNAL_STORAGE missing")
            }
            var output: File? = null
            var lastPersist = clock.millis()
            val request = EngineDownloadRequest("dl-$id", task.normalizedUrl, item.choice, tempFiles.dirFor(id))
            engine.download(request).collect { event ->
                when (event) {
                    is EngineDownloadEvent.Progress -> {
                        updateRunning(id) { it.copy(progress = event.progress) }
                        val now = clock.millis()
                        if (now - lastPersist >= PERSIST_INTERVAL_MS) {
                            lastPersist = now
                            store.updateBytes(id, event.progress.downloadedBytes, event.progress.totalBytes)
                        }
                    }
                    EngineDownloadEvent.Processing -> enterProcessing(id)
                    is EngineDownloadEvent.Finished -> output = event.file
                }
            }
            val file = output ?: throw FdvException(ErrorCode.UNKNOWN, "engine completed without a file")
            enterProcessing(id) // copying to MediaStore is shown as "Processing"
            val saved = saver.save(file, item.title, item.choice)
            // The file is already in the gallery: finish the bookkeeping even if a cancel arrives now, otherwise
            // the row would become CANCELED and the saved file would be orphaned.
            withContext(NonCancellable) {
                if (store.markCompleted(id, saved, clock.millis())) {
                    tempFiles.delete(id)
                    notifier.notifyCompleted(item, saved)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FdvException) {
            fail(item, e.code, e.detail)
        } catch (e: Exception) {
            fail(item, e.toErrorCode(), "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            withContext(NonCancellable) {
                mutex.withLock { jobs.remove(id) }
                _running.update { it - id }
                wake.trySend(Unit)
            }
        }
    }

    private suspend fun enterProcessing(id: Long) {
        store.markProcessing(id)
        updateRunning(id) { r ->
            r.copy(
                processing = true,
                progress = DownloadProgress(
                    fraction = null,
                    bytesPerSecond = null,
                    etaSeconds = null,
                    downloadedBytes = r.progress?.downloadedBytes,
                    totalBytes = r.progress?.totalBytes,
                ),
            )
        }
    }

    private fun updateRunning(id: Long, transform: (RunningDownload) -> RunningDownload) {
        _running.update { map -> map[id]?.let { map + (id to transform(it)) } ?: map }
    }

    private suspend fun fail(item: DownloadItem, code: ErrorCode, detail: String?) {
        // Temp files are kept so "Retry" resumes from .part.
        if (store.markFailed(item.id, code, detail)) {
            errorLog.append(code, detail, item.platform)
            notifier.notifyFailed(item, code)
        }
    }

    private fun Exception.toErrorCode(): ErrorCode = when {
        this is SecurityException -> ErrorCode.STORAGE_PERMISSION_DENIED
        this is IOException && generateSequence<Throwable>(this) { it.cause }
            .any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space left", true) == true } ->
            ErrorCode.NO_SPACE
        else -> ErrorCode.UNKNOWN
    }

    companion object {
        /** Room gets byte counters every 5 s so an interrupted row still shows roughly where it stopped. */
        const val PERSIST_INTERVAL_MS = 5_000L
    }
}
