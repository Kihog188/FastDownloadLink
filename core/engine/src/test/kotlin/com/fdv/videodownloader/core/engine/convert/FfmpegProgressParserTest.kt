package com.fdv.videodownloader.core.engine.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FfmpegProgressParserTest {

    private fun block(outUs: Long, end: Boolean = false) = listOf(
        "frame=120",
        "fps=10.5",
        "stream_0_0_q=-1.0",
        "bitrate=2700.1kbits/s",
        "total_size=1234567",
        "out_time_us=$outUs",
        "out_time_ms=$outUs",
        "out_time=00:00:05.000000",
        "dup_frames=0",
        "drop_frames=0",
        "speed=0.88x",
        "progress=${if (end) "end" else "continue"}",
    )

    @Test
    fun `fraction increases and is floored to whole percent`() {
        val p = FfmpegProgressParser(10.0)
        assertNull(p.fraction)
        block(1_234_000).forEach { assertTrue(it, p.accept(it)) }
        assertEquals(0.12f, p.fraction)
        block(4_567_000).forEach { p.accept(it) }
        assertEquals(0.45f, p.fraction)
    }

    @Test
    fun `clamped to 99 percent even past the duration and at the end`() {
        val p = FfmpegProgressParser(10.0)
        block(9_999_000).forEach { p.accept(it) }
        assertEquals(0.99f, p.fraction)
        block(12_000_000, end = true).forEach { p.accept(it) }
        assertEquals(0.99f, p.fraction)
    }

    @Test
    fun `never decreases on out of order values`() {
        val p = FfmpegProgressParser(10.0)
        p.accept("out_time_us=5000000")
        p.accept("out_time_us=3000000")
        assertEquals(0.5f, p.fraction)
    }

    @Test
    fun `N_A and negative values are ignored`() {
        val p = FfmpegProgressParser(10.0)
        assertTrue(p.accept("out_time_us=N/A"))
        assertTrue(p.accept("out_time_us=-23000"))
        assertNull(p.fraction)
        p.accept("out_time_us=1000000")
        assertEquals(0.1f, p.fraction)
    }

    @Test
    fun `out_time_ms is the fallback and is in microseconds`() {
        val p = FfmpegProgressParser(10.0)
        p.accept("out_time_ms=2500000")
        assertEquals(0.25f, p.fraction)
        // Once out_time_us appears it wins.
        p.accept("out_time_us=3000000")
        p.accept("out_time_ms=9000000")
        assertEquals(0.3f, p.fraction)
    }

    @Test
    fun `unknown duration stays indeterminate`() {
        val p = FfmpegProgressParser(null)
        block(5_000_000).forEach { assertTrue(p.accept(it)) }
        assertNull(p.fraction)
        assertNull(FfmpegProgressParser(0.0).apply { accept("out_time_us=1") }.fraction)
    }

    @Test
    fun `error lines are not progress`() {
        val p = FfmpegProgressParser(10.0)
        assertFalse(p.accept("[libx264 @ 0x7f] broken ffmpeg default settings detected"))
        assertFalse(p.accept("Error while decoding stream #0:0: Invalid data found when processing input"))
        assertFalse(p.accept("x264 [error]: malloc of size 123 failed"))
        assertFalse(p.accept(""))
        assertFalse(p.accept("=5"))
    }
}
