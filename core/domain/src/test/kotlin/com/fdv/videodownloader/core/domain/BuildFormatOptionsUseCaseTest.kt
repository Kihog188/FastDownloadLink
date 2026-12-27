package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.FormatOption
import com.fdv.videodownloader.core.model.MediaFormat
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildFormatOptionsUseCaseTest {

    private val build = BuildFormatOptionsUseCase()

    private fun video(id: String, height: Int, codec: String = "avc1.640028", size: Long? = 100, audio: String? = null) =
        MediaFormat(id, "mp4", height, codec, audio, size, bitrateKbps = height.toDouble())

    private fun audio(id: String, ext: String, codec: String, size: Long?, kbps: Double) =
        MediaFormat(id, ext, null, null, codec, size, kbps)

    private fun info(formats: List<MediaFormat>, duration: Long? = 100) = MediaInfo(
        id = "id", extractorKey = "Youtube", webpageUrl = "u", platform = Platform.YOUTUBE, title = "t",
        uploader = null, thumbnailUrl = null, durationSeconds = duration, formats = formats,
    )

    private val youtubeLike = listOf(
        video("401", 2160, codec = "av01", size = 9_000),
        video("271", 1440, codec = "vp9", size = 5_000),
        video("137", 1080, size = 1_000),
        video("248", 1080, codec = "vp9", size = 700),
        video("136", 720, size = 500),
        video("136b", 720, size = 450),
        video("18", 360, size = 200, audio = "mp4a.40.2"),
        audio("140", "m4a", "mp4a.40.2", 50, 129.0),
        audio("251", "webm", "opus", 60, 135.0),
    )

    @Test
    fun `an archive has one original row outside the groups whatever the last choice was`() {
        val archive = info(emptyList()).copy(archiveType = "ZIP", fileSizeBytes = 42, directFile = true)
        listOf(null, FormatChoice.Audio(AudioContainer.MP3), FormatChoice.Video(720)).forEach { last ->
            val options = build(archive, last)
            assertEquals(FormatOption(FormatChoice.Original, 42), options.file)
            assertTrue(options.video.isEmpty() && options.audio.isEmpty())
            assertEquals(FormatChoice.Original, options.preselected)
        }
        assertNull(build(info(youtubeLike), null).file)
    }

    @Test
    fun `size comes from the direct stream when an HLS variant of higher bitrate has none`() {
        val hls = video("311", 720, size = null).copy(bitrateKbps = 3_800.0)
        val direct = video("298", 720, size = 500).copy(bitrateKbps = 2_000.0)
        val options = build(info(listOf(hls, direct, audio("140", "m4a", "mp4a.40.2", 50, 129.0))), null)
        assertEquals(550L, options.video.single().estimatedBytes)
    }

    @Test
    fun `video heights are capped at 1080, distinct and descending`() {
        val options = build(info(youtubeLike), lastChoice = null)
        assertEquals(
            listOf(1080, 720, 360),
            options.video.map { (it.choice as FormatChoice.Video).height },
        )
        assertTrue(options.video.none { (it.choice as FormatChoice.Video).height > FormatChoice.MAX_VIDEO_HEIGHT })
    }

    @Test
    fun `estimate prefers h264 and adds best m4a audio unless muxed`() {
        val options = build(info(youtubeLike), lastChoice = null)
        val byHeight = options.video.associate { (it.choice as FormatChoice.Video).height to it.estimatedBytes }
        assertEquals(1_000L + 50L, byHeight[1080]) // h264 137, not the smaller vp9 248
        assertEquals(500L + 50L, byHeight[720]) // higher bitrate wins at equal codec
        assertEquals(200L, byHeight[360]) // progressive format already has audio
    }

    @Test
    fun `audio rows are m4a then mp3 with estimates`() {
        val options = build(info(youtubeLike, duration = 100), lastChoice = null)
        assertEquals(
            listOf(FormatChoice.Audio(AudioContainer.M4A), FormatChoice.Audio(AudioContainer.MP3)),
            options.audio.map { it.choice },
        )
        assertEquals(50L, options.audio[0].estimatedBytes)
        assertEquals(100L * 24_000L, options.audio[1].estimatedBytes) // 192 kbps
    }

    @Test
    fun `missing sizes give null estimates`() {
        val formats = listOf(video("137", 1080, size = null), audio("140", "m4a", "mp4a", null, 128.0))
        val options = build(info(formats, duration = null), lastChoice = null)
        assertNull(options.video.single().estimatedBytes)
        assertNull(options.audio[0].estimatedBytes)
        assertNull(options.audio[1].estimatedBytes)
    }

    @Test
    fun `video without audio stream info and no audio format gives null estimate`() {
        val options = build(info(listOf(video("137", 1080, size = 1_000))), lastChoice = null)
        assertNull(options.video.single().estimatedBytes)
    }

    @Test
    fun `single format content has one video row and both audio rows`() {
        val options = build(info(listOf(video("h264_540p", 576, codec = "unknown", audio = "unknown", size = 2_000))), null)
        assertEquals(listOf(FormatChoice.Video(576)), options.video.map { it.choice })
        assertEquals(2_000L, options.video.single().estimatedBytes)
        assertEquals(2, options.audio.size)
    }

    @Test
    fun `only formats above 1080 give no video rows and preselect m4a`() {
        val options = build(info(listOf(video("401", 2160), audio("140", "m4a", "mp4a", 1, 1.0))), null)
        assertTrue(options.video.isEmpty())
        assertEquals(FormatChoice.Audio(AudioContainer.M4A), options.preselected)
    }

    @Test
    fun `preselect highest when no previous choice`() {
        assertEquals(FormatChoice.Video(1080), build(info(youtubeLike), null).preselected)
    }

    @Test
    fun `preselect previous height or the nearest lower one`() {
        assertEquals(FormatChoice.Video(720), build(info(youtubeLike), FormatChoice.Video(720)).preselected)
        assertEquals(FormatChoice.Video(360), build(info(youtubeLike), FormatChoice.Video(480)).preselected)
        assertEquals(FormatChoice.Video(1080), build(info(youtubeLike), FormatChoice.Video(2160)).preselected)
    }

    @Test
    fun `preselect lowest when nothing is at or below the previous height`() {
        assertEquals(FormatChoice.Video(360), build(info(youtubeLike), FormatChoice.Video(240)).preselected)
    }

    @Test
    fun `preselect previous audio container`() {
        val mp3 = FormatChoice.Audio(AudioContainer.MP3)
        assertEquals(mp3, build(info(youtubeLike), mp3).preselected)
    }

    // --- Original ----------------------------------------------------------------------

    /** What YtDlpInfoJson produces for generic-direct-mp4.json. */
    private val directMp4 = MediaInfo(
        id = "AbCd1234", extractorKey = "Generic", webpageUrl = "https://pixeldrain.com/api/file/AbCd1234",
        platform = Platform.OTHER, title = "AbCd1234", uploader = null, thumbnailUrl = null, durationSeconds = null,
        formats = listOf(MediaFormat("mp4", "mp4", null, "unknown", "unknown", null, null)),
        directFile = true,
    )

    /** What YtDlpInfoJson produces for generic-direct-mp3.json. */
    private val directMp3 = MediaInfo(
        id = "song", extractorKey = "Generic", webpageUrl = "https://example.com/song.mp3",
        platform = Platform.OTHER, title = "song", uploader = null, thumbnailUrl = null, durationSeconds = null,
        formats = listOf(MediaFormat("mp3", "mp3", null, null, "unknown", 8_600_000, null)),
        directFile = true, fileSizeBytes = 8_600_000,
    )

    private val m4a = FormatChoice.Audio(AudioContainer.M4A)
    private val mp3 = FormatChoice.Audio(AudioContainer.MP3)

    @Test
    fun `direct video file gives one Original row without size plus M4A and MP3`() {
        val options = build(directMp4, lastChoice = null)
        assertEquals(listOf(FormatOption(FormatChoice.Original, null)), options.video)
        assertEquals(listOf(m4a, mp3), options.audio.map { it.choice })
        assertEquals(FormatChoice.Original, options.preselected)
    }

    @Test
    fun `pixeldrain video shows the known size on Original`() {
        val pixeldrain = directMp4.copy(
            fileSizeBytes = 170_000_000,
            formats = listOf(MediaFormat("original", "mp4", null, "unknown", "unknown", 170_000_000, null)),
        )
        assertEquals(170_000_000L, build(pixeldrain, null).video.single().estimatedBytes)
    }

    @Test
    fun `direct audio file gives no video group and a single Original audio row`() {
        val options = build(directMp3, lastChoice = null)
        assertTrue(options.video.isEmpty())
        assertEquals(listOf(FormatOption(FormatChoice.Original, 8_600_000)), options.audio)
        assertEquals(FormatChoice.Original, options.preselected)
    }

    @Test
    fun `known resolution wins over an unknown one and Original never appears next to heights`() {
        val mixed = info(
            listOf(
                MediaFormat("hls-720", "mp4", 720, "avc1", "mp4a", null, null),
                MediaFormat("direct", "mp4", null, "unknown", "unknown", null, null),
            ),
        )
        val options = build(mixed, null)
        assertEquals(listOf(FormatChoice.Video(720)), options.video.map { it.choice })
        assertFalse((options.video + options.audio).any { it.choice == FormatChoice.Original })
    }

    @Test
    fun `youtube result is unchanged and a last choice of Original counts as none`() {
        val before = build(info(youtubeLike), lastChoice = null)
        val withOriginal = build(info(youtubeLike), lastChoice = FormatChoice.Original)
        assertEquals(before, withOriginal)
        assertEquals(FormatChoice.Video(1080), withOriginal.preselected)
    }

    @Test
    fun `preselection with an Original row`() {
        assertEquals(FormatChoice.Original, build(directMp4, FormatChoice.Video(720)).preselected)
        assertEquals(FormatChoice.Original, build(directMp4, FormatChoice.Original).preselected)
        assertEquals(mp3, build(directMp4, mp3).preselected)
        assertEquals(m4a, build(directMp4, m4a).preselected)
        // M4A is not offered for a direct audio file.
        assertEquals(FormatChoice.Original, build(directMp3, m4a).preselected)
    }

    @Test
    fun `non direct audio only source keeps M4A and MP3`() {
        val audioOnly = info(listOf(audio("140", "m4a", "mp4a.40.2", 50, 129.0)))
        val options = build(audioOnly, null)
        assertEquals(listOf(m4a, mp3), options.audio.map { it.choice })
        assertEquals(m4a, options.preselected)
    }
}
