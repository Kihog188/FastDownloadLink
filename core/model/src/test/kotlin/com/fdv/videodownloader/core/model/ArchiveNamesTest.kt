package com.fdv.videodownloader.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveNamesTest {

    private val octetStream = "application/octet-stream"

    private fun bytes(name: String) = name.toByteArray(Charsets.UTF_8).size

    @Test
    fun `type comes from the name whatever the mime type says`() {
        mapOf(
            "a.zip" to "ZIP",
            "a.rar" to "RAR",
            "a.7z" to "7Z",
            "a.tar" to "TAR",
            "a.gz" to "GZ",
            "a.tar.gz" to "GZ",
            "a.tgz" to "TGZ",
            "a.bz2" to "BZ2",
            "a.xz" to "XZ",
            "a.zst" to "ZST",
            "Sample Archive.ZIP" to "ZIP",
            "movie.mp4.zip" to "ZIP",
        ).forEach { (name, type) ->
            assertEquals(name, type, ArchiveNames.typeOf(name, octetStream))
            assertEquals(name, type, ArchiveNames.typeOf(name, "video/mp4"))
        }
    }

    @Test
    fun `a part has the type of its set`() {
        mapOf(
            "a.part1.rar" to "RAR",
            "a.part02.RAR" to "RAR",
            "a.r00" to "RAR",
            "a.R99" to "RAR",
            "a.z01" to "ZIP",
            "a.Z99" to "ZIP",
            "a.zip.002" to "ZIP",
            "a.7z.001" to "7Z",
            "a.tar.gz.003" to "GZ",
        ).forEach { (name, type) -> assertEquals(name, type, ArchiveNames.typeOf(name, octetStream)) }
    }

    @Test
    fun `another extension is never an archive`() {
        listOf(
            "a.apk", "a.exe", "a.pdf", "a.docx", "a.jar", "a.mp4", "a.zipx", "a.r0", "a.r100", "a.z00", "a.Z00", "a.z100", "a.zip.txt", "a.zip\n",
        ).forEach { assertNull(it, ArchiveNames.typeOf(it, "application/zip")) }
    }

    @Test
    fun `mime type decides when there is no extension`() {
        assertEquals("ZIP", ArchiveNames.typeOf("Sample archive", "application/zip"))
        assertEquals("RAR", ArchiveNames.typeOf("Sample archive", "application/vnd.rar"))
        assertEquals("7Z", ArchiveNames.typeOf("Sample archive", "Application/X-7z-Compressed; charset=binary"))
        assertEquals("GZ", ArchiveNames.typeOf("zip", "application/gzip"))
        assertEquals("TAR", ArchiveNames.typeOf("", "application/x-tar"))
        // Digits after the last dot are a version or a part number, not an extension.
        assertEquals("ZIP", ArchiveNames.typeOf("Version 1.2", "application/zip"))
        assertEquals("ZIP", ArchiveNames.typeOf("a.zip.02", "application/zip"))

        assertNull(ArchiveNames.typeOf("Sample archive", octetStream))
        assertNull(ArchiveNames.typeOf("Version 1.2", "video/mp4"))
        assertNull(ArchiveNames.typeOf("Sample archive", ""))
    }

    @Test
    fun `split keeps the type and part suffix together`() {
        mapOf(
            "x.zip" to ("x" to ".zip"),
            "x.tar.gz" to ("x" to ".tar.gz"),
            "x.part1.rar" to ("x" to ".part1.rar"),
            "x.y.PART10.RAR" to ("x.y" to ".PART10.RAR"),
            "x.7z.001" to ("x" to ".7z.001"),
            "x.r00" to ("x" to ".r00"),
            "x.mkv.001" to ("x.mkv" to ".001"),
            "Version 1.2" to ("Version 1.2" to ""),
            "x" to ("x" to ""),
        ).forEach { (name, parts) -> assertEquals(name, parts, ArchiveNames.split(name)) }
    }

    @Test
    fun `storage name is the exact name`() {
        listOf(
            "Sample archive.zip",
            "  two  spaces .part1.rar",
            "Tài liệu [v2] (1).7z.001",
            "UPPER.Case.RAR",
            "x".repeat(200) + ".zip",
            "x".repeat(251) + ".zip",
        ).forEach { assertEquals(it, ArchiveNames.storageName(it)) }
    }

    @Test
    fun `illegal characters become underscores`() {
        assertEquals("a_b_c_d_e_f_g_h_i_.zip", ArchiveNames.storageName("a/b\\c:d*e?f\"g<h>i|.zip"))
        assertEquals("a_b_c.zip", ArchiveNames.storageName("a\nb\u007Fc.zip"))
        assertEquals(".._x.zip", ArchiveNames.storageName("../x.zip"))
    }

    @Test
    fun `a name that is not a file name is replaced`() {
        assertEquals("_", ArchiveNames.storageName(""))
        assertEquals("_", ArchiveNames.storageName("."))
        assertEquals("__", ArchiveNames.storageName(".."))
    }

    @Test
    fun `a long name is cut in front of the suffix`() {
        assertEquals("x".repeat(245) + ".part2.rar", ArchiveNames.storageName("x".repeat(300) + ".part2.rar"))
        listOf(".zip", ".tar.gz", ".part12.rar", ".7z.001", ".r00", "").forEach { suffix ->
            // One, two, three and four bytes per character.
            listOf("x", "đ", "中", "\uD83C\uDFB5").forEach { char ->
                val name = ArchiveNames.storageName(char.repeat(300) + suffix)
                assertTrue(name, name.endsWith(suffix))
                assertTrue(name, bytes(name) in 252..ArchiveNames.MAX_NAME_BYTES)
                assertEquals("", name.removeSuffix(suffix).replace(char, ""))
            }
        }
    }

    @Test
    fun `parts of one set stay distinct after the cut`() {
        val names = (1..3).map { ArchiveNames.storageName("中".repeat(120) + ".part$it.rar") }
        assertEquals(3, names.toSet().size)
    }
}
