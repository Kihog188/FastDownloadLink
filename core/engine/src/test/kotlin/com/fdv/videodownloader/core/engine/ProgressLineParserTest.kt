package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.engine.ProgressLineParser.ParsedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressLineParserTest {

    @Test
    fun `approximate size with fragments`() {
        val parsed = ProgressLineParser.parse("[download]  45.3% of ~ 10.00MiB at  1.23MiB/s ETA 00:05 (frag 3/20)")
        parsed as ParsedLine.Progress
        assertEquals(45.3f, parsed.percent, 0.001f)
        assertEquals(10L * 1024 * 1024, parsed.totalBytes)
        assertEquals((1.23 * 1024 * 1024).toLong(), parsed.bytesPerSecond)
        assertEquals(5L, parsed.etaSeconds)
        assertEquals((10L * 1024 * 1024 * 0.453).toLong(), parsed.downloadedBytes)
    }

    @Test
    fun `exact size and hour eta`() {
        val parsed = ProgressLineParser.parse("[download]  12.5% of 1.50GiB at 300.00KiB/s ETA 01:02:03") as ParsedLine.Progress
        assertEquals((1.5 * 1024 * 1024 * 1024).toLong(), parsed.totalBytes)
        assertEquals(300L * 1024, parsed.bytesPerSecond)
        assertEquals(3723L, parsed.etaSeconds)
    }

    @Test
    fun `finished line has no eta`() {
        val parsed = ProgressLineParser.parse("[download] 100% of   10.00MiB in 00:00:03 at 2.95MiB/s") as ParsedLine.Progress
        assertEquals(100f, parsed.percent, 0f)
        assertNull(parsed.etaSeconds)
        assertEquals((2.95 * 1024 * 1024).toLong(), parsed.bytesPerSecond)
    }

    @Test
    fun `unknown speed and eta`() {
        val parsed = ProgressLineParser.parse("[download]   0.0% of ~  1.23GiB at  Unknown B/s ETA Unknown") as ParsedLine.Progress
        assertEquals(0f, parsed.percent, 0f)
        assertNull(parsed.bytesPerSecond)
        assertNull(parsed.etaSeconds)
    }

    @Test
    fun `processing lines`() {
        listOf(
            "[Merger] Merging formats into \"/x/abc.mp4\"",
            "[ExtractAudio] Destination: /x/abc.mp3",
            "[FixupM3u8] Fixing MPEG-TS in MP4 container of \"/x/abc.mp4\"",
            "[FixupM4a] Correcting container of \"/x/abc.m4a\"",
            "[VideoRemuxer] Remuxing video from webm to mp4",
            "[ffmpeg] Merging formats",
        ).forEach { assertTrue(it, ProgressLineParser.parse(it) == ParsedLine.Processing) }
    }

    @Test
    fun `other lines`() {
        listOf(
            "[youtube] abc: Downloading webpage",
            "[download] Destination: /x/abc.f137.mp4",
            "",
        ).forEach { assertTrue(it, ProgressLineParser.parse(it) == ParsedLine.Other) }
    }

    @Test
    fun `decimal units`() {
        assertEquals(1_500_000L, ProgressLineParser.toBytes("1.5", "MB"))
        assertEquals(2048L, ProgressLineParser.toBytes("2", "KiB"))
        assertNull(ProgressLineParser.toBytes("2", "XB"))
    }
}
