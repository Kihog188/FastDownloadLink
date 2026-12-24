package com.fdv.videodownloader.core.engine.convert

import android.media.MediaCodecInfo.CodecProfileLevel
import com.fdv.videodownloader.core.engine.convert.ConvertFixtures.A22
import com.fdv.videodownloader.core.engine.convert.ConvertFixtures.decoder
import com.fdv.videodownloader.core.engine.convert.ConvertFixtures.video
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayabilityCheckerTest {

    private fun playable(name: String, decoders: List<DecoderInfo> = A22) =
        PlayabilityChecker.isPlayable(video(name), decoders)

    private fun source(
        codec: String,
        profile: String?,
        width: Int,
        height: Int,
        bitDepth: Int = 8,
        chroma: ChromaFormat = ChromaFormat.YUV420,
        fps: Double? = 30.0,
    ) = SourceVideo(0, codec, profile, null, bitDepth, chroma, VideoSize(width, height), 0, fps)

    @Test
    fun `1080p h264 high is playable`() {
        assertTrue(playable("probe-1080p-h264-high.json"))
        assertTrue(playable("probe-no-audio.json"))
    }

    @Test
    fun `4k hevc main10 is not playable even with a software decoder`() {
        assertFalse(playable("probe-4k-hevc-main10.json"))
        assertFalse(playable("probe-cover-art-first.json"))
    }

    @Test
    fun `480p h264 high10 is not playable`() {
        assertFalse(playable("probe-480p-h264-high10.json"))
    }

    @Test
    fun `portrait hevc is playable when the rotated size is supported`() {
        assertTrue(playable("probe-portrait-hevc-1080x1920.json"))
        assertTrue(playable("probe-rotated-90.json"))
    }

    @Test
    fun `422 vp9 profile 2 and av1 are not playable`() {
        assertFalse(playable("probe-1080p-hevc-422.json"))
        assertFalse(playable("probe-vp9-profile2-1080p.json"))
        assertFalse(playable("probe-av1-1080p.json"))
        // Wider than the AVC decoder.
        assertFalse(playable("probe-mkv-opus.json"))
    }

    @Test
    fun `a hardware hevc main10 decoder makes 1440p main10 playable`() {
        val src = source("hevc", "Main 10", 2560, 1440, bitDepth = 10)
        assertFalse(PlayabilityChecker.isPlayable(src, A22))
        val withMain10 = A22 + decoder(
            "video/hevc",
            setOf(CodecProfileLevel.HEVCProfileMain, CodecProfileLevel.HEVCProfileMain10),
            2560, 1440, 30.0,
        )
        assertTrue(PlayabilityChecker.isPlayable(src, withMain10))
        // 4K still too large for it.
        assertFalse(PlayabilityChecker.isPlayable(source("hevc", "Main 10", 3840, 2160, bitDepth = 10), withMain10))
    }

    @Test
    fun `software decoders never count`() {
        val softwareOnly = listOf(
            decoder("video/avc", setOf(CodecProfileLevel.AVCProfileHigh), 4096, 2304, 120.0, hardware = false),
        )
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High", 854, 480), softwareOnly))
    }

    @Test
    fun `frame rate above the decoder limit is not playable`() {
        assertTrue(PlayabilityChecker.isPlayable(source("hevc", "Main", 1920, 1080, fps = 30.0), A22))
        assertFalse(PlayabilityChecker.isPlayable(source("hevc", "Main", 1920, 1080, fps = 60.0), A22))
        // Unknown fps: size only.
        assertTrue(PlayabilityChecker.isPlayable(source("hevc", "Main", 1920, 1080, fps = null), A22))
    }

    @Test
    fun `h264 profiles`() {
        assertTrue(PlayabilityChecker.isPlayable(source("h264", "Constrained Baseline", 1280, 720), A22))
        assertTrue(PlayabilityChecker.isPlayable(source("h264", "Main", 1280, 720), A22))
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High 4:2:2", 1280, 720), A22))
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High 4:4:4 Predictive", 1280, 720), A22))
        val mainOnly = listOf(decoder("video/avc", setOf(CodecProfileLevel.AVCProfileMain), 1920, 1088, 60.0))
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High", 1280, 720), mainOnly))
        assertTrue(PlayabilityChecker.isPlayable(source("h264", "Baseline", 1280, 720), mainOnly))
    }

    @Test
    fun `missing profile means the base profile for 8-bit and unplayable above`() {
        assertTrue(PlayabilityChecker.isPlayable(source("h264", null, 1280, 720), A22))
        assertTrue(PlayabilityChecker.isPlayable(source("vp9", null, 1280, 720), A22))
        assertFalse(PlayabilityChecker.isPlayable(source("hevc", null, 1280, 720, bitDepth = 10), A22))
    }

    @Test
    fun `a decoder listing no profiles only takes 8-bit base profile sources`() {
        val noProfiles = listOf(decoder("video/avc", emptySet(), 1920, 1088, 60.0))
        assertTrue(PlayabilityChecker.isPlayable(source("h264", "Main", 1280, 720), noProfiles))
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High", 1280, 720), noProfiles))
        val vp8 = listOf(decoder("video/x-vnd.on2.vp8", emptySet(), 1920, 1088, 60.0))
        assertTrue(PlayabilityChecker.isPlayable(source("vp8", null, 1280, 720), vp8))
        assertFalse(PlayabilityChecker.isPlayable(source("vp8", null, 1280, 720, bitDepth = 10), vp8))
    }

    @Test
    fun `chroma rules`() {
        assertTrue(PlayabilityChecker.isPlayable(source("h264", "High", 1280, 720, chroma = ChromaFormat.UNKNOWN), A22))
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High", 1280, 720, chroma = ChromaFormat.MONOCHROME), A22))
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High", 1280, 720, chroma = ChromaFormat.YUV444), A22))
    }

    @Test
    fun `unknown codecs are not playable`() {
        assertFalse(PlayabilityChecker.isPlayable(source("prores", "HQ", 1280, 720), A22))
        assertFalse(PlayabilityChecker.isPlayable(source("vc1", null, 1280, 720), A22))
    }

    @Test
    fun `empty decoder list plays nothing`() {
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High", 1280, 720), emptyList()))
    }

    @Test
    fun `a throwing capability check counts as unsupported`() {
        val broken = listOf(
            DecoderInfo("x", "video/avc", true, setOf(CodecProfileLevel.AVCProfileHigh)) { _, _, _ -> error("boom") },
        )
        assertFalse(PlayabilityChecker.isPlayable(source("h264", "High", 1280, 720), broken))
    }

    @Test
    fun `hardware detection by name before api 29`() {
        assertFalse(MediaCodecDecoderCatalog.isHardwareByName("OMX.google.h264.decoder"))
        assertFalse(MediaCodecDecoderCatalog.isHardwareByName("c2.android.hevc.decoder"))
        assertFalse(MediaCodecDecoderCatalog.isHardwareByName("OMX.ffmpeg.hevc.decoder"))
        assertFalse(MediaCodecDecoderCatalog.isHardwareByName("OMX.SEC.hevc.sw.dec"))
        assertFalse(MediaCodecDecoderCatalog.isHardwareByName("OMX.vendor.avc.decoder.sw"))
        assertTrue(MediaCodecDecoderCatalog.isHardwareByName("OMX.MTK.VIDEO.DECODER.HEVC"))
        assertTrue(MediaCodecDecoderCatalog.isHardwareByName("c2.mtk.avc.decoder"))
    }
}
