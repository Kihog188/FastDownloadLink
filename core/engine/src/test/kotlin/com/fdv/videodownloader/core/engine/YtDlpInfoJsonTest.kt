package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.engine.dto.YtDlpFormatJson
import com.fdv.videodownloader.core.engine.dto.YtDlpInfoParser
import com.fdv.videodownloader.core.engine.dto.platformForExtractor
import com.fdv.videodownloader.core.engine.dto.toMediaFormat
import com.fdv.videodownloader.core.engine.dto.toMediaInfo
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class YtDlpInfoJsonTest {

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource(name)) { "missing test resource $name" }.readText()

    private fun parse(name: String, url: String = "https://example.com/x"): MediaInfo =
        YtDlpInfoParser.parse(resource(name)).toMediaInfo(url)

    private fun expectError(code: ErrorCode, block: () -> Unit) {
        try {
            block()
            fail("expected FdvException($code)")
        } catch (e: FdvException) {
            assertEquals(code, e.code)
        }
    }

    @Test
    fun `youtube video maps metadata and formats`() {
        val info = parse("info_youtube.json")
        assertEquals("k3Xb9Qm2LwE", info.id)
        assertEquals("Youtube", info.extractorKey)
        assertEquals(Platform.YOUTUBE, info.platform)
        assertEquals("Sample video", info.title)
        assertEquals("Sample Channel", info.uploader)
        assertEquals(768L, info.durationSeconds)
        assertEquals("https://www.youtube.com/watch?v=k3Xb9Qm2LwE", info.webpageUrl)

        // Storyboard dropped.
        assertTrue(info.formats.none { it.formatId == "sb0" })

        val audio = info.formats.single { it.formatId == "140" }
        assertNull(audio.videoCodec)
        assertNull(audio.height)
        assertEquals("mp4a.40.2", audio.audioCodec)
        assertEquals(12_400_000L, audio.fileSizeBytes)

        val video1080 = info.formats.single { it.formatId == "137" }
        assertEquals(1080, video1080.height)
        assertNull(video1080.audioCodec)

        // filesize_approx used when filesize is missing; float is accepted.
        assertEquals(48_000_000L, info.formats.single { it.formatId == "18" }.fileSizeBytes)
        assertEquals(2160, info.formats.single { it.formatId == "401" }.height)
    }

    @Test
    fun `vertical video uses the short side as height and unknown codecs count as muxed`() {
        val info = parse("info_tiktok_vertical.json")
        assertEquals(Platform.TIKTOK, info.platform)
        // Empty title falls back to the id.
        assertEquals("7301234567890123456", info.title)
        val hd = info.formats.single { it.formatId == "bytevc1_1080p_1" }
        assertEquals(1080, hd.height)
        val sd = info.formats.single { it.formatId == "h264_540p_1" }
        assertEquals(576, sd.height)
        assertTrue(sd.hasVideo && sd.hasAudio)
    }

    @Test
    fun `top level single format is used when formats is missing`() {
        val info = parse("info_single_format.json")
        assertEquals(Platform.X, info.platform)
        val only = info.formats.single()
        assertEquals("http-2176", only.formatId)
        assertEquals(720, only.height)
        assertTrue(only.hasVideo && only.hasAudio)
    }

    @Test
    fun `playlist is rejected`() {
        expectError(ErrorCode.PLAYLIST_NOT_SUPPORTED) { parse("info_playlist.json") }
    }

    @Test
    fun `live is rejected`() {
        expectError(ErrorCode.LIVE_NOT_SUPPORTED) { parse("info_live.json") }
    }

    @Test
    fun `invalid json is unknown`() {
        expectError(ErrorCode.UNKNOWN) { YtDlpInfoParser.parse("not json") }
    }

    @Test
    fun `json after a stray line is still parsed`() {
        val info = YtDlpInfoParser.parse("some noise\n{\"id\":\"a\",\"extractor_key\":\"Facebook\"}\n").toMediaInfo("u")
        assertEquals(Platform.FACEBOOK, info.platform)
        assertEquals("u", info.webpageUrl)
    }

    @Test
    fun `extractor keys map to platforms`() {
        assertEquals(Platform.YOUTUBE, platformForExtractor("YoutubeTab"))
        assertEquals(Platform.TIKTOK, platformForExtractor("VMTiktok"))
        assertEquals(Platform.X, platformForExtractor("Twitter"))
        assertEquals(Platform.INSTAGRAM, platformForExtractor("InstagramIOS"))
        assertEquals(Platform.FACEBOOK, platformForExtractor("FacebookReel"))
        assertEquals(Platform.OTHER, platformForExtractor("Vimeo"))
        assertEquals(Platform.OTHER, platformForExtractor(null))
    }

    @Test
    fun `pretty printed json after a stray line uses the top level object`() {
        val output = "[debug] something\n{\n  \"id\": \"abc\",\n  \"formats\": [\n    {\n      \"format_id\": \"18\"\n    }\n  ]\n}\n"
        val parsed = YtDlpInfoParser.parse(output)
        assertEquals("abc", parsed.id)
        assertEquals("18", parsed.formats?.single()?.formatId)
    }

    @Test
    fun `generic direct mp4 keeps its single format as video with unknown resolution`() {
        val info = parse("generic-direct-mp4.json")
        assertTrue(info.directFile)
        assertEquals(Platform.OTHER, info.platform)
        assertEquals("AbCd1234", info.title)
        val only = info.formats.single()
        assertEquals("mp4", only.formatId)
        assertEquals("mp4", only.ext)
        assertNull(only.height)
        assertTrue(only.hasVideo)
        // audio_ext "none" is ignored for direct video files.
        assertTrue(only.hasAudio)
        assertNull(info.fileSizeBytes)
    }

    @Test
    fun `generic direct mp3 is audio only and reports its size`() {
        val info = parse("generic-direct-mp3.json")
        assertTrue(info.directFile)
        val only = info.formats.single()
        assertFalse(only.hasVideo)
        assertTrue(only.hasAudio)
        assertEquals(8_600_000L, info.fileSizeBytes)
    }

    @Test
    fun `generic mixed keeps both formats`() {
        val info = parse("generic-mixed.json")
        assertFalse(info.directFile)
        assertNull(info.fileSizeBytes)
        assertEquals(720, info.formats.single { it.formatId == "hls-720" }.height)
        val unknown = info.formats.single { it.formatId == "direct" }
        assertTrue(unknown.hasVideo)
        assertNull(unknown.height)
    }

    private fun classify(
        vcodec: String? = null,
        acodec: String? = null,
        ext: String? = null,
        width: Int? = null,
        height: Int? = null,
        videoExt: String? = null,
        audioExt: String? = null,
        formatNote: String? = null,
    ): Pair<String?, String?>? = YtDlpFormatJson(
        formatId = "f",
        ext = ext,
        vcodec = vcodec,
        acodec = acodec,
        width = width,
        height = height,
        videoExt = videoExt,
        audioExt = audioExt,
        formatNote = formatNote,
    ).toMediaFormat()?.let { it.videoCodec to it.audioCodec }

    @Test
    fun `classification table`() {
        // 1. vcodec none -> audio only.
        assertEquals(null to "opus", classify(vcodec = "none", acodec = "opus", ext = "webm"))
        assertEquals(null to "unknown", classify(vcodec = "none", ext = "m4a"))
        assertNull(classify(vcodec = "none", acodec = "none", ext = "jpg"))
        // 2. vcodec set.
        assertEquals("avc1" to "mp4a", classify(vcodec = "avc1", acodec = "mp4a"))
        assertEquals("avc1" to null, classify(vcodec = "avc1", acodec = "none"))
        assertEquals("avc1" to null, classify(vcodec = "avc1"))
        // 3. dimensions.
        assertEquals("unknown" to "unknown", classify(width = 640, height = 360, ext = "mp4"))
        assertEquals("unknown" to null, classify(acodec = "none", height = 360))
        // 4. video_ext set (audio_ext none ignored).
        assertEquals("unknown" to "unknown", classify(ext = "mp4", videoExt = "mp4", audioExt = "none"))
        assertEquals("unknown" to "unknown", classify(ext = "unknown_video", videoExt = "webm"))
        // 5. no codec info + video extension.
        assertEquals("unknown" to "unknown", classify(ext = "MKV"))
        assertEquals("unknown" to "unknown", classify(ext = "ts"))
        // 6. audio evidence.
        assertEquals(null to "unknown", classify(ext = "mp3", videoExt = "none", audioExt = "mp3"))
        assertEquals(null to "unknown", classify(ext = "flac"))
        assertEquals(null to "aac", classify(acodec = "aac", ext = "aac"))
        // 7. nothing known -> dropped.
        assertNull(classify(ext = "bin"))
        assertNull(classify(ext = "pdf", videoExt = "none", audioExt = "none"))
        // Storyboards are still dropped.
        assertNull(classify(vcodec = "none", acodec = "none", ext = "mhtml", width = 160, height = 90))
        assertNull(classify(ext = "mp4", videoExt = "mp4", formatNote = "storyboard"))
    }
}
