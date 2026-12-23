package com.fdv.videodownloader.core.engine

import org.junit.Assert.assertEquals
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
}
