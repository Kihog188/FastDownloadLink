package com.fdv.videodownloader.core.data.storage

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.FormatChoice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileStorageTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `illegal characters are replaced and quality suffix added`() {
        assertEquals(
            "a_b_c_d_e_f_g_h_i [1080p]",
            FileNames.baseName("a/b\\c:d*e?f\"g<h>i", FormatChoice.Video(1080)),
        )
        assertEquals("Song [MP3]", FileNames.baseName("  Song\n ", FormatChoice.Audio(AudioContainer.MP3)))
        assertEquals("video [M4A]", FileNames.baseName("...", FormatChoice.Audio(AudioContainer.M4A)))
    }

    @Test
    fun `base name is at most 120 characters`() {
        val name = FileNames.baseName("x".repeat(300), FormatChoice.Video(720))
        assertEquals(FileNames.MAX_BASE_LENGTH, name.length)
        assertTrue(name.endsWith(" [720p]"))
    }

    @Test
    fun `surrogate pairs are not split`() {
        val name = FileNames.baseName("\uD83C\uDFB5".repeat(200), FormatChoice.Video(720))
        assertFalse(Character.isHighSurrogate(name[name.length - " [720p]".length - 1]))
    }

    @Test
    fun `non latin titles stay within the byte limit`() {
        val titles = mapOf(
            "cjk" to "日本語のタイトル中文标题한국어제목".repeat(20),
            "thai" to "ภาษาไทยชื่อวิดีโอยาวมาก".repeat(20),
            "emoji" to "\uD83C\uDFB5\uD83D\uDE00\uD83D\uDC4D\uD83C\uDFFD".repeat(60),
            "mixed" to "Tiêu đề tiếng Việt có dấu 中文 ไทย \uD83C\uDFB5 ".repeat(20),
        )
        val choices = listOf(FormatChoice.Video(1080), FormatChoice.Audio(AudioContainer.MP3))
        for ((label, title) in titles) {
            for (choice in choices) {
                val base = FileNames.baseName(title, choice)
                assertTrue("$label base ${FileNames.utf8Length(base)} bytes", FileNames.utf8Length(base) <= FileNames.MAX_BASE_BYTES)
                assertTrue(base.endsWith(" [${FileNames.qualityLabel(choice)}]"))
                assertEquals(base.toByteArray(Charsets.UTF_8).size, FileNames.utf8Length(base))
                assertFalse(base.contains('\uFFFD'))
                // Worst case: " (999)" from unique() plus a 4-letter extension.
                val name = FileNames.unique(base, "webm") { candidate -> !candidate.contains("(999)") }
                assertTrue("$label name too long", name.toByteArray(Charsets.UTF_8).size <= FileNames.MAX_NAME_BYTES)
            }
        }
    }

    @Test
    fun `cjk title is cut by bytes, not characters`() {
        val name = FileNames.baseName("中".repeat(200), FormatChoice.Video(720))
        // (200 - " [720p]".length) / 3 = 64 characters of 3 bytes each.
        assertEquals("中".repeat(64) + " [720p]", name)
    }

    @Test
    fun `stale legacy part files are removed, fresh ones and real files are kept`() {
        val dir = tmp.newFolder("FastDL")
        val now = 100_000_000L
        val stale = File(dir, ".fdv-1.part").apply { writeText("x"); setLastModified(now - AndroidMediaStoreSaver.STALE_PART_MS - 1) }
        val fresh = File(dir, ".fdv-2.part").apply { writeText("x"); setLastModified(now - 1_000) }
        val video = File(dir, "Video [720p].mp4").apply { writeText("x"); setLastModified(0) }
        val otherHidden = File(dir, ".nomedia").apply { writeText(""); setLastModified(0) }

        AndroidMediaStoreSaver.deleteStaleParts(dir, now)

        assertFalse(stale.exists())
        assertTrue(fresh.exists())
        assertTrue(video.exists())
        assertTrue(otherHidden.exists())
    }

    @Test
    fun `unique adds numbered suffix`() {
        val taken = setOf("A [720p].mp4", "A [720p] (1).mp4")
        assertEquals("A [720p] (2).mp4", FileNames.unique("A [720p]", "mp4") { it in taken })
        assertEquals("B.mp4", FileNames.unique("B", "mp4") { false })
    }

    @Test
    fun `mime types`() {
        assertEquals("video/mp4", FileNames.mimeType("MP4", isAudio = false))
        assertEquals("audio/mp4", FileNames.mimeType("m4a", isAudio = true))
        assertEquals("audio/mpeg", FileNames.mimeType("mp3", isAudio = true))
    }

    @Test
    fun `sweep keeps queued and recent failed dirs only`() {
        val store = TempFileStore(tmp.root)
        val now = 100L * 24 * 60 * 60 * 1000
        fun dir(id: String, age: Long = 0) = File(tmp.root, id).apply { mkdirs(); setLastModified(now - age) }
        val queued = dir("1")
        val completed = dir("2")
        val canceled = dir("3")
        val failedRecent = dir("4", age = 1_000)
        val interruptedOld = dir("5", age = TempFileStore.STALE_AFTER_MS + 1)
        val orphan = dir("6")
        val junk = dir("not-an-id")

        store.sweep(
            mapOf(
                1L to DownloadStatus.QUEUED,
                2L to DownloadStatus.COMPLETED,
                3L to DownloadStatus.CANCELED,
                4L to DownloadStatus.FAILED,
                5L to DownloadStatus.INTERRUPTED,
            ),
            now,
        )

        assertTrue(queued.exists())
        assertTrue(failedRecent.exists())
        listOf(completed, canceled, interruptedOld, orphan, junk).forEach { assertFalse(it.name, it.exists()) }
    }
}
