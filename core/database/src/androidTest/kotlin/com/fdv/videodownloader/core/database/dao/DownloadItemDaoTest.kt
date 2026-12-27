package com.fdv.videodownloader.core.database.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fdv.videodownloader.core.database.FdvDatabase
import com.fdv.videodownloader.core.database.entity.DownloadItemEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Room DAO on an in-memory database: queue order, state transitions, restart reconciliation, duplicates. */
@RunWith(AndroidJUnit4::class)
class DownloadItemDaoTest {

    private lateinit var db: FdvDatabase
    private lateinit var dao: DownloadItemDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, FdvDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.downloadItemDao()
    }

    @After
    fun tearDown() = db.close()

    private fun row(status: String = "QUEUED", mediaId: String = "abc", height: Int? = 1080, createdAt: Long = 0) =
        DownloadItemEntity(
            sourceUrl = "https://youtu.be/$mediaId",
            normalizedUrl = "https://youtu.be/$mediaId",
            platform = "YOUTUBE",
            extractorKey = "Youtube",
            mediaId = mediaId,
            title = "T",
            uploader = null,
            thumbnailUrl = null,
            durationSec = 10,
            choiceType = if (height != null) DownloadItemEntity.CHOICE_VIDEO else DownloadItemEntity.CHOICE_AUDIO,
            videoHeight = height,
            audioContainer = if (height == null) "MP3" else null,
            status = status,
            downloadedBytes = null,
            totalBytes = null,
            contentUri = null,
            fileName = null,
            mimeType = null,
            fileSize = null,
            errorCode = null,
            errorDetail = null,
            createdAt = createdAt,
            startedAt = null,
            completedAt = null,
        )

    @Test
    fun activeIsFifo_andExcludesCompleted() = runBlocking {
        val a = dao.insert(row())
        val b = dao.insert(row(mediaId = "b"))
        val c = dao.insert(row(mediaId = "c"))
        dao.claim(b, now = 1)
        assertEquals(1, dao.markCompleted(b, "content://m/b", "b.mp4", "video/mp4", 10, now = 2))
        assertEquals(listOf(a, c), dao.observeActive().first().map { it.id })
        assertEquals(listOf(b), dao.observeCompleted().first().map { it.id })
        assertEquals(a, dao.nextQueued()?.id)
    }

    @Test
    fun claimOnlyFromQueued_andHasRunning() = runBlocking {
        val id = dao.insert(row())
        assertFalse(dao.observeHasRunning().first())
        assertEquals(1, dao.claim(id, now = 5))
        assertEquals(0, dao.claim(id, now = 6))
        assertTrue(dao.observeHasRunning().first())
        assertEquals(5L, dao.get(id)?.startedAt)
    }

    @Test
    fun cancelQueuedAndRunning_butNotFinished() = runBlocking {
        val queued = dao.insert(row())
        val running = dao.insert(row(mediaId = "r"))
        dao.claim(running, 1)
        assertEquals(1, dao.markCanceled(queued))
        assertEquals(1, dao.markCanceled(running))
        assertEquals("CANCELED", dao.get(running)?.status)
        // A finished item can no longer be canceled (race: cancel vs completion).
        val done = dao.insert(row(mediaId = "d"))
        dao.claim(done, 1)
        dao.markCompleted(done, "content://m/d", "d.mp4", "video/mp4", 1, 2)
        assertEquals(0, dao.markCanceled(done))
    }

    @Test
    fun cancelAllQueued() = runBlocking {
        dao.insert(row())
        dao.insert(row(mediaId = "b"))
        assertEquals(2, dao.cancelAllQueued())
        assertTrue(dao.observeActive().first().all { it.status == "CANCELED" })
    }

    @Test
    fun restartMarksRunningAsInterrupted_keepsQueued() = runBlocking {
        val running = dao.insert(row())
        val processing = dao.insert(row(mediaId = "p"))
        val queued = dao.insert(row(mediaId = "q"))
        dao.claim(running, 1)
        dao.claim(processing, 1)
        dao.markProcessing(processing)
        assertEquals(2, dao.interruptRunning())
        assertEquals("INTERRUPTED", dao.get(running)?.status)
        assertEquals("INTERRUPTED", dao.get(processing)?.status)
        assertEquals("QUEUED", dao.get(queued)?.status)
    }

    @Test
    fun failedThenRetry_keepsUrlAndChoice_clearsError() = runBlocking {
        val id = dao.insert(row(height = 720))
        dao.claim(id, 1)
        assertEquals(1, dao.markFailed(id, "NETWORK", "detail"))
        assertEquals(1, dao.requeue(id))
        val r = dao.get(id)!!
        assertEquals("QUEUED", r.status)
        assertNull(r.errorCode)
        assertNull(r.errorDetail)
        assertEquals(720, r.videoHeight)
        assertEquals("https://youtu.be/abc", r.sourceUrl)
        // Requeue does not apply to queued or completed rows.
        assertEquals(0, dao.requeue(id))
    }

    @Test
    fun requeueCompleted_resetsFileColumns() = runBlocking {
        val id = dao.insert(row())
        dao.claim(id, 1)
        dao.markCompleted(id, "content://m/1", "a.mp4", "video/mp4", 10, 2)
        dao.setFileMissing(id, true)
        assertEquals(1, dao.requeueCompleted(id))
        val r = dao.get(id)!!
        assertEquals("QUEUED", r.status)
        assertNull(r.contentUri)
        assertFalse(r.fileMissing)
        assertNull(r.completedAt)
    }

    @Test
    fun findCompleted_matchesSameMediaAndChoiceOnly() = runBlocking {
        val video = dao.insert(row(height = 1080))
        dao.claim(video, 1)
        dao.markCompleted(video, "content://m/v", "v.mp4", "video/mp4", 10, 2)
        val audio = dao.insert(row(height = null))
        dao.claim(audio, 1)
        dao.markCompleted(audio, "content://m/a", "a.mp3", "audio/mpeg", 5, 3)

        assertEquals(video, dao.findCompleted("Youtube", "abc", "VIDEO", 1080, null)?.id)
        assertNull(dao.findCompleted("Youtube", "abc", "VIDEO", 720, null))
        assertEquals(audio, dao.findCompleted("Youtube", "abc", "AUDIO", null, "MP3")?.id)
        assertNull(dao.findCompleted("Youtube", "abc", "AUDIO", null, "M4A"))
        assertNull(dao.findCompleted("Youtube", "other", "VIDEO", 1080, null))

        dao.setFileMissing(video, true)
        assertNull(dao.findCompleted("Youtube", "abc", "VIDEO", 1080, null))
    }

    @Test
    fun completedNewestFirst() = runBlocking {
        val a = dao.insert(row())
        val b = dao.insert(row(mediaId = "b"))
        dao.claim(a, 1); dao.claim(b, 1)
        dao.markCompleted(a, "content://m/a", "a.mp4", "video/mp4", 1, now = 100)
        dao.markCompleted(b, "content://m/b", "b.mp4", "video/mp4", 1, now = 200)
        assertEquals(listOf(b, a), dao.observeCompleted().first().map { it.id })
    }

    @Test
    fun deleteRemovesRow() = runBlocking {
        val id = dao.insert(row())
        dao.delete(id)
        assertNull(dao.get(id))
        assertNotNull(dao.getIdsAndStatuses())
    }

    private fun pixeldrain(id: String, status: String = "QUEUED", errorCode: String? = null) = row(mediaId = id).copy(
        sourceUrl = "https://pixeldrain.com/u/$id",
        normalizedUrl = "https://pixeldrain.com/api/file/$id",
        platform = "PIXELDRAIN",
        extractorKey = "Pixeldrain",
        choiceType = DownloadItemEntity.CHOICE_ORIGINAL,
        videoHeight = null,
        audioContainer = null,
        status = status,
        errorCode = errorCode,
    )

    @Test
    fun rateLimitedPixeldrainRowHoldsBackOtherPixeldrainRowsOnly() = runBlocking {
        dao.insert(pixeldrain("limited", status = "FAILED", errorCode = "RATE_LIMITED"))
        val waiting = dao.insert(pixeldrain("next"))
        val youtube = dao.insert(row(mediaId = "yt"))

        assertTrue(dao.hasRateLimitBarrier(excludingId = 0))
        assertEquals(youtube, dao.nextQueued()?.id)
        assertEquals(0, dao.claim(waiting, now = 1))
        assertEquals(1, dao.observeRunnablePendingCount().first())

        assertEquals(1, dao.claim(youtube, now = 1))
        assertNull(dao.nextQueued())
        assertFalse(dao.hasRunnableQueued())

        assertEquals(1, dao.requeueRateLimited())
        assertTrue(dao.hasRunnableQueued())
        assertEquals(3, dao.observeRunnablePendingCount().first())
        assertNotNull(dao.nextQueued())
    }

    @Test
    fun otherFailuresDoNotBlock() = runBlocking {
        dao.insert(pixeldrain("net", status = "FAILED", errorCode = "NETWORK"))
        val waiting = dao.insert(pixeldrain("next"))
        assertFalse(dao.hasRateLimitBarrier(excludingId = 0))
        assertEquals(waiting, dao.nextQueued()?.id)
    }

    @Test
    fun aLockedFileDoesNotBlock() = runBlocking {
        val locked = dao.insert(pixeldrain("locked"))
        val waiting = dao.insert(pixeldrain("next"))
        dao.claim(locked, now = 1)
        dao.markFailed(locked, "FILE_LOCKED", null)
        assertFalse(dao.hasRateLimitBarrier(excludingId = 0))
        assertEquals(waiting, dao.nextQueued()?.id)
        assertEquals(1, dao.claim(waiting, now = 2))
        assertEquals(1, dao.requeue(locked))
    }

    @Test
    fun hasOtherUnfinished_looksAtTheSameUrlOnly() = runBlocking {
        val url = "https://youtu.be/abc"
        val first = dao.insert(row())
        dao.insert(row(mediaId = "other"))
        assertFalse(dao.hasOtherUnfinished(url, first))
        val second = dao.insert(row(height = 720))
        assertTrue(dao.hasOtherUnfinished(url, first))
        dao.claim(second, 1)
        assertTrue(dao.hasOtherUnfinished(url, first))
        dao.markFailed(second, "NETWORK", null)
        assertTrue(dao.hasOtherUnfinished(url, first))
        dao.requeue(second)
        dao.markCanceled(second)
        assertFalse(dao.hasOtherUnfinished(url, first))
    }

    @Test
    fun getQueuedUrls_areDistinct() = runBlocking {
        dao.insert(row())
        dao.insert(row(height = 720))
        val running = dao.insert(row(mediaId = "r"))
        dao.claim(running, 1)
        assertEquals(listOf("https://youtu.be/abc"), dao.getQueuedUrls())
    }

    @Test
    fun requeueKeepsContainerAndArchiveType() = runBlocking {
        val id = dao.insert(row().copy(videoContainer = "MKV", archiveType = "ZIP"))
        dao.claim(id, 1)
        dao.markFailed(id, "NETWORK", null)
        dao.requeue(id)
        assertEquals("MKV", dao.get(id)?.videoContainer)
        dao.claim(id, 2)
        dao.markCompleted(id, "content://m/1", "a.mkv", "video/x-matroska", 10, 3)
        dao.requeueCompleted(id)
        assertEquals("MKV", dao.get(id)?.videoContainer)
        assertEquals("ZIP", dao.get(id)?.archiveType)
    }

    @Test
    fun barrierExcludesTheGivenRow() = runBlocking {
        val limited = dao.insert(pixeldrain("limited", status = "FAILED", errorCode = "RATE_LIMITED"))
        assertFalse(dao.hasRateLimitBarrier(excludingId = limited))
    }

    @Test
    fun insertAllKeepsOrderInOneCall() = runBlocking {
        val rows = (1..1_000).map { pixeldrain("f$it") }
        val ids = dao.insertAll(rows)
        assertEquals(1_000, ids.size)
        assertEquals(ids.sorted(), ids)
        assertEquals("f1", dao.get(ids.first())?.mediaId)
        assertEquals("f1000", dao.get(ids.last())?.mediaId)
    }

    @Test
    fun completedMediaIdsSkipMissingFiles() = runBlocking {
        val a = dao.insert(pixeldrain("a"))
        val b = dao.insert(pixeldrain("b"))
        dao.insert(pixeldrain("c"))
        dao.claim(a, 1); dao.claim(b, 1)
        dao.markCompleted(a, "content://m/a", "a.mp4", "video/mp4", 1, now = 2)
        dao.markCompleted(b, "content://m/b", "b.mp4", "video/mp4", 1, now = 2)
        dao.setFileMissing(b, true)
        assertEquals(listOf("a"), dao.observeCompletedMediaIds("Pixeldrain").first())
        assertTrue(dao.observeCompletedMediaIds("Youtube").first().isEmpty())
    }

    // ---- CONVERTING ------------------------------------------------------------------------------

    private suspend fun converting(mediaId: String): Long {
        val id = dao.insert(row(mediaId = mediaId))
        dao.claim(id, 1)
        dao.markProcessing(id)
        assertEquals(1, dao.markConverting(id))
        return id
    }

    @Test
    fun convertingCountsAsRunning() = runBlocking {
        val id = converting("c")
        dao.insert(row(mediaId = "q"))
        assertEquals("CONVERTING", dao.get(id)?.status)
        assertTrue(dao.observeHasRunning().first())
        assertEquals(2, dao.observeRunnablePendingCount().first())
    }

    @Test
    fun convertingIsInterruptedOnRestart() = runBlocking {
        val id = converting("c")
        assertEquals(1, dao.interruptRunning())
        assertEquals("INTERRUPTED", dao.get(id)?.status)
    }

    @Test
    fun convertingCanCompleteFailCancelOrBeInterrupted() = runBlocking {
        val completed = converting("a")
        assertEquals(1, dao.markCompleted(completed, "content://m/a", "a.mp4", "video/mp4", 5, now = 2))
        assertEquals("COMPLETED", dao.get(completed)?.status)
        val failed = converting("b")
        assertEquals(1, dao.markFailed(failed, "UNKNOWN", null))
        val canceled = converting("c")
        assertEquals(1, dao.markCanceled(canceled))
        assertEquals("CANCELED", dao.get(canceled)?.status)
        val interrupted = converting("d")
        assertEquals(1, dao.markInterrupted(interrupted))
        assertEquals("INTERRUPTED", dao.get(interrupted)?.status)
    }

    @Test
    fun markProcessingDoesNotMoveConvertingBack_andMarkConvertingNeedsARunningRow() = runBlocking {
        val id = converting("c")
        assertEquals(0, dao.markProcessing(id))
        assertEquals("CONVERTING", dao.get(id)?.status)
        assertEquals(1, dao.markConverting(id))
        val queued = dao.insert(row(mediaId = "q"))
        assertEquals(0, dao.markConverting(queued))
    }
}
