package com.fdv.videodownloader.core.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OutputFileTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(name: String, modified: Long) = tmp.newFile(name).apply {
        writeText("x")
        setLastModified(modified)
    }

    @Test
    fun `picks the finished file and ignores partial and intermediate files`() {
        file("abc.f137.mp4.part", 3_000)
        file("abc.f140.m4a", 2_000)
        file("abc.mp4.ytdl", 4_000)
        val result = file("abc.mp4", 1_000)
        assertEquals(result, YoutubeDlEngine.findOutputFile(tmp.root))
    }

    @Test
    fun `nothing finished returns null`() {
        file("abc.mp4.part", 1_000)
        file("abc.mp4.part-Frag3", 1_000)
        assertNull(YoutubeDlEngine.findOutputFile(tmp.root))
    }

    @Test
    fun `an mkv beside its complete source is an unfinished remux`() {
        file("abc.mp4", 1_000)
        val mkv = file("abc.mkv", 2_000)
        assertEquals(mkv, YoutubeDlEngine.leftoverRemux(tmp.root))
    }

    @Test
    fun `an mkv without a complete source is kept`() {
        file("abc.mkv", 2_000)
        assertNull(YoutubeDlEngine.leftoverRemux(tmp.root))
        // Streams of a merge, a partial download and another item are not the source of a remux.
        file("abc.f137.mp4", 1_000)
        file("abc.f140.m4a", 1_000)
        file("abc.mp4.part", 1_000)
        file("xyz.mp4", 1_000)
        assertNull(YoutubeDlEngine.leftoverRemux(tmp.root))
    }

    @Test
    fun `no mkv means nothing to clean`() {
        file("abc.mp4", 1_000)
        assertNull(YoutubeDlEngine.leftoverRemux(tmp.root))
        assertNull(YoutubeDlEngine.leftoverRemux(File(tmp.root, "missing")))
    }

    @Test
    fun `text responses and files without extension are non-media`() {
        listOf("abc.html", "abc.HTM", "abc.json", "abc.txt", "abc.php", "abc").forEach {
            assertTrue(it, YoutubeDlEngine.isNonMediaOutput(File(it)))
        }
        listOf("abc.mp4", "abc.MKV", "abc.mp3", "abc.webm", "abc.bin").forEach {
            assertFalse(it, YoutubeDlEngine.isNonMediaOutput(File(it)))
        }
    }

    private fun bytesFile(name: String, vararg bytes: Int) = tmp.newFile(name).apply {
        writeBytes(ByteArray(bytes.size) { bytes[it].toByte() } + ByteArray(64))
    }

    @Test
    fun `unknown_video is renamed after its container`() {
        val mp4 = bytesFile("abc.unknown_video", 0, 0, 0, 0x18, 'f'.code, 't'.code, 'y'.code, 'p'.code, 'i'.code, 's'.code, 'o'.code, 'm'.code)
        val renamed = YoutubeDlEngine.withKnownExtension(mp4)
        assertEquals("abc.mp4", renamed.name)
        assertTrue(renamed.exists())
        assertFalse(mp4.exists())
    }

    @Test
    fun `a file without extension that is an html page becomes html and counts as non-media`() {
        val page = tmp.newFile("abc").apply { writeText("<!DOCTYPE html><html><body>captcha</body></html>") }
        val renamed = YoutubeDlEngine.withKnownExtension(page)
        assertEquals("abc.html", renamed.name)
        assertTrue(YoutubeDlEngine.isNonMediaOutput(renamed))
    }

    @Test
    fun `known extensions and unrecognised files are left alone`() {
        val mkv = bytesFile("abc.mkv", 0, 0, 0, 0x18, 'f'.code, 't'.code, 'y'.code, 'p'.code)
        assertEquals(mkv, YoutubeDlEngine.withKnownExtension(mkv))
        val noise = bytesFile("xyz.unknown_video", 1, 2, 3, 4, 5, 6, 7, 8)
        assertEquals(noise, YoutubeDlEngine.withKnownExtension(noise))
    }
}
