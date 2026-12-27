package com.fdv.videodownloader.core.data.repository

import android.content.IntentSender
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.storage.MediaDeleteResult
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import com.fdv.videodownloader.core.database.entity.CompletedFileRef
import com.fdv.videodownloader.core.database.entity.DownloadItemEntity
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.DownloadProgress
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** DownloadRepositoryImpl with a mocked DAO / MediaStore and a real temp dir. */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadRepositoryImplTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dao = mockk<DownloadItemDao>(relaxUnitFun = true)
    private val saver = mockk<MediaStoreSaver>()
    private val engine = mockk<DownloadEngine>(relaxUnitFun = true)
    private val progress = MutableStateFlow<Map<Long, DownloadProgress>>(emptyMap())
    private val scheduler = object : DownloadScheduler {
        val canceled = mutableListOf<Long>()
        var resumeCalls = 0
        override val progress = this@DownloadRepositoryImplTest.progress
        override fun start() = Unit
        override fun resumeIfQueued() {
            resumeCalls++
        }
        override suspend fun cancel(id: Long) {
            canceled += id
        }
        override suspend fun cancelAll() = Unit
    }
    private val now = Instant.parse("2026-12-23T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private lateinit var temp: TempFileStore

    private fun repository(io: TestDispatcher): DownloadRepositoryImpl {
        temp = TempFileStore(File(tmp.root, "downloads"))
        coEvery { dao.hasOtherUnfinished(any(), any()) } returns false
        return DownloadRepositoryImpl(dao, scheduler, saver, temp, SavedInfoCleaner(dao, engine), clock, io)
    }

    private fun tempDirWithPart(id: Long): File = temp.dirFor(id).apply {
        mkdirs()
        File(this, "video.mp4.part").writeText("partial")
    }

    private val info = MediaInfo(
        id = "abc", extractorKey = "Youtube", webpageUrl = "https://www.youtube.com/watch?v=abc",
        platform = Platform.YOUTUBE, title = "T", uploader = null, thumbnailUrl = null, durationSeconds = 10,
        formats = emptyList(),
    )

    @Test
    fun `enqueue inserts a QUEUED row with the chosen quality`() = runTest {
        val captured = slot<DownloadItemEntity>()
        coEvery { dao.insert(capture(captured)) } returns 9
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        val id = repo.enqueue(info, "https://youtu.be/abc?si=x", "https://youtu.be/abc", FormatChoice.Audio(AudioContainer.MP3))
        assertEquals(9L, id)
        with(captured.captured) {
            assertEquals("QUEUED", status)
            assertEquals("AUDIO", choiceType)
            assertEquals("MP3", audioContainer)
            assertEquals("https://youtu.be/abc?si=x", sourceUrl)
            assertEquals(now.toEpochMilli(), createdAt)
        }
    }

    @Test
    fun `enqueue with an initial error inserts a FAILED row`() = runTest {
        val captured = slot<DownloadItemEntity>()
        coEvery { dao.insert(capture(captured)) } returns 1
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.enqueue(info, "u", "u", FormatChoice.Video(720), ErrorCode.STORAGE_PERMISSION_DENIED)
        assertEquals("FAILED", captured.captured.status)
        assertEquals("STORAGE_PERMISSION_DENIED", captured.captured.errorCode)
    }

    @Test
    fun `enqueue stores the video container`() = runTest {
        val captured = slot<DownloadItemEntity>()
        coEvery { dao.insert(capture(captured)) } returns 1
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.enqueue(info, "u", "u", FormatChoice.Video(720), videoContainer = VideoContainer.MKV)
        assertEquals("MKV", captured.captured.videoContainer)
    }

    @Test
    fun `removing a row discards the saved link info unless another row needs it`() = runTest {
        val row = entity(4, "FAILED")
        coEvery { dao.get(4) } returns row
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        coEvery { dao.hasOtherUnfinished(row.normalizedUrl, 4) } returns true
        repo.removeFromList(4)
        repo.deleteHistory(4, alsoDeleteFile = false)
        coVerify(exactly = 0) { engine.discardInfo(any()) }

        coEvery { dao.hasOtherUnfinished(row.normalizedUrl, 4) } returns false
        repo.removeFromList(4)
        repo.deleteHistory(4, alsoDeleteFile = false)
        coVerify(exactly = 2) { engine.discardInfo(row.normalizedUrl) }
    }

    @Test
    fun `duplicate is reported only while its file still exists`() = runTest {
        coEvery { dao.findCompleted("Youtube", "abc", "VIDEO", 1080, null) } returns entity(5, "COMPLETED", uri = "content://m/5")
        coEvery { saver.exists("content://m/5") } returns true
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(5L, repo.findCompletedDuplicate(info, FormatChoice.Video(1080))?.id)

        coEvery { saver.exists("content://m/5") } returns false
        assertNull(repo.findCompletedDuplicate(info, FormatChoice.Video(1080)))
        coVerify { dao.setFileMissing(5, true) }
    }

    @Test
    fun `retry requeues a failed row and never touches completed rows`() = runTest {
        coEvery { dao.get(3) } returns entity(3, "FAILED")
        coEvery { dao.requeue(3) } returns 1
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.requeue(3)
        coVerify(exactly = 0) { dao.requeueCompleted(any()) }
    }

    @Test
    fun `download again on a completed row with a missing file requeues it fresh`() = runTest {
        coEvery { dao.get(3) } returns entity(3, "COMPLETED", uri = "content://m/3", missing = true)
        coEvery { dao.requeue(3) } returns 0
        coEvery { dao.requeueCompleted(3) } returns 1
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.requeue(3)
        coVerify { dao.requeueCompleted(3) }
    }

    @Test
    fun `removing a running row cancels it and deletes its temp files`() = runTest {
        coEvery { dao.get(4) } returns entity(4, "DOWNLOADING")
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        val dir = tempDirWithPart(4)
        repo.removeFromList(4)
        assertEquals(listOf(4L), scheduler.canceled)
        coVerify { dao.delete(4) }
        assertFalse(dir.exists())
    }

    @Test
    fun `removing a failed row deletes temp files without cancelling`() = runTest {
        coEvery { dao.get(4) } returns entity(4, "FAILED")
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        val dir = tempDirWithPart(4)
        repo.removeFromList(4)
        assertTrue(scheduler.canceled.isEmpty())
        assertFalse(dir.exists())
    }

    @Test
    fun `history only keeps the media file`() = runTest {
        coEvery { dao.get(1) } returns entity(1, "COMPLETED", uri = "content://m/1")
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(DeleteResult.Done, repo.deleteHistory(1, alsoDeleteFile = false))
        coVerify(exactly = 0) { saver.delete(any()) }
        coVerify { dao.delete(1) }
    }

    @Test
    fun `delete with file removes the file then the row`() = runTest {
        coEvery { dao.get(1) } returns entity(1, "COMPLETED", uri = "content://m/1")
        coEvery { saver.delete("content://m/1") } returns MediaDeleteResult.Deleted
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(DeleteResult.Done, repo.deleteHistory(1, alsoDeleteFile = true))
        coVerify { dao.delete(1) }
    }

    @Test
    fun `system consent needed keeps the row until the user agrees`() = runTest {
        val sender = mockk<IntentSender>()
        coEvery { dao.get(1) } returns entity(1, "COMPLETED", uri = "content://m/1")
        coEvery { saver.delete("content://m/1") } returns MediaDeleteResult.NeedsConsent(sender)
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(DeleteResult.NeedsUserConsent(sender), repo.deleteHistory(1, alsoDeleteFile = true))
        coVerify(exactly = 0) { dao.delete(any()) }
    }

    @Test
    fun `failed file delete keeps the row`() = runTest {
        coEvery { dao.get(1) } returns entity(1, "COMPLETED", uri = "content://m/1")
        coEvery { saver.delete("content://m/1") } returns MediaDeleteResult.Failed
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(DeleteResult.Failed, repo.deleteHistory(1, alsoDeleteFile = true))
        coVerify(exactly = 0) { dao.delete(any()) }
    }

    @Test
    fun `delete with file on a missing file only removes the row`() = runTest {
        coEvery { dao.get(1) } returns entity(1, "COMPLETED", uri = "content://m/1", missing = true)
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(DeleteResult.Done, repo.deleteHistory(1, alsoDeleteFile = true))
        coVerify(exactly = 0) { saver.delete(any()) }
        coVerify { dao.delete(1) }
    }

    @Test
    fun `refresh flags files deleted outside the app and unflags restored ones`() = runTest {
        coEvery { dao.getCompletedFileRefs() } returns listOf(
            CompletedFileRef(1, "content://m/1", fileMissing = false),
            CompletedFileRef(2, "content://m/2", fileMissing = true),
            CompletedFileRef(3, "content://m/3", fileMissing = false),
        )
        coEvery { saver.exists("content://m/1") } returns false
        coEvery { saver.exists("content://m/2") } returns true
        coEvery { saver.exists("content://m/3") } returns true
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.refreshFileAvailability()
        coVerify { dao.setFileMissing(1, true) }
        coVerify { dao.setFileMissing(2, false) }
        coVerify(exactly = 0) { dao.setFileMissing(3, any()) }
    }

    @Test
    fun `live progress is attached to running rows only`() = runTest {
        every { dao.observeActive() } returns flowOf(listOf(entity(1, "DOWNLOADING"), entity(2, "QUEUED")))
        val p = DownloadProgress(0.4f, 1_000, 5, 40, 100)
        progress.value = mapOf(1L to p, 2L to p)
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        val rows = repo.observeActive().first()
        assertEquals(p, rows[0].progress)
        assertNull(rows[1].progress)
    }

    @Test
    fun `unknown status in the database is shown as failed instead of crashing`() = runTest {
        coEvery { dao.get(1) } returns entity(1, "SOMETHING_NEW")
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        val item = repo.get(1)!!
        assertEquals(DownloadStatus.FAILED, item.status)
        // errorCode stays null here; DownloadsViewModel shows a FAILED row without code as UNKNOWN.
        assertNull(item.errorCode)
    }

    private val pixeldrainInfo = MediaInfo(
        id = "AbCd1234", extractorKey = "Pixeldrain", webpageUrl = "https://pixeldrain.com/u/AbCd1234",
        platform = Platform.PIXELDRAIN, title = "Clip", uploader = null, thumbnailUrl = "https://pixeldrain.com/api/file/AbCd1234/thumbnail",
        durationSeconds = null, formats = emptyList(), directFile = true, fileSizeBytes = 170_000_000,
        canonicalUrl = "https://pixeldrain.com/u/AbCd1234", engineUrl = "https://pixeldrain.com/api/file/AbCd1234",
    )

    @Test
    fun `enqueueAll inserts original rows in order with urls and known size`() = runTest {
        val captured = slot<List<DownloadItemEntity>>()
        coEvery { dao.insertAll(capture(captured)) } returns listOf(10, 11)
        val second = pixeldrainInfo.copy(id = "Second00", fileSizeBytes = null)
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        val ids = repo.enqueueAll(
            listOf(pixeldrainInfo, second).map {
                NewDownload(it, it.canonicalUrl!!, it.engineUrl!!, FormatChoice.Original)
            },
        )
        assertEquals(listOf(10L, 11L), ids)
        val rows = captured.captured
        assertEquals(listOf("AbCd1234", "Second00"), rows.map { it.mediaId })
        with(rows[0]) {
            assertEquals("ORIGINAL", choiceType)
            assertNull(videoHeight)
            assertNull(audioContainer)
            assertEquals("PIXELDRAIN", platform)
            assertEquals("Pixeldrain", extractorKey)
            assertEquals("https://pixeldrain.com/u/AbCd1234", sourceUrl)
            assertEquals("https://pixeldrain.com/api/file/AbCd1234", normalizedUrl)
            assertEquals(170_000_000L, totalBytes)
            assertEquals("QUEUED", status)
        }
        assertNull(rows[1].totalBytes)
    }

    @Test
    fun `enqueueAll with an initial error inserts FAILED rows and empty input inserts nothing`() = runTest {
        val captured = slot<List<DownloadItemEntity>>()
        coEvery { dao.insertAll(capture(captured)) } returns listOf(1)
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.enqueueAll(listOf(NewDownload(pixeldrainInfo, "u", "n", FormatChoice.Original, ErrorCode.STORAGE_PERMISSION_DENIED)))
        assertEquals("FAILED", captured.captured.single().status)
        assertEquals(emptyList<Long>(), repo.enqueueAll(emptyList()))
        coVerify(exactly = 1) { dao.insertAll(any()) }
    }

    @Test
    fun `original duplicate check uses the ORIGINAL choice columns`() = runTest {
        coEvery { dao.findCompleted("Pixeldrain", "AbCd1234", "ORIGINAL", null, null) } returns
            entity(5, "COMPLETED", uri = "content://m/5")
        coEvery { saver.exists("content://m/5") } returns true
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(5L, repo.findCompletedDuplicate(pixeldrainInfo, FormatChoice.Original)?.id)
    }

    @Test
    fun `completed media ids are exposed as a set`() = runTest {
        every { dao.observeCompletedMediaIds("Pixeldrain") } returns flowOf(listOf("a", "b", "a"))
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        assertEquals(setOf("a", "b"), repo.observeCompletedMediaIds("Pixeldrain").first())
    }

    @Test
    fun `retrying a rate limited pixeldrain row requeues every rate limited row`() = runTest {
        coEvery { dao.get(7) } returns pixeldrainEntity(7, "FAILED", "RATE_LIMITED")
        coEvery { dao.requeueRateLimited() } returns 2
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.requeue(7)
        coVerify { dao.requeueRateLimited() }
        coVerify(exactly = 0) { dao.requeue(any()) }
    }

    @Test
    fun `retrying a pixeldrain row failed for another reason requeues only that row`() = runTest {
        coEvery { dao.get(7) } returns pixeldrainEntity(7, "FAILED", "NETWORK")
        coEvery { dao.requeue(7) } returns 1
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.requeue(7)
        coVerify(exactly = 0) { dao.requeueRateLimited() }
    }

    @Test
    fun `removing the rate limited row resumes the queue`() = runTest {
        coEvery { dao.get(7) } returns pixeldrainEntity(7, "FAILED", "RATE_LIMITED")
        val repo = repository(UnconfinedTestDispatcher(testScheduler))
        repo.removeFromList(7)
        assertEquals(1, scheduler.resumeCalls)

        coEvery { dao.get(8) } returns pixeldrainEntity(8, "FAILED", "RATE_LIMITED")
        repo.deleteHistory(8, alsoDeleteFile = false)
        assertEquals(2, scheduler.resumeCalls)

        coEvery { dao.get(9) } returns entity(9, "FAILED")
        repo.removeFromList(9)
        assertEquals(2, scheduler.resumeCalls)
    }

    private fun pixeldrainEntity(id: Long, status: String, errorCode: String?) = entity(id, status).copy(
        platform = "PIXELDRAIN",
        extractorKey = "Pixeldrain",
        choiceType = "ORIGINAL",
        videoHeight = null,
        errorCode = errorCode,
    )

    private fun entity(id: Long, status: String, uri: String? = null, missing: Boolean = false) = DownloadItemEntity(
        id = id,
        sourceUrl = "https://youtu.be/abc",
        normalizedUrl = "https://youtu.be/abc",
        platform = "YOUTUBE",
        extractorKey = "Youtube",
        mediaId = "abc",
        title = "T",
        uploader = null,
        thumbnailUrl = null,
        durationSec = 10,
        choiceType = "VIDEO",
        videoHeight = 1080,
        audioContainer = null,
        status = status,
        downloadedBytes = null,
        totalBytes = null,
        contentUri = uri,
        fileName = null,
        mimeType = if (uri != null) "video/mp4" else null,
        fileSize = if (uri != null) 1_000 else null,
        fileMissing = missing,
        errorCode = null,
        errorDetail = null,
        createdAt = 0,
        startedAt = null,
        completedAt = if (status == "COMPLETED") 1 else null,
    )
}
