package com.fdv.videodownloader.core.engine.convert

import com.fdv.videodownloader.core.engine.convert.ConvertFixtures.media
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversionArgsTest {

    private val mib = 1024L * 1024L
    private val source = File("/data/no_backup/downloads/1/done/clip.mkv")
    private val output = File("/data/no_backup/downloads/1/conv/converted.mp4")

    private fun plan(fixture: String): ConversionPlan.Convert {
        val m = media(fixture)
        val v = m.video!!
        return ConversionPlan.Convert(source, v, m.audio, ConversionArgs.targetSize(v.displaySize), m.durationSeconds)
    }

    private fun plan(width: Int, height: Int, audio: String? = "aac"): ConversionPlan.Convert {
        val v = SourceVideo(0, "hevc", "Main 10", "yuv420p10le", 10, ChromaFormat.YUV420, VideoSize(width, height), 0, 30.0)
        return ConversionPlan.Convert(source, v, audio?.let { SourceAudio(1, it) }, ConversionArgs.targetSize(v.displaySize), 10.0)
    }

    @Test
    fun `target size table`() {
        assertEquals(VideoSize(1280, 720), ConversionArgs.targetSize(VideoSize(3840, 2160)))
        assertEquals(VideoSize(720, 1280), ConversionArgs.targetSize(VideoSize(2160, 3840)))
        assertEquals(VideoSize(1366, 720), ConversionArgs.targetSize(VideoSize(4096, 2160)))
        assertEquals(VideoSize(1728, 720), ConversionArgs.targetSize(VideoSize(1920, 800)))
        assertEquals(VideoSize(854, 480), ConversionArgs.targetSize(VideoSize(854, 480)))
        assertEquals(VideoSize(852, 480), ConversionArgs.targetSize(VideoSize(853, 480)))
    }

    @Test
    fun `target size never upscales and handles squares and odd sides`() {
        assertEquals(VideoSize(1280, 720), ConversionArgs.targetSize(VideoSize(1280, 720)))
        assertEquals(VideoSize(720, 720), ConversionArgs.targetSize(VideoSize(1080, 1080)))
        assertEquals(VideoSize(640, 358), ConversionArgs.targetSize(VideoSize(641, 359)))
    }

    @Test
    fun `output estimate in MiB`() {
        // 10.6 s * 0.75 MiB = 7.95 MiB -> minimum 10 MiB.
        assertEquals(10 * mib, ConversionArgs.estimateOutputBytes(10.6, 23.976, 5_000_000_000))
        // 3600 s * 0.75 MiB = 2700 MiB.
        assertEquals(2700 * mib, ConversionArgs.estimateOutputBytes(3600.0, 30.0, 1))
        // Unknown duration: the source size, whatever the fps.
        assertEquals(123_456_789L, ConversionArgs.estimateOutputBytes(null, 60.0, 123_456_789L))
        assertEquals(50 * mib, ConversionArgs.FREE_SPACE_MARGIN_BYTES)
    }

    @Test
    fun `output estimate scales with fps above 30`() {
        // 120 s @ 48 fps: 120 * 0.75 * 1.6 = 144 MiB (a real 4K48 source gave about 132 MiB).
        assertEquals(144 * mib, ConversionArgs.estimateOutputBytes(120.0, 48.0, 1))
        // 60 fps doubles the rate: 100 s * 1.5 MiB.
        assertEquals(150 * mib, ConversionArgs.estimateOutputBytes(100.0, 60.0, 1))
        // Up to 30 fps, and unknown or invalid fps, use the base rate.
        assertEquals(75 * mib, ConversionArgs.estimateOutputBytes(100.0, 23.976, 1))
        assertEquals(75 * mib, ConversionArgs.estimateOutputBytes(100.0, null, 1))
        assertEquals(75 * mib, ConversionArgs.estimateOutputBytes(100.0, 0.0, 1))
        // The minimum still applies: 5 s @ 60 fps = 7.5 MiB -> 10 MiB.
        assertEquals(10 * mib, ConversionArgs.estimateOutputBytes(5.0, 60.0, 1))
    }

    @Test
    fun `4k source gets the full command`() {
        val args = ConversionArgs.ffmpegArgs(plan("probe-4k-hevc-main10.json"), output)
        assertEquals(
            listOf(
                "-hide_banner", "-nostdin", "-loglevel", "error", "-y",
                "-skip_loop_filter", "all",
                "-i", source.absolutePath,
                "-map", "0:0", "-map", "0:1",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "23", "-pix_fmt", "yuv420p",
                "-vf", "scale=1280:720:flags=fast_bilinear",
                "-c:a", "copy",
                "-max_muxing_queue_size", "1024",
                "-movflags", "+faststart",
                "-progress", "pipe:1", "-nostats",
                "-f", "mp4", output.absolutePath,
            ),
            args,
        )
    }

    @Test
    fun `skip_loop_filter comes before the input`() {
        val args = ConversionArgs.ffmpegArgs(plan("probe-4k-hevc-main10.json"), output)
        assertTrue(args.indexOf("-skip_loop_filter") < args.indexOf("-i"))
        assertEquals("all", args[args.indexOf("-skip_loop_filter") + 1])
    }

    @Test
    fun `cover art first maps the real video stream`() {
        val args = ConversionArgs.ffmpegArgs(plan("probe-cover-art-first.json"), output)
        val maps = args.withIndex().filter { it.value == "-map" }.map { args[it.index + 1] }
        assertEquals(listOf("0:1", "0:2"), maps)
    }

    @Test
    fun `scale only when the size changes`() {
        assertFalse("-vf" in ConversionArgs.ffmpegArgs(plan(854, 480), output))
        val odd = ConversionArgs.ffmpegArgs(plan(853, 480), output)
        assertEquals("scale=852:480:flags=fast_bilinear", odd[odd.indexOf("-vf") + 1])
    }

    @Test
    fun `audio copy, re-encode or none`() {
        fun audioArgs(codec: String?): List<String> {
            val args = ConversionArgs.ffmpegArgs(plan(1920, 1080, codec), output)
            val start = args.indexOfFirst { it == "-c:a" || it == "-an" }
            val end = args.indexOf("-max_muxing_queue_size")
            return args.subList(start, end)
        }
        assertEquals(listOf("-c:a", "copy"), audioArgs("aac"))
        assertEquals(listOf("-c:a", "copy"), audioArgs("mp3"))
        assertEquals(listOf("-c:a", "aac", "-b:a", "128k"), audioArgs("opus"))
        assertEquals(listOf("-c:a", "aac", "-b:a", "128k"), audioArgs("ac3"))
        assertEquals(listOf("-c:a", "aac", "-b:a", "128k"), audioArgs("pcm_s16le"))
        assertEquals(listOf("-an"), audioArgs(null))
        // Only one audio stream is mapped.
        assertEquals(2, ConversionArgs.ffmpegArgs(plan(1920, 1080, "aac"), output).count { it == "-map" })
        assertEquals(1, ConversionArgs.ffmpegArgs(plan(1920, 1080, null), output).count { it == "-map" })
    }

    @Test
    fun `mkv with opus is re-encoded to aac`() {
        val args = ConversionArgs.ffmpegArgs(plan("probe-mkv-opus.json"), output)
        assertTrue(args.containsAll(listOf("-c:a", "aac", "-b:a", "128k")))
        assertEquals("scale=1728:720:flags=fast_bilinear", args[args.indexOf("-vf") + 1])
    }

    @Test
    fun `forbidden arguments are absent`() {
        val args = ConversionArgs.ffmpegArgs(plan("probe-4k-hevc-main10.json"), output)
        val joined = args.joinToString(" ")
        assertFalse(joined.contains("h264_mediacodec"))
        assertFalse(joined.contains("medium"))
        assertFalse(joined.contains("tonemap"))
        assertFalse("-r" in args)
        assertTrue(joined.contains("-movflags +faststart"))
        assertTrue(joined.contains("-progress pipe:1 -nostats"))
        assertTrue(args.last().endsWith(".mp4"))
    }
}
