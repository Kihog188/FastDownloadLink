package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.NewDownload
import com.fdv.videodownloader.core.data.repository.UserPreferences
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.storage.SpaceNeed
import com.fdv.videodownloader.core.data.storage.StorageInfo
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnqueueListUseCaseTest {

    private fun file(id: String, size: Long?) = MediaInfo(
        id = id, extractorKey = "Pixeldrain", webpageUrl = "https://pixeldrain.com/u/$id", platform = Platform.PIXELDRAIN,
        title = "File $id", uploader = null, thumbnailUrl = "https://pixeldrain.com/api/file/$id/thumbnail",
        durationSeconds = null, formats = emptyList(), directFile = true, fileSizeBytes = size,
        canonicalUrl = "https://pixeldrain.com/u/$id", engineUrl = "https://pixeldrain.com/api/file/$id",
    )

    private val repository = mockk<DownloadRepository>(relaxed = true)
    private val settings = MutableStateFlow(UserPreferences(null, false, false, maxConcurrentDownloads = 2))
    private val preferences = mockk<UserPreferencesRepository> { every { preferences } returns settings }
    private var free = Long.MAX_VALUE
    private val storage = object : StorageInfo {
        override fun freeBytes() = free
        override fun fits(need: SpaceNeed) = need.fitsIn(free, free, sameVolume = true)
    }
    private val scheduler = mockk<DownloadScheduler>(relaxed = true)
    private val errorLog = mockk<ErrorLogStore>(relaxed = true)
    private val enqueue = EnqueueListUseCase(repository, preferences, storage, scheduler, errorLog)

    @Test
    fun `precheck needs the total plus the largest files that run together`() = runTest {
        val four = listOf(file("a", 100), file("b", 100), file("c", 100), file("d", 100))
        free = 600
        assertNull(enqueue.precheck(four))
        free = 599
        assertEquals(EnqueueListResult.NotEnoughSpace, enqueue.precheck(four))
        settings.update { it.copy(maxConcurrentDownloads = 1) }
        assertNull(enqueue.precheck(four))
        // Unknown sizes count as 0.
        free = 600
        assertNull(enqueue.precheck(listOf(file("a", null), file("b", 300))))
    }

    @Test
    fun `inserts one original row per file in list order and starts the queue`() = runTest {
        val captured = slot<List<NewDownload>>()
        coEvery { repository.enqueueAll(capture(captured)) } returns listOf(5, 6, 7)
        val items = listOf(file("c", 3), file("a", 1), file("b", 2))

        val result = enqueue(items)

        assertEquals(EnqueueListResult.Enqueued(listOf(5L, 6L, 7L)), result)
        val rows = captured.captured
        assertEquals(listOf("c", "a", "b"), rows.map { it.info.id })
        rows.forEach { row ->
            assertEquals(FormatChoice.Original, row.choice)
            assertEquals("https://pixeldrain.com/u/${row.info.id}", row.sourceUrl)
            assertEquals("https://pixeldrain.com/api/file/${row.info.id}", row.normalizedUrl)
            assertNull(row.initialError)
        }
        verify { scheduler.start() }
        // No duplicate check and the last choice is not touched.
        coVerify(exactly = 0) { repository.findCompletedDuplicate(any(), any()) }
    }

    @Test
    fun `storage permission denied inserts failed rows without starting the queue`() = runTest {
        val captured = slot<List<NewDownload>>()
        coEvery { repository.enqueueAll(capture(captured)) } returns listOf(1)
        enqueue(listOf(file("a", 1)), initialError = ErrorCode.STORAGE_PERMISSION_DENIED)
        assertEquals(ErrorCode.STORAGE_PERMISSION_DENIED, captured.captured.single().initialError)
        verify(exactly = 0) { scheduler.start() }
    }

    @Test
    fun `insert failure is logged and becomes UNKNOWN`() = runTest {
        coEvery { repository.enqueueAll(any()) } throws IllegalStateException("disk I/O error")
        val error = runCatching { enqueue(listOf(file("a", 1))) }.exceptionOrNull()
        assertEquals(ErrorCode.UNKNOWN, (error as FdvException).code)
        coVerify { errorLog.append(ErrorCode.UNKNOWN, match { it!!.contains("IllegalStateException") }, Platform.PIXELDRAIN) }
        verify(exactly = 0) { scheduler.start() }
    }

    @Test
    fun `item without urls is rejected before inserting`() = runTest {
        val broken = file("a", 1).copy(engineUrl = null)
        val error = runCatching { enqueue(listOf(broken)) }.exceptionOrNull()
        assertEquals(ErrorCode.UNKNOWN, (error as FdvException).code)
        coVerify(exactly = 0) { repository.enqueueAll(any()) }
    }
}
