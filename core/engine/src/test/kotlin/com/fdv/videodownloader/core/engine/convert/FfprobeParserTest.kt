package com.fdv.videodownloader.core.engine.convert

import com.fdv.videodownloader.core.engine.convert.ConvertFixtures.media
import com.fdv.videodownloader.core.engine.convert.ConvertFixtures.video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FfprobeParserTest {

    @Test
    fun `4k hevc main10 with aac`() {
        val m = media("probe-4k-hevc-main10.json")
        val v = m.video!!
        assertEquals(0, v.streamIndex)
        assertEquals("hevc", v.codec)
        assertEquals("Main 10", v.profile)
        assertEquals(10, v.bitDepth)
        assertEquals(ChromaFormat.YUV420, v.chroma)
        assertEquals(VideoSize(3840, 2160), v.displaySize)
        assertEquals(24000.0 / 1001, v.fps!!, 1e-9)
        assertEquals(SourceAudio(1, "aac"), m.audio)
        assertEquals(10.6, m.durationSeconds!!, 1e-9)
        assertEquals("hevc Main 10 yuv420p10le 3840x2160 23.976fps", v.summary())
    }

    @Test
    fun `cover art stream is skipped as main video`() {
        val m = media("probe-cover-art-first.json")
        assertEquals(1, m.video!!.streamIndex)
        assertEquals("hevc", m.video!!.codec)
        assertEquals(2, m.audio!!.streamIndex)
    }

    @Test
    fun `only cover art and audio means no video`() {
        val m = media("probe-cover-art-only.json")
        assertNull(m.video)
        assertEquals("mp3", m.audio!!.codec)
    }

    @Test
    fun `bit depth and chroma come from bits_per_raw_sample or pix_fmt`() {
        assertEquals(8, video("probe-1080p-h264-high.json").bitDepth)
        assertEquals(10, video("probe-480p-h264-high10.json").bitDepth)
        val v422 = video("probe-1080p-hevc-422.json")
        assertEquals(ChromaFormat.YUV422, v422.chroma)
        assertEquals(10, v422.bitDepth)
        assertEquals(10, video("probe-vp9-profile2-1080p.json").bitDepth)

        assertEquals(10, FfprobeParser.bitDepthOf("p010le"))
        assertEquals(12, FfprobeParser.bitDepthOf("yuv444p12le"))
        assertEquals(8, FfprobeParser.bitDepthOf("nv12"))
        assertEquals(8, FfprobeParser.bitDepthOf(null))
        assertEquals(ChromaFormat.YUV420, FfprobeParser.chromaOf("yuvj420p"))
        assertEquals(ChromaFormat.YUV420, FfprobeParser.chromaOf("p010le"))
        assertEquals(ChromaFormat.YUV444, FfprobeParser.chromaOf("gbrp10le"))
        assertEquals(ChromaFormat.MONOCHROME, FfprobeParser.chromaOf("gray"))
        assertEquals(ChromaFormat.UNKNOWN, FfprobeParser.chromaOf(null))
        assertEquals(ChromaFormat.UNKNOWN, FfprobeParser.chromaOf("rgb24"))
    }

    @Test
    fun `rotation 90 swaps the display size`() {
        val v = video("probe-rotated-90.json")
        assertEquals(270, v.rotationDegrees)
        assertEquals(VideoSize(1920, 1080), v.codedSize)
        assertEquals(VideoSize(1080, 1920), v.displaySize)
        assertEquals(30000.0 / 1001, v.fps!!, 1e-9)
    }

    @Test
    fun `portrait video is portrait without rotation`() {
        val v = video("probe-portrait-hevc-1080x1920.json")
        assertEquals(0, v.rotationDegrees)
        assertEquals(VideoSize(1080, 1920), v.displaySize)
    }

    @Test
    fun `frame rates`() {
        assertEquals(24000.0 / 1001, FfprobeParser.frameRate("24000/1001")!!, 1e-9)
        assertEquals(25.0, FfprobeParser.frameRate("25")!!, 1e-9)
        assertNull(FfprobeParser.frameRate("0/0"))
        assertNull(FfprobeParser.frameRate("30/0"))
        assertNull(FfprobeParser.frameRate(null))
        assertNull(FfprobeParser.frameRate("N/A"))
        assertEquals(240.0, FfprobeParser.frameRate("240/1")!!, 1e-9)
        assertNull(FfprobeParser.frameRate("241/1"))
        assertNull(FfprobeParser.frameRate("90000/1"))
    }

    @Test
    fun `implausible average frame rate falls back to r_frame_rate, else unknown`() {
        val fallback = """{"streams":[{"index":0,"codec_type":"video","codec_name":"hevc","width":3840,"height":2160,
            "avg_frame_rate":"90000/1","r_frame_rate":"60/1"}]}"""
        assertEquals(60.0, FfprobeParser.parse(fallback).video!!.fps!!, 1e-9)
        val unknown = """{"streams":[{"index":0,"codec_type":"video","codec_name":"hevc","width":3840,"height":2160,
            "avg_frame_rate":"1000/1","r_frame_rate":"90000/1"}]}"""
        assertNull(FfprobeParser.parse(unknown).video!!.fps)
    }

    @Test
    fun `duration from format, else from the video stream`() {
        // No stream duration in Matroska; format has it.
        assertEquals(1432.512, media("probe-mkv-opus.json").durationSeconds!!, 1e-9)
        val noFormat = """{"streams":[{"index":0,"codec_type":"video","codec_name":"h264","width":640,"height":360,
            "duration":"5.5"}]}"""
        assertEquals(5.5, FfprobeParser.parse(noFormat).durationSeconds!!, 1e-9)
        val none = """{"streams":[{"index":0,"codec_type":"video","codec_name":"h264","width":640,"height":360}],
            "format":{"duration":"N/A"}}"""
        assertNull(FfprobeParser.parse(none).durationSeconds)
    }

    @Test
    fun `mkv with opus and subtitles picks the first audio stream`() {
        val m = media("probe-mkv-opus.json")
        assertEquals(SourceAudio(1, "opus"), m.audio)
        assertEquals(VideoSize(3840, 1600), m.video!!.displaySize)
    }

    @Test
    fun `no audio`() {
        val m = media("probe-no-audio.json")
        assertNull(m.audio)
        assertEquals("h264", m.video!!.codec)
    }

    @Test
    fun `broken output is an error`() {
        expectProbeError { media("probe-broken.json") }
        expectProbeError { FfprobeParser.parse("Invalid data found when processing input") }
        expectProbeError { FfprobeParser.parse("") }
    }

    @Test
    fun `warnings before the json document are skipped`() {
        val text = "[mov,mp4 @ 0x7b] stream 1, missing mandatory atoms\n" + ConvertFixtures.json("probe-no-audio.json")
        assertEquals("h264", FfprobeParser.parse(text).video!!.codec)
    }

    private fun expectProbeError(block: () -> Unit) {
        try {
            block()
            fail("expected ProbeException")
        } catch (e: ProbeException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }
}
