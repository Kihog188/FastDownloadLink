package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.repository.UserPreferences
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.storage.SpaceNeed
import com.fdv.videodownloader.core.data.storage.StorageInfo
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class EnqueueAndUpdateUseCaseTest {

    private val info = MediaInfo("vid", "Youtube", "u", Platform.YOUTUBE, "Title", null, null, 60, emptyList())
    private val link = LinkParseResult.Valid("https://youtu.be/vid?si=x", "https://youtu.be/vid", Platform.YOUTUBE)
    private val choice = FormatChoice.Video(720)

    private val repository = mockk<DownloadRepository>(relaxed = true)
    private val settings = MutableStateFlow(UserPreferences(null, false, false, maxConcurrentDownloads = 2))
    private val preferences = mockk<UserPreferencesRepository>(relaxed = true) { every { preferences } returns settings }
    private var free = Long.MAX_VALUE
    private val storage = object : StorageInfo {
        override fun freeBytes() = free
        override fun fits(need: SpaceNeed) = need.fitsIn(free, free, sameVolume = true)
    }
    private val scheduler = mockk<DownloadScheduler>(relaxed = true)
    private val errorLog = mockk<ErrorLogStore>(relaxed = true)
    private val enqueue = EnqueueDownloadUseCase(repository, preferences, storage, scheduler, errorLog)

    private fun completedItem(itemId: Long) = mockk<DownloadItem> { every { id } returns itemId }

    @Test
    fun `unexpected insert failure is logged and becomes UNKNOWN`() = runTest {
        coEvery { repository.findCompletedDuplicate(info, choice) } returns null
        free = 1_000
        coEvery { repository.enqueue(any(), any(), any(), any(), any(), any()) } throws IllegalStateException("disk I/O error")

        val error = runCatching { enqueue(info, link, choice, estimatedBytes = 10, force = false) }.exceptionOrNull()

        assertEquals(ErrorCode.UNKNOWN, (error as FdvException).code)
        coVerify { errorLog.append(ErrorCode.UNKNOWN, match { it!!.contains("IllegalStateException") }, Platform.YOUTUBE) }
        verify(exactly = 0) { scheduler.start() }
    }

    /** The engine looks up the info saved by the preview under this exact URL. */
    @Test
    fun `queued url is the one the preview was fetched with`() = runTest {
        val pasted = ParseLinkUseCase()("https://youtu.be/abc?t=30&si=XyZ#comments", fromShare = false) as LinkParseResult.Valid
        val queuedUrl = slot<String>()
        coEvery { repository.findCompletedDuplicate(info, choice) } returns null
        coEvery { repository.enqueue(any(), any(), capture(queuedUrl), any(), any(), any()) } returns 7

        enqueue(info, pasted, choice, estimatedBytes = null, force = false)

        assertEquals(LinkTarget.Engine(queuedUrl.captured), pasted.target)
    }

    @Test
    fun `enqueues, saves choice and starts the queue`() = runTest {
        coEvery { repository.findCompletedDuplicate(info, choice) } returns null
        free = 1_000
        coEvery { repository.enqueue(info, link.sourceUrl, link.normalizedUrl, choice, null) } returns 7

        val result = enqueue(info, link, choice, estimatedBytes = 500, force = false)

        assertEquals(EnqueueResult.Enqueued(7), result)
        coVerify { preferences.setLastChoice(choice) }
        verify { scheduler.start() }
    }

    @Test
    fun `file host items store the canonical page and hand the file url to the engine`() = runTest {
        val pixeldrain = info.copy(
            id = "AbCd1234", extractorKey = "Pixeldrain", platform = Platform.PIXELDRAIN, fileSizeBytes = 900,
            canonicalUrl = "https://pixeldrain.com/u/AbCd1234", engineUrl = "https://pixeldrain.com/api/file/AbCd1234",
        )
        val pixeldrainLink = LinkParseResult.Valid("https://pixeldrain.com/api/file/AbCd1234?download", "https://pixeldrain.com/u/AbCd1234", Platform.PIXELDRAIN)
        coEvery { repository.findCompletedDuplicate(pixeldrain, FormatChoice.Original) } returns null
        free = 1_800
        coEvery { repository.enqueue(any(), any(), any(), any(), any(), any()) } returns 4

        enqueue(pixeldrain, pixeldrainLink, FormatChoice.Original, estimatedBytes = 900, force = false)

        coVerify {
            repository.enqueue(
                pixeldrain,
                "https://pixeldrain.com/u/AbCd1234",
                "https://pixeldrain.com/api/file/AbCd1234",
                FormatChoice.Original,
                null,
            )
        }
        coVerify { preferences.setLastChoice(FormatChoice.Original) }
    }

    @Test
    fun `a known size must fit twice, unknown size is allowed`() = runTest {
        coEvery { repository.findCompletedDuplicate(any(), any()) } returns null
        free = 100
        assertEquals(EnqueueResult.NotEnoughSpace, enqueue.precheck(info, FormatChoice.Original, 51, force = false))
        assertEquals(null, enqueue.precheck(info, FormatChoice.Original, 50, force = false))
        assertEquals(null, enqueue.precheck(info, FormatChoice.Original, null, force = false))
    }

    @Test
    fun `an archive does not replace the last choice`() = runTest {
        val archive = info.copy(title = "Sample.zip", archiveType = "ZIP")
        coEvery { repository.findCompletedDuplicate(any(), any()) } returns null
        enqueue(archive, link, FormatChoice.Original, estimatedBytes = 10, force = false)
        coVerify(exactly = 0) { preferences.setLastChoice(any()) }
        coVerify { repository.enqueue(archive, any(), any(), FormatChoice.Original, null, any()) }
    }

    @Test
    fun `the row gets the container that is set when it is added`() = runTest {
        coEvery { repository.findCompletedDuplicate(any(), any()) } returns null
        enqueue(info, link, choice, estimatedBytes = 10, force = false)
        settings.update { it.copy(videoContainer = VideoContainer.MKV) }
        enqueue(info, link, choice, estimatedBytes = 10, force = true)
        coVerifyOrder {
            repository.enqueue(info, any(), any(), choice, null, VideoContainer.MP4)
            repository.enqueue(info, any(), any(), choice, null, VideoContainer.MKV)
        }
    }

    @Test
    fun `duplicate with existing file is reported unless forced`() = runTest {
        val existing = completedItem(3)
        coEvery { repository.findCompletedDuplicate(info, choice) } returns existing
        free = Long.MAX_VALUE
        coEvery { repository.enqueue(any(), any(), any(), any(), any(), any()) } returns 8

        assertEquals(EnqueueResult.AlreadyDownloaded(3), enqueue(info, link, choice, null, force = false))
        coVerify(exactly = 0) { repository.enqueue(any(), any(), any(), any(), any(), any()) }

        assertEquals(EnqueueResult.Enqueued(8), enqueue(info, link, choice, null, force = true))
    }

    @Test
    fun `not enough space inserts nothing`() = runTest {
        coEvery { repository.findCompletedDuplicate(info, choice) } returns null
        free = 100

        assertEquals(EnqueueResult.NotEnoughSpace, enqueue(info, link, choice, estimatedBytes = 51, force = false))
        coVerify(exactly = 0) { repository.enqueue(any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { scheduler.start() }
    }

    @Test
    fun `unknown estimate never blocks`() = runTest {
        coEvery { repository.findCompletedDuplicate(info, choice) } returns null
        free = 0
        coEvery { repository.enqueue(any(), any(), any(), any(), any(), any()) } returns 1
        assertEquals(EnqueueResult.Enqueued(1), enqueue(info, link, choice, estimatedBytes = null, force = false))
    }

    @Test
    fun `initial error inserts a failed row without checks and without starting`() = runTest {
        coEvery {
            repository.enqueue(info, link.sourceUrl, link.normalizedUrl, choice, ErrorCode.STORAGE_PERMISSION_DENIED)
        } returns 9

        val result = enqueue(info, link, choice, null, force = false, initialError = ErrorCode.STORAGE_PERMISSION_DENIED)

        assertEquals(EnqueueResult.Enqueued(9), result)
        coVerify(exactly = 0) { repository.findCompletedDuplicate(any(), any()) }
        verify(exactly = 0) { scheduler.start() }
    }

    @Test
    fun `engine update is refused while a download runs`() = runTest {
        val engine = mockk<EngineRepository>()
        every { repository.observeHasRunning() } returns flowOf(true)
        assertEquals(EngineUpdateOutcome.Busy, UpdateEngineUseCase(repository, engine)())
        coVerify(exactly = 0) { engine.update() }
    }

    @Test
    fun `engine update runs when idle`() = runTest {
        val engine = mockk<EngineRepository>()
        every { repository.observeHasRunning() } returns flowOf(false)
        coEvery { engine.update() } returns EngineUpdateState.Updated("2026.12.20")
        assertEquals(
            EngineUpdateOutcome.Done(EngineUpdateState.Updated("2026.12.20")),
            UpdateEngineUseCase(repository, engine)(),
        )
    }
}
