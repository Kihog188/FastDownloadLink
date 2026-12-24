package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpArgsTest {

    private fun tokens(choice: FormatChoice, directFile: Boolean = false) =
        YtDlpArgs.toTokens(YtDlpArgs.downloadOptions(choice, "/data/tmp/42/", directFile))

    private fun List<String>.valueOf(option: String): String? = indexOf(option).takeIf { it >= 0 }?.let { getOrNull(it + 1) }

    @Test
    fun `info options`() {
        assertEquals(
            listOf("-J", "--no-playlist", "--flat-playlist", "--no-warnings", "--socket-timeout", "15"),
            YtDlpArgs.toTokens(YtDlpArgs.infoOptions()),
        )
    }

    @Test
    fun `common download options`() {
        val t = tokens(FormatChoice.Video(720))
        listOf("--no-playlist", "--no-mtime", "--newline", "--no-warnings", "--continue").forEach {
            assertTrue(it, it in t)
        }
        assertEquals("30", t.valueOf("--socket-timeout"))
        assertEquals("3", t.valueOf("--retries"))
        assertEquals("3", t.valueOf("--fragment-retries"))
        assertEquals("3", t.valueOf("--concurrent-fragments"))
        assertEquals("/data/tmp/42/%(id)s.%(ext)s", t.valueOf("-o"))
        // Never use --print: it implies --quiet and removes progress lines.
        assertFalse("--print" in t)
    }

    @Test
    fun `video uses res sort capped to the chosen height and merges to mp4`() {
        val t = tokens(FormatChoice.Video(720))
        assertEquals("bv*+ba/b", t.valueOf("-f"))
        assertEquals("res:720,vcodec:h264,acodec:aac,ext:mp4:m4a", t.valueOf("-S"))
        assertEquals("mp4", t.valueOf("--merge-output-format"))
        assertFalse("-x" in t)
    }

    @Test
    fun `video height above 1080 is capped`() {
        assertEquals("res:1080,vcodec:h264,acodec:aac,ext:mp4:m4a", tokens(FormatChoice.Video(2160)).valueOf("-S"))
    }

    @Test
    fun `m4a audio`() {
        val t = tokens(FormatChoice.Audio(AudioContainer.M4A))
        assertEquals("ba[ext=m4a]/ba[acodec^=mp4a]/ba/b", t.valueOf("-f"))
        assertTrue("-x" in t)
        assertEquals("m4a", t.valueOf("--audio-format"))
        assertFalse("--audio-quality" in t)
    }

    @Test
    fun `mp3 audio at 192k`() {
        val t = tokens(FormatChoice.Audio(AudioContainer.MP3))
        assertEquals("ba/b", t.valueOf("-f"))
        assertTrue("-x" in t)
        assertEquals("mp3", t.valueOf("--audio-format"))
        assertEquals("192K", t.valueOf("--audio-quality"))
    }

    @Test
    fun `original of a direct file downloads one format as delivered without merge, sort or extraction`() {
        val t = tokens(FormatChoice.Original, directFile = true)
        assertEquals("b/bv*/ba", t.valueOf("-f"))
        assertEquals("never", t.valueOf("--fixup"))
        listOf("-S", "--merge-output-format", "-x", "--audio-format", "--audio-quality", "--recode-video").forEach {
            assertFalse(it, it in t)
        }
        assertFalse(t.valueOf("-f")!!.contains("+"))
        // Common options are still present.
        assertTrue("--continue" in t)
    }

    @Test
    fun `original of a non direct source never picks video only and keeps the default fixup`() {
        val t = tokens(FormatChoice.Original, directFile = false)
        assertEquals("b/ba", t.valueOf("-f"))
        assertFalse("--fixup" in t)
        assertFalse(t.valueOf("-f")!!.contains("bv"))
        listOf("-S", "--merge-output-format", "-x", "--audio-format", "--recode-video").forEach {
            assertFalse(it, it in t)
        }
    }

    @Test
    fun `direct flag does not change video and audio choices`() {
        listOf(FormatChoice.Video(720), FormatChoice.Audio(AudioContainer.M4A), FormatChoice.Audio(AudioContainer.MP3)).forEach {
            assertEquals(tokens(it, directFile = false), tokens(it, directFile = true))
        }
    }
}
