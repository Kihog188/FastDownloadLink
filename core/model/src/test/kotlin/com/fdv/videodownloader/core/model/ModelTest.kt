package com.fdv.videodownloader.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {

    private fun file(id: String, size: Long?, thumbnail: String? = null, archive: String? = null, available: Boolean = true) =
        MediaInfo(
            id = id, extractorKey = "Pixeldrain", webpageUrl = "https://example.com/$id", platform = Platform.PIXELDRAIN,
            title = id, uploader = null, thumbnailUrl = thumbnail, durationSeconds = null, formats = emptyList(),
            fileSizeBytes = size, archiveType = archive, available = available,
        )

    private fun list(vararg items: MediaInfo) = MediaList("list1", "Sample", Platform.PIXELDRAIN, items.toList())

    @Test
    fun `list totals leave out files that cannot be downloaded`() {
        val list = list(
            file("a", 100),
            file("b", 1_000, archive = "RAR", available = false),
            file("c", 20, archive = "RAR"),
            file("d", null),
        )
        assertEquals(4, list.items.size)
        assertEquals(3, list.fileCount)
        assertEquals(120L, list.totalBytes)
    }

    @Test
    fun `list thumbnail is the first one present`() {
        val list = list(file("a", 1, archive = "ZIP"), file("b", 1, "https://example.com/b.jpg"), file("c", 1, "https://example.com/c.jpg"))
        assertEquals("https://example.com/b.jpg", list.thumbnailUrl)
        assertNull(list(file("a", 1, archive = "ZIP"), file("b", 1)).thumbnailUrl)
    }

    @Test
    fun `a locked file and a full storage can be retried without an engine update`() {
        listOf(ErrorCode.FILE_LOCKED, ErrorCode.NO_SPACE).forEach {
            assertTrue(it.name, it.retryable)
            assertFalse(it.name, it.suggestsEngineUpdate)
        }
    }

    @Test
    fun `download item is an mp4 media row unless told otherwise`() {
        val item = DownloadItem(
            id = 1, sourceUrl = "https://example.com/a", platform = Platform.OTHER, extractorKey = null, mediaId = null,
            title = "Sample", uploader = null, thumbnailUrl = null, durationSeconds = null, choice = FormatChoice.Original,
            status = DownloadStatus.QUEUED, downloadedBytes = null, totalBytes = null, contentUri = null, fileName = null,
            mimeType = null, fileSizeBytes = null, fileMissing = false, errorCode = null, createdAt = 0, startedAt = null,
            completedAt = null,
        )
        assertEquals(VideoContainer.MP4, item.videoContainer)
        assertFalse(item.isArchive)
        assertTrue(item.copy(archiveType = "ZIP").isArchive)
    }
}
