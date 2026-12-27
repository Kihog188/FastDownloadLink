package com.fdv.videodownloader.core.download

import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.data.archive.ArchiveDownloader
import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.queue.DownloadQueueStore
import com.fdv.videodownloader.core.data.queue.QueuedDownload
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
import com.fdv.videodownloader.core.model.VideoContainer
import io.mockk.coEvery
import io.mockk.coVerify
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
    private val archives = FakeArchives()

    /** Files the limit classifier was asked about, and its answer. */
    private val classified = mutableListOf<String>()
    private var classification = ErrorCode.RATE_LIMITED
    private val notifier = mockk<DownloadResultNotifier>(relaxed = true)
    private val launcher = mockk<DownloadServiceLauncher> { every { launch() } returns true }
    private val permissions = object : PermissionChecker {
        var storageMissing = false
        override fun isStoragePermissionMissing() = storageMissing
        override fun isNotificationPermissionMissing() = false
    }
    private val saver = mockk<MediaStoreSaver>().also {
        coEvery { it.save(any(), any(), any(), any()) } answers {
            val file = firstArg<File>()
            saves += SaveCall(file, arg(3), file.readText())
            SavedMedia("content://media/1", "t.mp4", "video/mp4", 10)
        }
    }
    private val preferences = FakePreferences()

    private lateinit var tempFiles: TempFileStore
    private val converter = FakeConverter()
    private val storage = FakeStorage()
    private val logFile get() = File(tmp.root, "errors.log")

    /** Every saver.save call: file, nameExt and the file content at that moment. */
    private data class SaveCall(val file: File, val nameExt: String?, val content: String)
    private val saves = mutableListOf<SaveCall>()

    private fun TestScope.manager(): DownloadQueueManager {
        if (!::tempFiles.isInitialized) tempFiles = TempFileStore(tmp.newFolder("downloads"))
        val io = StandardTestDispatcher(testScheduler)
        val errorLog = ErrorLogStore(logFile, { "test" }, { null }, io)
        return DownloadQueueManager(
            store = store,
            engine = engine,
            archiveDownloader = archives,
            limitClassifier = { fileId -> classified += fileId; classification },
            saver = saver,
            tempFiles = tempFiles,
            conversionStep = ConversionStep(converter, storage, tempFiles, errorLog, preferences),
            errorLog = errorLog,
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

    // ---- Conversion ------------------------------------------------------------------------------

    private val converting = listOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PROCESSING)

    private fun unplayable() {
        converter.plan = { convertPlan(it) }
    }

    @Test
    fun `playable video never enters CONVERTING and is saved from done with its own extension`() = runTest {
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mp4"))
        runCurrent()

        assertEquals(
            listOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PROCESSING, DownloadStatus.COMPLETED),
            store.history.getValue(1),
        )
        assertEquals(1, converter.planned.size)
        assertTrue(converter.started.isEmpty())
        val save = saves.single()
        assertEquals("a.mp4", save.file.name)
        assertEquals("mp4", save.nameExt)
        assertFalse(tempFiles.dirFor(1).exists())
    }

    @Test
    fun `unplayable video is converted, only the mp4 is saved and the source is gone before saving`() = runTest {
        unplayable()
        store.add(1, choice = FormatChoice.Original)
        val m = readyManager()
        m.start()
        runCurrent()
        val source = tmp.newFile("clip.mkv")
        engine.finish(1, source)
        runCurrent()

        assertEquals(converting + listOf(DownloadStatus.CONVERTING, DownloadStatus.COMPLETED), store.history.getValue(1))
        val save = saves.single()
        assertEquals("converted.mp4", save.file.name)
        assertEquals("converted", save.content)
        // Name of the saved entry is derived with the source extension.
        assertEquals("mkv", save.nameExt)
        assertEquals(1, converter.finished.size)
        assertFalse(File(tempFiles.finishedDirFor(1), "clip.mkv").exists())
        assertFalse(tempFiles.dirFor(1).exists())
        verify(exactly = 1) { notifier.notifyCompleted(any(), any()) }
    }

    @Test
    fun `the source is deleted before the converted file is published`() = runTest {
        unplayable()
        store.add(1)
        coEvery { saver.save(any(), any(), any(), any()) } answers {
            // Only the converted file is left in the temp dir at this point.
            assertEquals(listOf("converted.mp4"), tempFiles.finishedDirFor(1).list()!!.toList())
            SavedMedia("content://media/1", "t.mp4", "video/mp4", 10)
        }
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.webm"))
        runCurrent()
        assertEquals(DownloadStatus.COMPLETED, store.status(1))
    }

    @Test
    fun `progress while converting is determinate and has no speed`() = runTest {
        unplayable()
        converter.gate = CompletableDeferred()
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mp4"))
        runCurrent()

        assertEquals(DownloadStatus.CONVERTING, store.status(1))
        val running = m.runningDownloads.value.getValue(1)
        assertFalse(running.processing)
        assertEquals(0.45f, running.progress?.fraction)
        assertEquals(null, running.progress?.bytesPerSecond)
        assertEquals(null, running.progress?.etaSeconds)
        // Byte counters of the download are kept.
        assertEquals(10L, running.progress?.totalBytes)
        assertFalse(m.isIdleNow())
    }

    @Test
    fun `failed conversion saves the source and completes without a failure notification`() = runTest {
        unplayable()
        converter.gate = CompletableDeferred(Result.failure(FakeConverter.exitFailure(1)))
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mkv"))
        runCurrent()

        assertEquals(converting + listOf(DownloadStatus.CONVERTING, DownloadStatus.COMPLETED), store.history.getValue(1))
        val save = saves.single()
        assertEquals("a.mkv", save.file.name)
        assertEquals("data", save.content)
        verify(exactly = 1) { notifier.notifyCompleted(any(), any()) }
        verify(exactly = 0) { notifier.notifyFailed(any(), any()) }
        assertEquals(null, store.rows.getValue(1).errorCode)
        assertTrue(logFile.readText().contains("exit=1"))
        assertFalse(tempFiles.dirFor(1).exists())
    }

    @Test
    fun `not enough space skips ffmpeg and saves the source`() = runTest {
        unplayable()
        storage.free = 20L * 1024 * 1024
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mkv"))
        runCurrent()

        assertTrue(converter.started.isEmpty())
        assertEquals(converting + listOf(DownloadStatus.CONVERTING, DownloadStatus.COMPLETED), store.history.getValue(1))
        assertEquals("a.mkv", saves.single().file.name)
        assertTrue(logFile.readText().contains("no space"))
    }

    @Test
    fun `audio choices are never probed`() = runTest {
        unplayable()
        store.add(1, choice = FormatChoice.Audio(com.fdv.videodownloader.core.model.AudioContainer.M4A))
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.m4a"))
        runCurrent()

        assertTrue(converter.planned.isEmpty())
        assertFalse(DownloadStatus.CONVERTING in store.history.getValue(1))
        assertEquals(DownloadStatus.COMPLETED, store.status(1))
    }

    @Test
    fun `a converting item keeps its slot`() = runTest {
        unplayable()
        converter.gate = CompletableDeferred()
        store.add(1, 2, 3)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mp4"))
        engine.finish(2, tmp.newFile("b.mp4"))
        runCurrent()

        assertEquals(DownloadStatus.CONVERTING, store.status(1))
        assertEquals(DownloadStatus.CONVERTING, store.status(2))
        assertEquals(DownloadStatus.QUEUED, store.status(3))
        assertEquals(listOf(1L, 2L), engine.started)
        // One ffmpeg at a time: the second item waits for the first.
        assertEquals(1, converter.started.size)

        converter.gate!!.complete(Result.success(Unit))
        runCurrent()
        assertEquals(DownloadStatus.COMPLETED, store.status(1))
        assertEquals(DownloadStatus.COMPLETED, store.status(2))
        assertEquals(listOf(1L, 2L, 3L), engine.started)
    }

    @Test
    fun `cancel while converting stops ffmpeg, deletes temp files and saves nothing`() = runTest {
        unplayable()
        converter.gate = CompletableDeferred()
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mkv"))
        runCurrent()
        assertEquals(DownloadStatus.CONVERTING, store.status(1))

        m.cancel(1)
        runCurrent()

        assertEquals(1, converter.cancelled.size)
        assertEquals(DownloadStatus.CANCELED, store.status(1))
        assertFalse(tempFiles.dirFor(1).exists())
        assertTrue(saves.isEmpty())
        assertTrue(m.runningDownloads.value.isEmpty())
    }

    @Test
    fun `cancel all and remove also stop a conversion`() = runTest {
        unplayable()
        converter.gate = CompletableDeferred()
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mkv"))
        runCurrent()

        m.cancelAll()
        runCurrent()

        assertEquals(1, converter.cancelled.size)
        assertEquals(DownloadStatus.CANCELED, store.status(1))
        assertFalse(tempFiles.dirFor(1).exists())
        assertTrue(saves.isEmpty())
    }

    @Test
    fun `timeout while converting interrupts, keeps the download and retry converts again without downloading`() = runTest {
        unplayable()
        converter.gate = CompletableDeferred()
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mkv"))
        runCurrent()

        m.interruptAllForTimeout()
        runCurrent()

        assertEquals(DownloadStatus.INTERRUPTED, store.status(1))
        assertEquals(1, converter.cancelled.size)
        assertEquals("a.mkv", tempFiles.finishedFile(1)?.name)
        assertFalse(tempFiles.conversionDirFor(1).exists())

        // Retry: the finished download is reused.
        converter.gate = null
        store.requeue(1)
        m.start()
        runCurrent()

        assertEquals(listOf(1L), engine.started)
        assertEquals(2, converter.started.size)
        assertEquals(DownloadStatus.COMPLETED, store.status(1))
        assertEquals("converted.mp4", saves.single().file.name)
        assertEquals("mkv", saves.single().nameExt)
    }

    @Test
    fun `after a restart a converting row is interrupted and retry skips the download`() = runTest {
        unplayable()
        store.add(1, status = DownloadStatus.CONVERTING)
        tempFiles = TempFileStore(tmp.newFolder("downloads"))
        File(tempFiles.finishedDirFor(1).apply { mkdirs() }, "a.mkv").writeText("data")
        File(tempFiles.conversionDirFor(1).apply { mkdirs() }, "converted.mp4").writeText("partial")
        val m = manager()

        m.reconcileOnStartup()
        runCurrent()
        assertEquals(DownloadStatus.INTERRUPTED, store.status(1))

        store.requeue(1)
        m.start()
        runCurrent()

        assertTrue(engine.started.isEmpty())
        assertEquals(1, converter.started.size)
        assertEquals(DownloadStatus.COMPLETED, store.status(1))
    }

    // ---- Archives, container and saved link info -----------------------------------------------------

    @Test
    fun `an archive skips the engine and the conversion and is saved under its own name`() = runTest {
        unplayable()
        coEvery { saver.saveArchive(any(), any(), any()) } returns SavedMedia("content://d/1", "Sample.part1.rar", "application/vnd.rar", 4)
        store.addArchive(1, "Sample.part1.rar", "RAR", totalBytes = 4)
        val m = readyManager()
        m.start()
        runCurrent()
        val call = archives.calls.single()
        assertEquals("1", call.fileId)
        assertEquals(4L, call.expectedBytes)
        assertEquals(tempFiles.dirFor(1), call.dir)
        assertEquals(0.5f, m.progress.value.getValue(1).fraction)

        archives.finish(1, tmp.newFile("archive.bin"))
        runCurrent()

        assertEquals(DownloadStatus.COMPLETED, store.status(1))
        assertFalse(DownloadStatus.CONVERTING in store.history.getValue(1))
        assertTrue(engine.started.isEmpty())
        assertTrue(converter.planned.isEmpty())
        coVerify(exactly = 1) { saver.saveArchive(match { it.name == "archive.bin" }, "Sample.part1.rar", "RAR") }
        assertTrue(saves.isEmpty())
        assertFalse(tempFiles.dirFor(1).exists())
    }

    @Test
    fun `an archive that could not be saved is not downloaded again`() = runTest {
        coEvery { saver.saveArchive(any(), any(), any()) } throws FdvException(ErrorCode.NO_SPACE, "full")
        store.addArchive(1, "Sample.zip", "ZIP", totalBytes = 4)
        val m = readyManager()
        m.start()
        runCurrent()
        archives.finish(1, tmp.newFile("archive.bin"))
        runCurrent()
        assertEquals(ErrorCode.NO_SPACE, store.rows.getValue(1).errorCode)

        coEvery { saver.saveArchive(any(), any(), any()) } returns SavedMedia("content://d/1", "Sample.zip", "application/zip", 4)
        store.requeue(1)
        m.start()
        runCurrent()
        assertEquals(1, archives.calls.size)
        assertEquals(DownloadStatus.COMPLETED, store.status(1))
    }

    @Test
    fun `cancelling an archive stops the transfer and deletes its files`() = runTest {
        store.addArchive(1, "Sample.zip", "ZIP", totalBytes = 4)
        val m = readyManager()
        m.start()
        runCurrent()
        val dir = tempFiles.dirFor(1).apply { mkdirs(); File(this, "archive.part").writeText("p") }
        m.cancel(1)
        runCurrent()
        assertEquals(listOf("1"), archives.cancelled)
        assertEquals(DownloadStatus.CANCELED, store.status(1))
        assertFalse(dir.exists())
    }

    @Test
    fun `the engine gets the container stored with the row`() = runTest {
        store.add(1)
        store.add(2)
        store.rows[2] = store.rows.getValue(2).let { it.copy(item = it.item.copy(videoContainer = VideoContainer.MKV)) }
        val m = readyManager()
        m.start()
        runCurrent()
        assertEquals(listOf(VideoContainer.MP4, VideoContainer.MKV), engine.requests.map { it.container })
    }

    @Test
    fun `saved link info is discarded when a row is completed or canceled, not when it failed`() = runTest {
        store.add(1, 2, 3, 4)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.fail(1, FdvException(ErrorCode.NETWORK, "x"))
        runCurrent()
        assertTrue(store.discarded.isEmpty())
        engine.finish(2, tmp.newFile("b.mp4"))
        runCurrent()
        assertEquals(listOf(2L), store.discarded)
        m.cancel(3)
        runCurrent()
        assertEquals(listOf(2L, 3L), store.discarded)
    }

    @Test
    fun `turning conversions off while converting saves the source`() = runTest {
        unplayable()
        converter.gate = CompletableDeferred()
        store.add(1)
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mkv"))
        runCurrent()
        assertEquals(DownloadStatus.CONVERTING, store.status(1))

        preferences.setAutoConvert(false)
        runCurrent()

        assertEquals(DownloadStatus.COMPLETED, store.status(1))
        assertEquals("a.mkv", saves.single().file.name)
        assertEquals("data", saves.single().content)
        verify(exactly = 0) { notifier.notifyFailed(any(), any()) }
    }

    @Test
    fun `retry after a failed save does not download again`() = runTest {
        store.add(1)
        coEvery { saver.save(any(), any(), any(), any()) } throws FdvException(ErrorCode.NO_SPACE, "full")
        val m = readyManager()
        m.start()
        runCurrent()
        engine.finish(1, tmp.newFile("a.mp4"))
        runCurrent()
        assertEquals(DownloadStatus.FAILED, store.status(1))
        assertEquals("a.mp4", tempFiles.finishedFile(1)?.name)

        coEvery { saver.save(any(), any(), any(), any()) } answers { SavedMedia("content://media/1", "t.mp4", "video/mp4", 10) }
        store.requeue(1)
        m.start()
        runCurrent()

        assertEquals(listOf(1L), engine.started)
        assertEquals(DownloadStatus.COMPLETED, store.status(1))
    }
}

// ---- Rate limit barrier ----------------------------------------------------------------------

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadQueueManagerRateLimitTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val store = FakeQueueStore()
    private val engine = FakeEngine()
    private val archives = FakeArchives()

    /** Files the limit classifier was asked about, and its answer. */
    private val classified = mutableListOf<String>()
    private var classification = ErrorCode.RATE_LIMITED
    private val notifier = mockk<DownloadResultNotifier>(relaxed = true)
    private val launcher = mockk<DownloadServiceLauncher> { every { launch() } returns true }
    private val saver = mockk<MediaStoreSaver>().also {
        coEvery { it.save(any(), any(), any(), any()) } answers { SavedMedia("content://media/1", "t.mp4", "video/mp4", 10) }
    }
    private val preferences = FakePreferences()

    private fun TestScope.readyManager(): DownloadQueueManager {
        val io = StandardTestDispatcher(testScheduler)
        val tempFiles = TempFileStore(tmp.newFolder())
        val errorLog = ErrorLogStore(File(tmp.root, "errors.log"), { "test" }, { null }, io)
        return DownloadQueueManager(
            store = store,
            engine = engine,
            archiveDownloader = archives,
            limitClassifier = { fileId -> classified += fileId; classification },
            saver = saver,
            tempFiles = tempFiles,
            conversionStep = ConversionStep(FakeConverter(), FakeStorage(), tempFiles, errorLog, preferences),
            errorLog = errorLog,
            preferences = preferences,
            engineLock = EngineLock(),
            permissionChecker = object : PermissionChecker {
                override fun isStoragePermissionMissing() = false
                override fun isNotificationPermissionMissing() = false
            },
            notifier = notifier,
            serviceLauncher = launcher,
            clock = Clock.fixed(Instant.ofEpochMilli(1_000_000), ZoneOffset.UTC),
            scope = backgroundScope,
        )
    }

    private fun rateLimited() = FdvException(ErrorCode.RATE_LIMITED, "HTTP Error 429")

    @Test
    fun `pixeldrain requests carry rate limit signals, others do not`() = runTest {
        store.add(1, platform = Platform.PIXELDRAIN)
        store.add(2)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        assertEquals(true, engine.requests.single { it.processId == "dl-1" }.rateLimitSignals)
        assertEquals(false, engine.requests.single { it.processId == "dl-2" }.rateLimitSignals)
        assertEquals(true, engine.requests.single { it.processId == "dl-1" }.directFile)
        assertEquals(false, engine.requests.single { it.processId == "dl-2" }.directFile)
    }

    @Test
    fun `a rate limited pixeldrain row holds back pixeldrain rows while other platforms keep running`() = runTest {
        store.add(1, platform = Platform.PIXELDRAIN)
        store.add(2, 3, platform = Platform.PIXELDRAIN)
        store.add(4)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        assertEquals(listOf(1L, 2L), engine.started)

        engine.fail(1, rateLimited())
        runCurrent()
        assertEquals(DownloadStatus.FAILED, store.status(1))
        // Slot freed: the YouTube row runs, Pixeldrain row 3 waits.
        assertEquals(listOf(1L, 2L, 4L), engine.started)
        assertEquals(DownloadStatus.QUEUED, store.status(3))

        // The running Pixeldrain row is not stopped and its completion does not release row 3.
        engine.finish(2, tmp.newFile("b.mp4"))
        engine.finish(4, tmp.newFile("d.mp4"))
        runCurrent()
        assertEquals(DownloadStatus.COMPLETED, store.status(2))
        assertEquals(DownloadStatus.QUEUED, store.status(3))
        assertEquals(listOf(1L, 2L, 4L), engine.started)
        assertTrue(m.isIdleNow())
    }

    private fun forbidden() = FdvException(ErrorCode.RATE_LIMITED, "ERROR: HTTP Error 403: Forbidden")

    @Test
    fun `a locked file does not hold back the others, also after a restart`() = runTest {
        classification = ErrorCode.FILE_LOCKED
        store.add(1, 2, 3, 4, platform = Platform.PIXELDRAIN)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        engine.fail(1, forbidden())
        runCurrent()
        assertEquals(listOf("1"), classified)
        assertEquals(ErrorCode.FILE_LOCKED, store.rows.getValue(1).errorCode)
        assertEquals(listOf(1L, 2L, 3L), engine.started)
        verify(exactly = 1) { notifier.notifyFailed(any(), ErrorCode.FILE_LOCKED) }
        m.interruptAllForTimeout()

        // A new manager on the same store stands for a restarted app.
        val restarted = readyManager()
        restarted.reconcileOnStartup()
        restarted.resumeIfQueued()
        runCurrent()
        assertEquals(listOf(1L, 2L, 3L, 4L), engine.started)
    }

    @Test
    fun `an unclear refusal counts as a limit`() = runTest {
        store.add(1, 2, 3, platform = Platform.PIXELDRAIN)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        engine.fail(1, forbidden())
        runCurrent()
        assertEquals(listOf("1"), classified)
        assertEquals(ErrorCode.RATE_LIMITED, store.rows.getValue(1).errorCode)
        assertEquals(DownloadStatus.QUEUED, store.status(3))
    }

    @Test
    fun `http 429 and archives are not classified again`() = runTest {
        classification = ErrorCode.FILE_LOCKED
        store.add(1, platform = Platform.PIXELDRAIN)
        store.addArchive(2, "Sample.zip", "ZIP", totalBytes = 4)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        engine.fail(1, rateLimited())
        archives.fail(2, FdvException(ErrorCode.RATE_LIMITED, "http=403 value=transfer_limit_exceeded"))
        runCurrent()
        assertTrue(classified.isEmpty())
        assertEquals(ErrorCode.RATE_LIMITED, store.rows.getValue(1).errorCode)
        assertEquals(ErrorCode.RATE_LIMITED, store.rows.getValue(2).errorCode)
    }

    @Test
    fun `retry lifts the barrier and pixeldrain rows continue in order`() = runTest {
        store.add(1, status = DownloadStatus.FAILED, platform = Platform.PIXELDRAIN, errorCode = ErrorCode.RATE_LIMITED)
        store.add(2, 3, platform = Platform.PIXELDRAIN)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        assertTrue(engine.started.isEmpty())

        store.requeueRateLimited()
        m.start()
        runCurrent()
        assertEquals(listOf(1L, 2L), engine.started)
    }

    @Test
    fun `deleting the limited row lets the queue continue`() = runTest {
        store.add(1, status = DownloadStatus.FAILED, platform = Platform.PIXELDRAIN, errorCode = ErrorCode.RATE_LIMITED)
        store.add(2, platform = Platform.PIXELDRAIN)
        val m = readyManager()
        m.reconcileOnStartup()
        store.delete(1)
        m.resumeIfQueued()
        runCurrent()
        assertEquals(listOf(2L), engine.started)
    }

    @Test
    fun `two rows limited at once give a single failed notification`() = runTest {
        store.add(1, 2, platform = Platform.PIXELDRAIN)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        engine.fail(1, rateLimited())
        runCurrent()
        engine.fail(2, rateLimited())
        runCurrent()
        assertEquals(DownloadStatus.FAILED, store.status(2))
        verify(exactly = 1) { notifier.notifyFailed(any(), ErrorCode.RATE_LIMITED) }
    }

    @Test
    fun `two rows limited concurrently give a single failed notification`() = runTest {
        store.add(1, 2, platform = Platform.PIXELDRAIN)
        store.barrierCheckDelayMs = 100
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        assertEquals(listOf(1L, 2L), engine.started)

        engine.fail(1, rateLimited())
        engine.fail(2, rateLimited())
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(DownloadStatus.FAILED, store.status(1))
        assertEquals(DownloadStatus.FAILED, store.status(2))
        verify(exactly = 1) { notifier.notifyFailed(any(), ErrorCode.RATE_LIMITED) }
    }

    @Test
    fun `other failures of pixeldrain rows still notify each time`() = runTest {
        store.add(1, 2, platform = Platform.PIXELDRAIN)
        val m = readyManager()
        m.reconcileOnStartup()
        m.start()
        runCurrent()
        engine.fail(1, FdvException(ErrorCode.NETWORK, "x"))
        engine.fail(2, FdvException(ErrorCode.NETWORK, "x"))
        runCurrent()
        verify(exactly = 2) { notifier.notifyFailed(any(), ErrorCode.NETWORK) }
    }

    @Test
    fun `barrier survives a new manager on the same store and the service goes idle`() = runTest {
        store.add(1, status = DownloadStatus.FAILED, platform = Platform.PIXELDRAIN, errorCode = ErrorCode.RATE_LIMITED)
        store.add(2, platform = Platform.PIXELDRAIN)
        val m = readyManager()
        m.reconcileOnStartup()
        val idle = mutableListOf<Boolean>()
        backgroundScope.launch { m.idle.collect { idle += it } }
        m.resumeIfQueued()
        runCurrent()
        // Nothing runnable: the service is not started for held-back rows.
        verify(exactly = 0) { launcher.launch() }
        assertTrue(engine.started.isEmpty())
        assertEquals(true, idle.last())
        assertTrue(m.isIdleNow())
    }
}

// ---- Fakes -----------------------------------------------------------------------------------

internal fun item(id: Long, platform: Platform = Platform.YOUTUBE, choice: FormatChoice = FormatChoice.Video(720)) = DownloadItem(
    id = id, sourceUrl = "https://youtu.be/$id", platform = platform, extractorKey = "Youtube", mediaId = "$id",
    title = "Video $id", uploader = null, thumbnailUrl = null, durationSeconds = 10, choice = choice,
    status = DownloadStatus.QUEUED, downloadedBytes = null, totalBytes = null, contentUri = null, fileName = null,
    mimeType = null, fileSizeBytes = null, fileMissing = false, errorCode = null, createdAt = 0, startedAt = null,
    completedAt = null,
)

/** In-memory store with the same conditional transitions as DownloadItemDao. */
internal class FakeQueueStore : DownloadQueueStore {
    data class Row(val item: DownloadItem, val status: DownloadStatus, val errorCode: ErrorCode? = null)

    val rows = sortedMapOf<Long, Row>()
    private val pending = MutableStateFlow(0)

    /** Every status a row went through, in order, starting with the status it was added with. */
    val history = mutableMapOf<Long, MutableList<DownloadStatus>>()

    fun add(
        vararg ids: Long,
        status: DownloadStatus = DownloadStatus.QUEUED,
        platform: Platform = Platform.YOUTUBE,
        errorCode: ErrorCode? = null,
        choice: FormatChoice = FormatChoice.Video(720),
    ) {
        ids.forEach {
            rows[it] = Row(item(it, platform, choice), status, errorCode)
            history[it] = mutableListOf(status)
        }
        refresh()
    }

    fun addArchive(id: Long, name: String, type: String, totalBytes: Long?) {
        add(id, platform = Platform.PIXELDRAIN, choice = FormatChoice.Original)
        rows[id] = rows.getValue(id).let { it.copy(item = it.item.copy(title = name, archiveType = type, totalBytes = totalBytes)) }
    }

    /** Rows whose saved link info was discarded, in order. */
    val discarded = mutableListOf<Long>()

    override suspend fun discardSavedInfo(id: Long) {
        discarded += id
    }

    fun status(id: Long) = rows.getValue(id).status

    /** Same effect as DownloadItemDao.requeue ("Retry"). */
    fun requeue(id: Long) {
        transition(id, setOf(DownloadStatus.FAILED, DownloadStatus.CANCELED, DownloadStatus.INTERRUPTED), DownloadStatus.QUEUED)
    }

    /** Same effect as DownloadItemDao.requeueRateLimited. */
    fun requeueRateLimited() {
        rows.entries.filter { it.value.isBarrier() }.forEach { (id, row) ->
            rows[id] = row.copy(status = DownloadStatus.QUEUED, errorCode = null)
        }
        refresh()
    }

    fun delete(id: Long) {
        rows.remove(id)
        refresh()
    }

    private fun Row.isBarrier() =
        item.platform == Platform.PIXELDRAIN && status == DownloadStatus.FAILED && errorCode == ErrorCode.RATE_LIMITED

    /** Mirrors DownloadItemDao.PIXELDRAIN_BLOCKED. */
    private fun Row.blocked() = item.platform == Platform.PIXELDRAIN && rows.values.any { it.isBarrier() }

    private fun Row.runnableQueued() = status == DownloadStatus.QUEUED && !blocked()

    private fun refresh() {
        pending.value = rows.values.count { it.status.isRunning || it.runnableQueued() }
    }

    private fun transition(id: Long, from: Set<DownloadStatus>, to: DownloadStatus, code: ErrorCode? = null): Boolean {
        val row = rows[id] ?: return false
        if (row.status !in from) return false
        rows[id] = row.copy(status = to, errorCode = code ?: row.errorCode)
        history.getOrPut(id) { mutableListOf() } += to
        refresh()
        return true
    }

    /** Mirrors DownloadItemDao.RUNNING. */
    private val running = setOf(DownloadStatus.DOWNLOADING, DownloadStatus.PROCESSING, DownloadStatus.CONVERTING)

    override suspend fun reconcileAfterProcessStart(now: Long) {
        rows.keys.toList().forEach { transition(it, running, DownloadStatus.INTERRUPTED) }
    }

    override suspend fun nextQueued(): QueuedDownload? =
        rows.values.firstOrNull { it.runnableQueued() }?.let { QueuedDownload(it.item, it.item.sourceUrl) }

    override suspend fun claim(id: Long, now: Long): Boolean {
        if (rows[id]?.blocked() == true) return false
        return transition(id, setOf(DownloadStatus.QUEUED), DownloadStatus.DOWNLOADING)
    }
    override suspend fun markProcessing(id: Long) {
        transition(id, setOf(DownloadStatus.DOWNLOADING, DownloadStatus.PROCESSING), DownloadStatus.PROCESSING)
    }
    override suspend fun markConverting(id: Long) {
        transition(id, running, DownloadStatus.CONVERTING)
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
    override suspend fun hasRunnableQueued() = rows.values.any { it.runnableQueued() }
    override fun observeRunnablePendingCount(): Flow<Int> = pending
    /** > 0 lets two failing jobs interleave between the barrier check and markFailed. */
    var barrierCheckDelayMs = 0L

    override suspend fun hasRateLimitBarrier(excludingId: Long): Boolean {
        val found = rows.any { (id, row) -> id != excludingId && row.isBarrier() }
        if (barrierCheckDelayMs > 0) delay(barrierCheckDelayMs)
        return found
    }
}

/** Each download suspends until the test calls [finish] or [fail]. */
internal class FakeArchives : ArchiveDownloader {
    data class Call(val url: String, val fileId: String, val expectedBytes: Long?, val dir: File)

    val calls = mutableListOf<Call>()
    val cancelled = mutableListOf<String>()
    private val gates = mutableMapOf<String, CompletableDeferred<Result<File>>>()

    private fun gate(id: String) = gates.getOrPut(id) { CompletableDeferred() }

    fun finish(id: Long, file: File) {
        file.writeText("data")
        gate("$id").complete(Result.success(file))
    }

    fun fail(id: Long, error: Throwable) {
        gate("$id").complete(Result.failure(error))
    }

    override fun download(url: String, fileId: String, expectedBytes: Long?, dir: File): Flow<EngineDownloadEvent> = flow {
        calls += Call(url, fileId, expectedBytes, dir)
        emit(EngineDownloadEvent.Progress(DownloadProgress(0.5f, 100, 1, 5, 10)))
        try {
            emit(EngineDownloadEvent.Finished(gate(fileId).await().getOrThrow()))
        } catch (e: CancellationException) {
            cancelled += fileId
            throw e
        }
    }
}

/** Each download suspends until the test calls [finish] or [fail]. */
internal class FakeEngine : DownloadEngine {
    val started = mutableListOf<Long>()
    val requests = mutableListOf<EngineDownloadRequest>()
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
        requests += request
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
