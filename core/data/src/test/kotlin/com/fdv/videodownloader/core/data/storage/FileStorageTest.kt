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

    @Test
    fun `original names have no quality suffix and do not repeat the extension`() {
        assertEquals("01.01 Sample clip (A)", FileNames.baseName("01.01 Sample clip (A)", FormatChoice.Original, "mp4"))
        assertEquals("Clip", FileNames.baseName("Clip.MP4", FormatChoice.Original, "mp4"))
        assertEquals("Clip.mkv", FileNames.baseName("Clip.mkv", FormatChoice.Original, "mp4"))
        assertEquals("a_b_c", FileNames.baseName("a/b:c", FormatChoice.Original, "mp4"))
        assertEquals("video", FileNames.baseName(".mp4", FormatChoice.Original, "mp4"))
        // Video / Audio ignore ext.
        assertEquals("Clip.mp4 [720p]", FileNames.baseName("Clip.mp4", FormatChoice.Video(720), "mp4"))
    }

    @Test
    fun `original names keep the length limits`() {
        val name = FileNames.baseName("x".repeat(300), FormatChoice.Original, "mp4")
        assertEquals(FileNames.MAX_BASE_LENGTH, name.length)
        val cjk = FileNames.baseName("中".repeat(200), FormatChoice.Original, "mp4")
        assertEquals("中".repeat(66), cjk)
        assertEquals("A (1).mp4", FileNames.unique(FileNames.baseName("A", FormatChoice.Original, "mp4"), "mp4") { it == "A.mp4" })
    }

    @Test
    fun `original output folder follows the extension`() {
        assertTrue(FileNames.isAudioOutput(FormatChoice.Original, "MP3"))
        assertTrue(FileNames.isAudioOutput(FormatChoice.Original, "flac"))
        assertFalse(FileNames.isAudioOutput(FormatChoice.Original, "mp4"))
        assertFalse(FileNames.isAudioOutput(FormatChoice.Original, "webm"))
        assertTrue(FileNames.isAudioOutput(FormatChoice.Audio(AudioContainer.M4A), "m4a"))
        assertFalse(FileNames.isAudioOutput(FormatChoice.Video(720), "mp3"))
        assertEquals("Original", FileNames.qualityLabel(FormatChoice.Original))
    }

    @Test
    fun `mime types of extra video extensions`() {
        assertEquals("video/mp4", FileNames.mimeType("m4v", isAudio = false))
        assertEquals("video/x-msvideo", FileNames.mimeType("avi", isAudio = false))
        assertEquals("video/x-flv", FileNames.mimeType("flv", isAudio = false))
        assertEquals("video/mp2t", FileNames.mimeType("ts", isAudio = false))
    }

    @Test
    fun `invisible format characters are removed from names`() {
        // U+202E would show "clip\u202Egpj.exe" as "clipexe.jpg"; U+200B / U+FEFF are invisible.
        assertEquals("clipgpj.mp4 [720p]", FileNames.baseName("clip\u202Egpj.mp4", FormatChoice.Video(720)))
        assertEquals("a b", FileNames.baseName("a\u200B b\uFEFF", FormatChoice.Original, "mp4"))
        assertEquals("video", FileNames.baseName("\u202E\u200E", FormatChoice.Original, "mp4"))
    }

    @Test
    fun `unknown containers get a usable saved extension`() {
        assertEquals("mp4", FileNames.savedExtension("unknown_video"))
        assertEquals("mp3", FileNames.savedExtension("UNKNOWN_AUDIO"))
        assertEquals("mkv", FileNames.savedExtension("MKV"))
        assertTrue(FileNames.isAudioOutput(FormatChoice.Original, FileNames.savedExtension("unknown_audio")))
        assertFalse(FileNames.isAudioOutput(FormatChoice.Original, FileNames.savedExtension("unknown_video")))
        assertEquals("video/mp4", FileNames.mimeType(FileNames.savedExtension("unknown_video"), isAudio = false))
    }

    @Test
    fun `archive mime types prefer the system and fall back to a table`() {
        assertEquals("application/rar", FileNames.archiveMimeType("RAR") { if (it == "rar") "application/rar" else null })
        assertEquals("application/vnd.rar", FileNames.archiveMimeType("RAR") { null })
        assertEquals("application/x-7z-compressed", FileNames.archiveMimeType("7Z") { null })
        assertEquals("application/zip", FileNames.archiveMimeType("ZIP") { null })
        listOf("TAR", "GZ", "TGZ", "BZ2", "XZ", "ZST").forEach {
            assertFalse(it, FileNames.archiveMimeType(it) { null } == FileNames.BINARY_MIME)
        }
    }

    @Test
    fun `a numbered copy is told from the exact name`() {
        assertTrue(FileNames.isNumberedCopy("x.rar", "x (1).rar"))
        assertTrue(FileNames.isNumberedCopy("x.7z.001", "x.7z (12).001"))
        assertTrue(FileNames.isNumberedCopy("x.tar.gz", "x (3).tar.gz"))
        assertTrue(FileNames.isNumberedCopy("a (1).zip", "a (1) (1).zip"))
        assertFalse(FileNames.isNumberedCopy("a (1).zip", "a (1).zip"))
        assertFalse(FileNames.isNumberedCopy("x.7z.001", "x.7z.001.7z"))
        assertEquals(listOf("", "1", "2"), FileNames.numberedFolders.take(3))
        assertEquals("99", FileNames.numberedFolders.last())
    }

    @Test
    fun `a taken name moves on through every later folder`() {
        val tried = mutableListOf<String>()
        val name = FileNames.restoreName("x.rar", "x (1).rar", folderIndex = 1) { folder ->
            tried += folder
            if (folder == "42") "x.rar" else "x (1).rar"
        }
        assertEquals("x.rar", name)
        assertEquals((2..42).map { it.toString() }, tried)

        tried.clear()
        assertEquals("x (1).rar", FileNames.restoreName("x.rar", "x (1).rar", folderIndex = 0) { tried += it; null })
        assertEquals((1..99).map { it.toString() }, tried)
    }

    @Test
    fun `a changed name is first restored in its own folder`() {
        val tried = mutableListOf<String>()
        assertEquals("x.rar", FileNames.restoreName("x.rar", "x", folderIndex = 2) { tried += it; "x.rar" })
        assertEquals(listOf("2"), tried)

        tried.clear()
        val taken = FileNames.restoreName("x.rar", "x", folderIndex = 2) { tried += it; if (it == "2") "x (1).rar" else "x.rar" }
        assertEquals("x.rar", taken)
        assertEquals(listOf("2", "3"), tried)

        tried.clear()
        assertEquals("x", FileNames.restoreName("x.rar", "x", folderIndex = 2) { tried += it; null })
        assertEquals(listOf("2"), tried)
        assertEquals("x.rar", FileNames.restoreName("x.rar", "x.rar", folderIndex = 2) { error("must not rename") })
    }

    @Test
    fun `unfinished files are matched by owner, pending state and folder`() {
        assertEquals(
            "owner_package_name = ? AND is_pending = 1 AND relative_path LIKE ?",
            AndroidMediaStoreSaver.UNFINISHED_SELECTION,
        )
        assertEquals(
            listOf("com.example.app", "Download/FastDL/%"),
            AndroidMediaStoreSaver.unfinishedArgs("com.example.app", "Download").toList(),
        )
    }

    // ---- Converted files and the done/ / conv/ layout ----------------------------------------------

    @Test
    fun `converted file is named after the original title with an mp4 extension`() {
        val converted = File(tmp.root, "converted.mp4")
        val original = AndroidMediaStoreSaver.target(converted, "01.01 Sample clip (A)", FormatChoice.Original, nameExt = "mkv")
        assertEquals("01.01 Sample clip (A)", original.base)
        assertEquals("mp4", original.ext)
        assertEquals("video/mp4", original.mime)
        assertFalse(original.isAudio)
        assertEquals("01.01 Sample clip (A).mp4", FileNames.unique(original.base, original.ext) { false })

        // The title carried the source extension: it is stripped with nameExt, not with "mp4".
        val withExt = AndroidMediaStoreSaver.target(converted, "Clip.MKV", FormatChoice.Original, nameExt = "mkv")
        assertEquals("Clip", withExt.base)

        val video = AndroidMediaStoreSaver.target(converted, "Clip", FormatChoice.Video(1080), nameExt = "mp4")
        assertEquals("Clip [1080p].mp4", FileNames.unique(video.base, video.ext) { false })
        assertEquals("Clip [1080p] (1).mp4", FileNames.unique(video.base, video.ext) { it == "Clip [1080p].mp4" })
    }

    @Test
    fun `save target without nameExt follows the file`() {
        val t = AndroidMediaStoreSaver.target(File(tmp.root, "x.unknown_video"), "Clip.mp4", FormatChoice.Original, null)
        assertEquals("Clip", t.base)
        assertEquals("mp4", t.ext)
        val audio = AndroidMediaStoreSaver.target(File(tmp.root, "x.m4a"), "Song", FormatChoice.Original, null)
        assertTrue(audio.isAudio)
        assertEquals("audio/mp4", audio.mime)
    }

    @Test
    fun `keepFinished moves the file into done and replaces an older one`() {
        val store = TempFileStore(tmp.root)
        assertEquals(null, store.finishedFile(7))
        val first = File(store.dirFor(7).apply { mkdirs() }, "a.mkv").apply { writeText("source") }

        val kept = store.keepFinished(7, first)

        assertFalse(first.exists())
        assertEquals(File(store.finishedDirFor(7), "a.mkv"), kept)
        assertEquals(kept, store.finishedFile(7))

        val converted = File(store.conversionDirFor(7).apply { mkdirs() }, "converted.mp4").apply { writeText("mp4") }
        val replaced = store.keepFinished(7, converted)
        assertEquals(listOf("converted.mp4"), store.finishedDirFor(7).list()!!.toList())
        assertEquals(replaced, store.finishedFile(7))
        // Already in done/: unchanged.
        assertEquals(replaced, store.keepFinished(7, replaced))
    }

    @Test
    fun `an empty file in done does not count as finished`() {
        val store = TempFileStore(tmp.root)
        File(store.finishedDirFor(3).apply { mkdirs() }, "a.mp4").createNewFile()
        assertEquals(null, store.finishedFile(3))
    }

    @Test
    fun `sweep removes partial conversions but keeps finished downloads of interrupted rows`() {
        val store = TempFileStore(tmp.root)
        val now = 100L * 24 * 60 * 60 * 1000
        val done = File(store.finishedDirFor(1).apply { mkdirs() }, "a.mkv").apply { writeText("source") }
        File(store.conversionDirFor(1).apply { mkdirs() }, "converted.mp4").writeText("partial")
        store.dirFor(1).setLastModified(now)
        File(store.conversionDirFor(2).apply { mkdirs() }, "converted.mp4").writeText("partial")
        store.dirFor(2).setLastModified(now)

        store.sweep(mapOf(1L to DownloadStatus.INTERRUPTED, 2L to DownloadStatus.CONVERTING), now)

        assertTrue(done.exists())
        assertFalse(store.conversionDirFor(1).exists())
        assertTrue(store.dirFor(2).exists())
        assertFalse(store.conversionDirFor(2).exists())
    }
}
