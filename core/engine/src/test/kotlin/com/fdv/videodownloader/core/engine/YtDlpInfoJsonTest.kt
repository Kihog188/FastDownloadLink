package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.engine.dto.YtDlpInfoParser
import com.fdv.videodownloader.core.engine.dto.platformForExtractor
import com.fdv.videodownloader.core.engine.dto.toMediaInfo
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import org.junit.Assert.assertEquals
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
}
