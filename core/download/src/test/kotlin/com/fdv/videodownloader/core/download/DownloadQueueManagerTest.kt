package com.fdv.videodownloader.core.download

import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.queue.DownloadQueueStore
import com.fdv.videodownloader.core.data.queue.QueuedDownload
import com.fdv.videodownloader.core.data.repository.UserPreferences
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.scheduler.EngineLock
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.SavedMedia
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.engine.EngineDownloadRequest
import com.fdv.videodownloader.core.engine.EngineUpdateResult
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadProgress
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The manager runs in `backgroundScope` (stands in for the application scope). `advanceUntilIdle()` ignores
 * background work, so the tests use `runCurrent()`, which runs every task due now, background included.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadQueueManagerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val store = FakeQueueStore()
    private val engine = FakeEngine()
    private val notifier = mockk<DownloadResultNotifier>(relaxed = true)
    private val launcher = mockk<DownloadServiceLauncher> { every { launch() } returns true }
    private val permissions = object : PermissionChecker {
        var storageMissing = false
        override fun isStoragePermissionMissing() = storageMissing
        override fun isNotificationPermissionMissing() = false
    }
    private val saver = mockk<MediaStoreSaver>().also {
        coEvery { it.save(any(), any(), any()) } answers { SavedMedia("content://media/1", "t.mp4", "video/mp4", 10) }
    }
    private val preferences = object : UserPreferencesRepository {
        override val preferences = flowOf(UserPreferences(null, false, false, maxConcurrentDownloads = 2))
        override suspend fun setLastChoice(choice: FormatChoice) = Unit
        override suspend fun setNotificationPermissionAsked() = Unit
        override suspend fun setStoragePermissionAsked() = Unit
    }

    private lateinit var tempFiles: TempFileStore

    private fun TestScope.manager(): DownloadQueueManager {
        tempFiles = TempFileStore(tmp.newFolder("downloads"))
        val io = StandardTestDispatcher(testScheduler)
        return DownloadQueueManager(
            store = store,
            engine = engine,
            saver = saver,
            tempFiles = tempFiles,
            errorLog = ErrorLogStore(File(tmp.root, "errors.log"), { "test" }, { null }, io),
            preferences = preferences,
            engineLock = EngineLock(),
            permissionChecker = permissions,
            notifier = notifier,
            serviceLauncher = launcher,
            clock = Clock.fixed(Instant.ofEpochMilli(1_000_000), ZoneOffset.UTC),
            scope = backgroundScope,
        )
    }

    private suspend fun TestScope.readyManager(): DownloadQueueManager = manager().also { it.reconcileOnStartup() }

    @Test
    fun `runs at most two downloads at once in FIFO order`() = runTest {
        store.add(1, 2, 3, 4)
        val m = readyManager()
        m.start()
        runCurrent()

        assertEquals(listOf(1L, 2L), engine.started)
        assertEquals(DownloadStatus.DOWNLOADING, store.status(1))
        assertEquals(DownloadStatus.DOWNLOADING, store.status(2))
        assertEquals(DownloadStatus.QUEUED, store.status(3))

        engine.finish(2, tmp.newFile("b.mp4"))
        runCurrent()
        assertEquals(DownloadStatus.COMPLETED, store.status(2))
        assertEquals(listOf(1L, 2L, 3L), engine.started)

        engine.finish(1, tmp.newFile("a.mp4"))
        runCurrent()
        assertEquals(listOf(1L, 2L, 3L, 4L), engine.started)
        assertEquals(2, m.runningDownloads.value.size)
        verify(exactly = 2) { notifier.notifyCompleted(any(), any()) }
    }

    @Test
    fun `nothing is claimed before startup reconciliation`() = runTest {
        store.add(1)
        val m = manager()
        m.start()
        runCurrent()
        assertTrue(engine.started.isEmpty())

        m.reconcileOnStartup()
        runCurrent()
        assertEquals(listOf(1L), engine.started)
    }

    @Test
    fun `after a restart running rows become INTERRUPTED and are not restarted`() = runTest {
        store.add(1, status = DownloadStatus.DOWNLOADING)
        store.add(2, status = DownloadStatus.PROCESSING)
        store.add(3)
        val m = manager()

        m.reconcileOnStartup()
        runCurrent()

        assertEquals(DownloadStatus.INTERRUPTED, store.status(1))
        assertEquals(DownloadStatus.INTERRUPTED, store.status(2))
        // Queued item kept, and nothing runs until the app starts the service.
        assertEquals(DownloadStatus.QUEUED, store.status(3))
        assertTrue(engine.started.isEmpty())

        m.resumeIfQueued()
        runCurrent()
        assertEquals(listOf(3L), engine.started)
    }

    @Test
    fun `cancel stops the engine, marks CANCELED, deletes temp files and frees the slot`() = runTest {
        store.add(1, 2, 3)
        val m = readyManager()
        m.start()
        runCurrent()
        val dir = tempFiles.dirFor(1).apply { mkdirs(); File(this, "x.part").writeText("p") }

        m.cancel(1)
        runCurrent()

        assertEquals(listOf(1L), engine.cancelled)
        assertEquals(DownloadStatus.CANCELED, store.status(1))
        assertFalse(dir.exists())
        assertEquals(listOf(1L, 2L, 3L), engine.started)
    }

    @Test
    fun `cancel completes even when the caller is cancelled while the process is stopping`() = runTest {
        // yt-dlp takes a while to die; meanwhile the user leaves the screen and viewModelScope is cancelled.
        engine.stopDelayMs = 1_000
        store.add(1)
        val m = readyManager()
        val idle = mutableListOf<Boolean>()
        backgroundScope.launch { m.idle.collect { idle += it } }
        m.start()
        runCurrent()
        tempFiles.dirFor(1).apply { mkdirs(); File(this, "x.part").writeText("p") }

        val caller = launch { m.cancel(1) }
        runCurrent()
        caller.cancel()
        advanceTimeBy(1_001)
        runCurrent()

        assertEquals(DownloadStatus.CANCELED, store.status(1))
        assertFalse(tempFiles.dirFor(1).exists())
        assertTrue(m.runningDownloads.value.isEmpty())
        assertEquals(true, idle.last())
    }

    @Test
    fun `isIdleNow sees queued rows and running jobs`() = runTest {
        val m = readyManager()
        assertTrue(m.isIdleNow())
        store.add(1)
        assertFalse(m.isIdleNow())
        m.start()
        runCurrent()
        assertFalse(m.isIdleNow())
        engine.finish(1, tmp.newFile("a.mp4"))
        runCurrent()
        assertTrue(m.isIdleNow())
    }

    @Test
    fun `cancel of a queued item never starts it`() = runTest {
        store.add(1, 2, 3)
        val m = readyManager()
        m.start()
        runCurrent()

        m.cancel(3)
        engine.finish(1, tmp.newFile("a.mp4"))
        runCurrent()

        assertEquals(DownloadStatus.CANCELED, store.status(3))
        assertEquals(listOf(1L, 2L), engine.started)
    }

    @Test
    fun `engine error marks FAILED with code, keeps temp files and notifies`() = runTest {
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        val dir = tempFiles.dirFor(1).apply { mkdirs(); File(this, "x.part").writeText("p") }

        engine.fail(1, FdvException(ErrorCode.NETWORK, "Connection reset"))
        runCurrent()

        assertEquals(DownloadStatus.FAILED, store.status(1))
        assertEquals(ErrorCode.NETWORK, store.rows.getValue(1).errorCode)
        assertTrue(dir.exists())
        verify { notifier.notifyFailed(any(), ErrorCode.NETWORK) }
        assertTrue(m.runningDownloads.value.isEmpty())
    }

    @Test
    fun `missing storage permission on Android 8-9 fails without calling the engine`() = runTest {
        permissions.storageMissing = true
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()

        assertEquals(DownloadStatus.FAILED, store.status(1))
        assertEquals(ErrorCode.STORAGE_PERMISSION_DENIED, store.rows.getValue(1).errorCode)
        assertTrue(engine.started.isEmpty())
    }

    @Test
    fun `cancel all cancels running and queued items`() = runTest {
        store.add(1, 2, 3)
        val m = readyManager()
        m.start()
        runCurrent()

        m.cancelAll()
        runCurrent()

        (1L..3L).forEach { assertEquals(DownloadStatus.CANCELED, store.status(it)) }
        assertEquals(listOf(1L, 2L), engine.started)
    }

    @Test
    fun `fgs timeout interrupts running items and pauses the queue until start`() = runTest {
        store.add(1, 2, 3)
        val m = readyManager()
        m.start()
        runCurrent()

        m.interruptAllForTimeout()
        runCurrent()

        assertEquals(DownloadStatus.INTERRUPTED, store.status(1))
        assertEquals(DownloadStatus.INTERRUPTED, store.status(2))
        assertEquals(DownloadStatus.QUEUED, store.status(3))
        assertEquals(listOf(1L, 2L), engine.started)

        m.start()
        runCurrent()
        assertEquals(listOf(1L, 2L, 3L), engine.started)
    }

    @Test
    fun `progress is exposed while running and idle becomes true at the end`() = runTest {
        store.add(1)
        val m = readyManager()
        val idle = mutableListOf<Boolean>()
        backgroundScope.launch { m.idle.collect { idle += it } }
        m.start()
        runCurrent()

        assertEquals(0.5f, m.progress.value.getValue(1).fraction)
        engine.finish(1, tmp.newFile("a.mp4"))
        runCurrent()

        assertTrue(m.progress.value.isEmpty())
        assertEquals(true, idle.last())
        assertTrue(false in idle)
    }
}

// ---- Fakes -----------------------------------------------------------------------------------

private fun item(id: Long) = DownloadItem(
    id = id, sourceUrl = "https://youtu.be/$id", platform = Platform.YOUTUBE, extractorKey = "Youtube", mediaId = "$id",
    title = "Video $id", uploader = null, thumbnailUrl = null, durationSeconds = 10, choice = FormatChoice.Video(720),
    status = DownloadStatus.QUEUED, downloadedBytes = null, totalBytes = null, contentUri = null, fileName = null,
    mimeType = null, fileSizeBytes = null, fileMissing = false, errorCode = null, createdAt = 0, startedAt = null,
    completedAt = null,
)

/** In-memory store with the same conditional transitions as DownloadItemDao. */
private class FakeQueueStore : DownloadQueueStore {
    data class Row(val item: DownloadItem, val status: DownloadStatus, val errorCode: ErrorCode? = null)

    val rows = sortedMapOf<Long, Row>()
    private val pending = MutableStateFlow(0)

    fun add(vararg ids: Long, status: DownloadStatus = DownloadStatus.QUEUED) {
        ids.forEach { rows[it] = Row(item(it), status) }
        refresh()
    }

    fun status(id: Long) = rows.getValue(id).status

    private fun refresh() {
        pending.value = rows.values.count { it.status.isPending }
    }

    private fun transition(id: Long, from: Set<DownloadStatus>, to: DownloadStatus, code: ErrorCode? = null): Boolean {
        val row = rows[id] ?: return false
        if (row.status !in from) return false
        rows[id] = row.copy(status = to, errorCode = code ?: row.errorCode)
        refresh()
        return true
    }

    private val running = setOf(DownloadStatus.DOWNLOADING, DownloadStatus.PROCESSING)

    override suspend fun reconcileAfterProcessStart(now: Long) {
        rows.keys.toList().forEach { transition(it, running, DownloadStatus.INTERRUPTED) }
    }

    override suspend fun nextQueued(): QueuedDownload? =
        rows.values.firstOrNull { it.status == DownloadStatus.QUEUED }?.let { QueuedDownload(it.item, it.item.sourceUrl) }

    override suspend fun claim(id: Long, now: Long) = transition(id, setOf(DownloadStatus.QUEUED), DownloadStatus.DOWNLOADING)
    override suspend fun markProcessing(id: Long) {
        transition(id, running, DownloadStatus.PROCESSING)
    }
    override suspend fun updateBytes(id: Long, downloadedBytes: Long?, totalBytes: Long?) = Unit
    override suspend fun markCompleted(id: Long, saved: SavedMedia, now: Long) = transition(id, running, DownloadStatus.COMPLETED)
    override suspend fun markFailed(id: Long, code: ErrorCode, detail: String?) = transition(id, running, DownloadStatus.FAILED, code)
    override suspend fun cancelIfQueued(id: Long) = transition(id, setOf(DownloadStatus.QUEUED), DownloadStatus.CANCELED)
    override suspend fun markCanceled(id: Long) = transition(id, running + DownloadStatus.QUEUED, DownloadStatus.CANCELED)
    override suspend fun cancelAllQueued() {
        rows.keys.toList().forEach { cancelIfQueued(it) }
    }
    override suspend fun markInterrupted(id: Long) = transition(id, running, DownloadStatus.INTERRUPTED)
    override suspend fun hasQueued() = rows.values.any { it.status == DownloadStatus.QUEUED }
    override fun observePendingCount(): Flow<Int> = pending
}

/** Each download suspends until the test calls [finish] or [fail]. */
private class FakeEngine : DownloadEngine {
    val started = mutableListOf<Long>()
    val cancelled = mutableListOf<Long>()

    /** Simulates the time the yt-dlp process needs to exit after being destroyed. */
    var stopDelayMs = 0L
    private val gates = mutableMapOf<Long, CompletableDeferred<Result<File>>>()

    private fun gate(id: Long) = gates.getOrPut(id) { CompletableDeferred() }

    fun finish(id: Long, file: File) {
        file.writeText("data")
        gate(id).complete(Result.success(file))
    }

    fun fail(id: Long, error: Throwable) {
        gate(id).complete(Result.failure(error))
    }

    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.READY)
    override suspend fun initialize() = Unit
    override suspend fun fetchInfo(url: String): MediaInfo = error("not used")
    override suspend fun version(): String? = null
    override suspend fun update(): EngineUpdateResult = EngineUpdateResult.UpToDate

    override fun download(request: EngineDownloadRequest): Flow<EngineDownloadEvent> = flow {
        val id = request.processId.removePrefix("dl-").toLong()
        started += id
        emit(EngineDownloadEvent.Progress(DownloadProgress(0.5f, 100, 1, 5, 10)))
        try {
            val result = gate(id).await()
            emit(EngineDownloadEvent.Finished(result.getOrThrow()))
        } catch (e: CancellationException) {
            cancelled += id
            if (stopDelayMs > 0) withContext(NonCancellable) { delay(stopDelayMs) }
            throw e
        }
    }
}
