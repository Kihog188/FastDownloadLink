package com.fdv.videodownloader.core.download

import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.common.di.ApplicationScope
import com.fdv.videodownloader.core.data.archive.ArchiveDownloader
import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.pixeldrain.PixeldrainLimitClassifier
import com.fdv.videodownloader.core.data.queue.DownloadQueueStore
import com.fdv.videodownloader.core.data.queue.QueuedDownload
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.scheduler.EngineLock
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.data.storage.isNoSpace
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.engine.EngineDownloadRequest
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadProgress
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.Platform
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
    /** Merging / probing / saving: indeterminate bar. A conversion sets false and reports its own fraction. */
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
 * - Cancelling a job cancels the engine flow, which destroys the yt-dlp process (or the conversion flow, which
 *   kills ffmpeg). The canceller decides the final status (CANCELED by the user, INTERRUPTED on the Android 15
 *   FGS timeout).
 * - A finished download is moved to the item's `done/` dir before anything else; a retry with a file there skips
 *   the engine and goes straight to the conversion check and the save.
 * - A video the device cannot decode in hardware is converted inside the same job ([ConversionStep]), so it keeps
 *   its slot while CONVERTING.
 * - Does not start new downloads while EngineLock is held by an engine update.
 * - A Pixeldrain row FAILED with RATE_LIMITED holds back the other queued Pixeldrain rows (filtered by the
 *   store, so the rule survives process death). Rows of other platforms keep running. Only the first failure of
 *   such a limit posts a "failed" notification. A file that is refused by itself fails with FILE_LOCKED or
 *   PRIVATE_OR_REMOVED and holds back nothing.
 * - An archive is downloaded by [ArchiveDownloader] instead of the engine and saved unchanged; everything else is
 *   the same.
 */
@Singleton
class DownloadQueueManager @Inject constructor(
    private val store: DownloadQueueStore,
    private val engine: DownloadEngine,
    private val archiveDownloader: ArchiveDownloader,
    private val limitClassifier: PixeldrainLimitClassifier,
    private val saver: MediaStoreSaver,
    private val tempFiles: TempFileStore,
    private val conversionStep: ConversionStep,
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

    /** Serializes "is a rate limit already reported?" with the markFailed that creates the barrier. */
    private val rateLimitMutex = Mutex()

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

    /** True when nothing runs and nothing runnable waits (held-back rows do not count): the service may stop. */
    val idle: Flow<Boolean> = combine(_running, store.observeRunnablePendingCount()) { running, pending ->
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
            if (store.hasRunnableQueued()) start()
        }
    }

    /**
     * Synchronous re-check before the service stops: [idle] may deliver a stale `true` after a new
     * download was added. Enqueue inserts the QUEUED row before starting the service, so it is visible here.
     */
    suspend fun isIdleNow(): Boolean = mutex.withLock { jobs.isEmpty() } && !store.hasRunnableQueued()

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
            store.discardSavedInfo(id)
            return@withContext
        }
        val job = mutex.withLock { jobs[id] }
        job?.cancelAndJoin()
        if (store.markCanceled(id)) {
            tempFiles.delete(id)
            store.discardSavedInfo(id)
        }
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
            val finished = tempFiles.finishedFile(id) ?: download(task)
            // Read before prepare(): the file may be replaced by the converted MP4 there.
            val nameExt = finished.extension
            enterProcessing(id) // the playability probe and the copy to MediaStore show as "Processing"
            val toSave = conversionStep.prepare(
                item = item,
                finished = finished,
                onConverting = { enterConverting(id) },
                onProgress = { fraction -> updateRunning(id) { it.withConversionProgress(fraction) } },
            )
            val archiveType = item.archiveType
            val saved = if (archiveType != null) {
                saver.saveArchive(toSave, item.title, archiveType)
            } else {
                saver.save(toSave, item.title, item.choice, nameExt)
            }
            // The file is already in the gallery: finish the bookkeeping even if a cancel arrives now, otherwise
            // the row would become CANCELED and the saved file would be orphaned.
            withContext(NonCancellable) {
                if (store.markCompleted(id, saved, clock.millis())) {
                    tempFiles.delete(id)
                    notifier.notifyCompleted(item, saved)
                    store.discardSavedInfo(id)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FdvException) {
            fail(item, limitScope(item, e), e.detail)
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

    /** The engine cannot tell why a file host refused a file, except for HTTP 429, which concerns every file. */
    private suspend fun limitScope(item: DownloadItem, e: FdvException): ErrorCode {
        val fileId = item.mediaId
        val unclear = e.code == ErrorCode.RATE_LIMITED && item.platform == Platform.PIXELDRAIN && !item.isArchive &&
            !HTTP_429.containsMatchIn(e.detail.orEmpty())
        return if (unclear && fileId != null) limitClassifier.classify(fileId) else e.code
    }

    /** Runs the download and moves its output to `done/`. */
    private suspend fun download(task: QueuedDownload): File {
        val item = task.item
        val id = item.id
        var output: File? = null
        var lastPersist = clock.millis()
        events(task).collect { event ->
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
        return tempFiles.keepFinished(id, file)
    }

    private fun events(task: QueuedDownload): Flow<EngineDownloadEvent> {
        val item = task.item
        val dir = tempFiles.dirFor(item.id)
        if (item.isArchive) {
            return archiveDownloader.download(
                url = task.normalizedUrl,
                fileId = item.mediaId.orEmpty(),
                expectedBytes = item.totalBytes,
                dir = dir,
            )
        }
        return engine.download(
            EngineDownloadRequest(
                processId = "dl-${item.id}",
                url = task.normalizedUrl,
                choice = item.choice,
                outputDir = dir,
                rateLimitSignals = item.platform == Platform.PIXELDRAIN,
                // Pixeldrain rows always point at /api/file/<id>, a plain file.
                directFile = item.platform == Platform.PIXELDRAIN,
                container = item.videoContainer,
            ),
        )
    }

    /** CONVERTING: determinate bar from the conversion (unknown until the first report); byte counters kept. */
    private suspend fun enterConverting(id: Long) {
        store.markConverting(id)
        updateRunning(id) { it.withConversionProgress(null) }
    }

    private fun RunningDownload.withConversionProgress(fraction: Float?): RunningDownload = copy(
        processing = false,
        progress = DownloadProgress(
            fraction = fraction,
            bytesPerSecond = null,
            etaSeconds = null,
            downloadedBytes = progress?.downloadedBytes,
            totalBytes = progress?.totalBytes,
        ),
    )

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
        if (code == ErrorCode.RATE_LIMITED && item.platform == Platform.PIXELDRAIN) {
            // Check and markFailed run as one step: two Pixeldrain rows limited at the same moment must not both
            // see "no barrier yet" and post two notifications. Read before markFailed, because once this row is
            // FAILED it is a barrier itself.
            val (marked, alreadyReported) = rateLimitMutex.withLock {
                val reported = store.hasRateLimitBarrier(excludingId = item.id)
                store.markFailed(item.id, code, detail) to reported
            }
            if (marked) {
                errorLog.append(code, detail, item.platform)
                if (!alreadyReported) notifier.notifyFailed(item, code)
            }
            return
        }
        // Temp files are kept so "Retry" resumes from .part.
        if (store.markFailed(item.id, code, detail)) {
            errorLog.append(code, detail, item.platform)
            notifier.notifyFailed(item, code)
        }
    }

    private fun Exception.toErrorCode(): ErrorCode = when {
        this is SecurityException -> ErrorCode.STORAGE_PERMISSION_DENIED
        this is IOException && isNoSpace() -> ErrorCode.NO_SPACE
        else -> ErrorCode.UNKNOWN
    }

    companion object {
        /** Room gets byte counters every 5 s so an interrupted row still shows roughly where it stopped. */
        const val PERSIST_INTERVAL_MS = 5_000L

        private val HTTP_429 = Regex("""\b429\b""")
    }
}
