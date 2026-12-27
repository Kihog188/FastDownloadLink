package com.fdv.videodownloader.core.data.mapper

import com.fdv.videodownloader.core.database.entity.DownloadItemEntity
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Rows written by 1.0.0 must still read the same; ORIGINAL rows round-trip. */
class DownloadItemMapperTest {

    private fun row(choiceType: String, height: Int?, audio: String?, platform: String = "YOUTUBE", errorCode: String? = null) =
        DownloadItemEntity(
            id = 1,
            sourceUrl = "https://youtu.be/abc",
            normalizedUrl = "https://youtu.be/abc",
            platform = platform,
            extractorKey = "Youtube",
            mediaId = "abc",
            title = "T",
            uploader = null,
            thumbnailUrl = null,
            durationSec = 10,
            choiceType = choiceType,
            videoHeight = height,
            audioContainer = audio,
            status = if (errorCode != null) "FAILED" else "QUEUED",
            downloadedBytes = null,
            totalBytes = null,
            contentUri = null,
            fileName = null,
            mimeType = null,
            fileSize = null,
            errorCode = errorCode,
            errorDetail = null,
            createdAt = 0,
            startedAt = null,
            completedAt = null,
        )

    @Test
    fun `1_0_0 video and audio rows read unchanged`() {
        assertEquals(FormatChoice.Video(720), row("VIDEO", 720, null).asModel().choice)
        assertEquals(FormatChoice.Video(1080), row("VIDEO", null, null).asModel().choice)
        assertEquals(FormatChoice.Audio(AudioContainer.MP3), row("AUDIO", null, "MP3").asModel().choice)
        assertEquals(FormatChoice.Audio(AudioContainer.M4A), row("AUDIO", null, null).asModel().choice)
    }

    @Test
    fun `original rows read as Original`() {
        assertEquals(FormatChoice.Original, row("ORIGINAL", null, null).asModel().choice)
    }

    @Test
    fun `new platform and error codes are read by name`() {
        val item = row("ORIGINAL", null, null, platform = "PIXELDRAIN", errorCode = "RATE_LIMITED").asModel()
        assertEquals(Platform.PIXELDRAIN, item.platform)
        assertEquals(ErrorCode.RATE_LIMITED, item.errorCode)
    }

    @Test
    fun `choice columns`() {
        assertEquals(ChoiceColumns("ORIGINAL", null, null), FormatChoice.Original.columns())
        assertEquals(ChoiceColumns("VIDEO", 720, null), FormatChoice.Video(720).columns())
        assertEquals(ChoiceColumns("AUDIO", null, "M4A"), FormatChoice.Audio(AudioContainer.M4A).columns())
    }

    @Test
    fun `new entity carries the known size only for Original`() {
        val info = MediaInfo(
            id = "x", extractorKey = "Pixeldrain", webpageUrl = "w", platform = Platform.PIXELDRAIN, title = "T",
            uploader = null, thumbnailUrl = null, durationSeconds = null, formats = emptyList(), fileSizeBytes = 42,
        )
        fun entity(choice: FormatChoice) = newEntity(info, info.platform, "s", "n", choice, null, 0)
        assertEquals(42L, entity(FormatChoice.Original).totalBytes)
        assertNull(entity(FormatChoice.Audio(AudioContainer.MP3)).totalBytes)
    }

    @Test
    fun `video container is read by name and unknown values are MP4`() {
        val row = row("VIDEO", 720, null)
        assertEquals(VideoContainer.MP4, row.asModel().videoContainer)
        assertEquals(VideoContainer.MKV, row.copy(videoContainer = "MKV").asModel().videoContainer)
        assertEquals(VideoContainer.MP4, row.copy(videoContainer = "AVI").asModel().videoContainer)
    }

    @Test
    fun `new entity stores the container and the archive type`() {
        val video = MediaInfo(
            id = "x", extractorKey = "Youtube", webpageUrl = "w", platform = Platform.YOUTUBE, title = "T",
            uploader = null, thumbnailUrl = null, durationSeconds = null, formats = emptyList(),
        )
        val videoRow = newEntity(video, video.platform, "s", "n", FormatChoice.Video(720), null, 0, VideoContainer.MKV)
        assertEquals("MKV", videoRow.videoContainer)
        assertNull(videoRow.archiveType)

        val archive = video.copy(title = "Sample.part1.rar", archiveType = "RAR", fileSizeBytes = 42)
        val item = newEntity(archive, archive.platform, "s", "n", FormatChoice.Original, null, 0).asModel()
        assertEquals("RAR", item.archiveType)
        assertEquals("Sample.part1.rar", item.title)
        assertEquals(VideoContainer.MP4, item.videoContainer)
    }
}
