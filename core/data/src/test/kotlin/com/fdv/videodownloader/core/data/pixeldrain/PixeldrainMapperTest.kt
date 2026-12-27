package com.fdv.videodownloader.core.data.pixeldrain

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.network.PixeldrainResponse
import com.fdv.videodownloader.core.network.ResponseTooLargeException
import com.fdv.videodownloader.core.network.dto.PixeldrainFileDto
import com.fdv.videodownloader.core.network.dto.PixeldrainListDto
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PixeldrainMapperTest {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource(name)) { "missing test resource $name" }.readText()

    private fun fileFixture(name: String) = json.decodeFromString(PixeldrainFileDto.serializer(), resource(name))
    private fun listFixture(name: String) = json.decodeFromString(PixeldrainListDto.serializer(), resource(name))

    private fun expect(code: ErrorCode, block: () -> Unit): FdvException {
        try {
            block()
        } catch (e: FdvException) {
            assertEquals(code, e.code)
            return e
        }
        fail("expected FdvException($code)")
        error("unreachable")
    }

    @Test
    fun `video file maps to a preview with real name, size and thumbnail`() {
        val info = PixeldrainMapper.file(fileFixture("pixeldrain-file-info.json"))
        assertEquals("AbCd1234", info.id)
        assertEquals("Pixeldrain", info.extractorKey)
        assertEquals(Platform.PIXELDRAIN, info.platform)
        assertEquals("01.01 Sample clip (A)", info.title)
        assertNull(info.uploader)
        assertNull(info.durationSeconds)
        assertEquals(170_917_416L, info.fileSizeBytes)
        assertEquals("https://pixeldrain.com/api/file/AbCd1234/thumbnail", info.thumbnailUrl)
        assertEquals("https://pixeldrain.com/u/AbCd1234", info.webpageUrl)
        assertEquals("https://pixeldrain.com/u/AbCd1234", info.canonicalUrl)
        assertEquals("https://pixeldrain.com/api/file/AbCd1234", info.engineUrl)
        assertTrue(info.directFile)
        val format = info.formats.single()
        assertEquals("original", format.formatId)
        assertEquals("mp4", format.ext)
        assertNull(format.height)
        assertTrue(format.hasVideo && format.hasAudio)
        assertEquals(170_917_416L, format.fileSizeBytes)
    }

    @Test
    fun `audio file is audio only and drops an upper case extension`() {
        val info = PixeldrainMapper.file(fileFixture("pixeldrain-file-audio.json"))
        assertEquals("Theme song", info.title)
        val format = info.formats.single()
        assertFalse(format.hasVideo)
        assertTrue(format.hasAudio)
        assertEquals("mp3", format.ext)
    }

    @Test
    fun `non media file is UNSUPPORTED_FILE`() {
        val zip = fileFixture("pixeldrain-file-zip.json")
        listOf("setup.apk", "tool.exe", "notes.pdf", "lib.jar").forEach { name ->
            expect(ErrorCode.UNSUPPORTED_FILE) { PixeldrainMapper.file(zip.copy(name = name)) }
        }
        expect(ErrorCode.UNSUPPORTED_FILE) { PixeldrainMapper.file(zip.copy(name = "archive", mimeType = "application/octet-stream")) }
    }

    @Test
    fun `archive keeps its full name and has no thumbnail and no formats`() {
        val info = PixeldrainMapper.file(fileFixture("pixeldrain-file-zip.json"))
        assertEquals("archive.zip", info.title)
        assertEquals("ZIP", info.archiveType)
        assertEquals(5_000_000L, info.fileSizeBytes)
        assertNull(info.thumbnailUrl)
        assertTrue(info.formats.isEmpty())
        assertTrue(info.directFile)
        assertTrue(info.available)
        assertEquals("https://pixeldrain.com/api/file/Zip00abc", info.engineUrl)
    }

    @Test
    fun `the name decides before the mime type`() {
        val base = fileFixture("pixeldrain-file-zip.json")
        val part = PixeldrainMapper.file(base.copy(name = "Sample.7z.002", mimeType = "application/octet-stream"))
        assertEquals("7Z", part.archiveType)
        assertEquals("Sample.7z.002", part.title)
        assertEquals("RAR", PixeldrainMapper.file(base.copy(name = "Sample.rar", mimeType = "video/mp4")).archiveType)
        assertNull(PixeldrainMapper.file(base.copy(name = "Sample.mp4", mimeType = "video/mp4")).archiveType)
        assertNull(PixeldrainMapper.file(base.copy(name = "Episode 1.2", mimeType = "video/mp4")).archiveType)
        assertEquals("ZIP", PixeldrainMapper.file(base.copy(name = "Version 1.2", mimeType = "application/zip")).archiveType)
    }

    @Test
    fun `a single locked archive is RATE_LIMITED`() {
        expect(ErrorCode.RATE_LIMITED) { PixeldrainMapper.file(fileFixture("pixeldrain-file-zip.json").copy(canDownload = false)) }
    }

    @Test
    fun `list keeps archives that cannot be downloaded and hides such media files`() {
        val base = listFixture("pixeldrain-list.json")
        val clip = base.files.first()
        val rar = clip.copy(mimeType = "application/octet-stream")
        val files = listOf(
            rar.copy(id = "Part0001", name = "Sample.part1.rar", size = 10),
            clip.copy(id = "Lock0001", canDownload = false),
            rar.copy(id = "Part0002", name = "Sample.part2.rar", size = 20, availability = "file_rate_limited_captcha_required"),
            clip.copy(id = "Clip0001", size = 5),
        )
        val list = (PixeldrainMapper.list(base.copy(files = files), "ListId01") as LinkContent.FileList).list
        assertEquals(listOf("Part0001", "Part0002", "Clip0001"), list.items.map(MediaInfo::id))
        assertEquals(listOf(true, false, true), list.items.map(MediaInfo::available))
        assertEquals(2, list.fileCount)
        assertEquals(15L, list.totalBytes)
        // One usable file next to a locked archive is still a list.
        val two = PixeldrainMapper.list(base.copy(files = files.take(3)), "ListId01")
        assertEquals(2, (two as LinkContent.FileList).list.items.size)
        expect(ErrorCode.RATE_LIMITED) { PixeldrainMapper.list(base.copy(files = files.subList(1, 3)), "ListId01") }
    }

    @Test
    fun `list with one archive is a single item`() {
        val base = listFixture("pixeldrain-list.json")
        val content = PixeldrainMapper.list(base.copy(files = listOf(base.files[1])), "ListId01")
        assertEquals("extras.zip", (content as LinkContent.Single).info.title)
    }

    @Test
    fun `limited file is RATE_LIMITED and the detail keeps availability for the log`() {
        val e = expect(ErrorCode.RATE_LIMITED) { PixeldrainMapper.file(fileFixture("pixeldrain-file-limited.json")) }
        assertTrue(e.detail!!.contains("file_rate_limited_captcha_required"))
        assertTrue(e.detail!!.contains("too much bandwidth"))
    }

    @Test
    fun `availability alone also means RATE_LIMITED`() {
        val dto = fileFixture("pixeldrain-file-info.json").copy(availability = "ip_download_limited_captcha_required")
        expect(ErrorCode.RATE_LIMITED) { PixeldrainMapper.file(dto) }
    }

    @Test
    fun `title keeps non media extensions, blank name falls back to id, extension comes from mime`() {
        val base = fileFixture("pixeldrain-file-info.json")
        val noExt = PixeldrainMapper.file(base.copy(name = "Episode 1.final", mimeType = "video/x-matroska"))
        assertEquals("Episode 1.final", noExt.title)
        assertEquals("mkv", noExt.formats.single().ext)
        assertEquals("AbCd1234", PixeldrainMapper.file(base.copy(name = ".mp4")).title)
        assertEquals("", PixeldrainMapper.file(base.copy(name = "clip", mimeType = "video/x-unknown")).formats.single().ext)
        assertNull(PixeldrainMapper.file(base.copy(size = 0)).fileSizeBytes)
    }

    @Test
    fun `thumbnail href rules`() {
        assertNull(PixeldrainMapper.thumbnailUrl(""))
        assertEquals("https://pixeldrain.com/api/file/x/thumbnail", PixeldrainMapper.thumbnailUrl("/file/x/thumbnail"))
        assertEquals(
            "https://pixeldrain.com/api/file/x/thumbnail",
            PixeldrainMapper.thumbnailUrl("https://pixeldrain.com/api/file/x/thumbnail"),
        )
    }

    @Test
    fun `thumbnail href outside https pixeldrain is dropped`() {
        assertNull(PixeldrainMapper.thumbnailUrl("https://cdn.example/t.png"))
        assertNull(PixeldrainMapper.thumbnailUrl("http://pixeldrain.com/api/file/x/thumbnail"))
        assertNull(PixeldrainMapper.thumbnailUrl("https://pixeldrain.com.evil.example/t.png"))
        assertNull(PixeldrainMapper.thumbnailUrl("https://pixeldrain.com@evil.example/t.png"))
        assertNull(PixeldrainMapper.thumbnailUrl("//evil.example/t.png"))
        assertNull(PixeldrainMapper.thumbnailUrl("file/x/thumbnail"))
        assertNull(PixeldrainMapper.thumbnailUrl("javascript:alert(1)"))
    }

    @Test
    fun `list drops empty or malformed ids and keeps the first of repeated ids`() {
        val base = listFixture("pixeldrain-list.json")
        val good = base.files.first()
        val files = listOf(
            good,
            good.copy(name = "repeat.mp4"),
            good.copy(id = "", name = "empty.mp4"),
            good.copy(id = "  ", name = "blank.mp4"),
            good.copy(id = "../etc", name = "path.mp4"),
            good.copy(id = "Ab-12", name = "dash.mp4"),
            good.copy(id = "Second02", name = "second.mp4"),
            good.copy(id = "Second02", name = "second again.mp4"),
        )
        val list = (PixeldrainMapper.list(base.copy(files = files), "ListId01") as LinkContent.FileList).list
        assertEquals(listOf(good.id, "Second02"), list.items.map(MediaInfo::id))
        assertEquals(listOf("01.01 Sample clip (A)", "second"), list.items.map(MediaInfo::title))
        assertEquals(list.items.size, list.items.map(MediaInfo::id).toSet().size)
    }

    @Test
    fun `list whose only valid id is repeated becomes a single item`() {
        val base = listFixture("pixeldrain-list.json")
        val good = base.files.first()
        val content = PixeldrainMapper.list(base.copy(files = listOf(good, good, good.copy(id = ""))), "ListId01")
        assertEquals(good.id, (content as LinkContent.Single).info.id)
    }

    @Test
    fun `list with only invalid ids is NO_MEDIA_IN_LIST`() {
        val base = listFixture("pixeldrain-list.json")
        val good = base.files.first()
        val files = listOf(good.copy(id = ""), good.copy(id = "a/b"))
        expect(ErrorCode.NO_MEDIA_IN_LIST) { PixeldrainMapper.list(base.copy(files = files), "ListId01") }
    }

    @Test
    fun `list hides files with a non empty availability even when can_download is true`() {
        val base = listFixture("pixeldrain-list.json")
        val good = base.files.first()
        val files = listOf(
            good,
            good.copy(id = "Captcha1", availability = "file_rate_limited_captcha_required", canDownload = true),
            good.copy(id = "NoDl0001", canDownload = false),
            good.copy(id = "Keep0002"),
        )
        val list = (PixeldrainMapper.list(base.copy(files = files), "ListId01") as LinkContent.FileList).list
        assertEquals(listOf(good.id, "Keep0002"), list.items.map(MediaInfo::id))
    }

    @Test
    fun `single file with an invalid id is rejected`() {
        val base = fileFixture("pixeldrain-file-info.json")
        expect(ErrorCode.UNKNOWN) { PixeldrainMapper.file(base.copy(id = "")) }
        expect(ErrorCode.UNKNOWN) { PixeldrainMapper.file(base.copy(id = "a/b")) }
    }

    @Test
    fun `list keeps supported files in api order`() {
        val content = PixeldrainMapper.list(listFixture("pixeldrain-list.json"), "ListId01")
        val list = (content as LinkContent.FileList).list
        assertEquals("ListId01", list.id)
        assertEquals("Sample list 2024", list.title)
        assertEquals(Platform.PIXELDRAIN, list.platform)
        assertEquals(listOf("Fi1eAAAA", "Zip0BBBB", "Fi1eDDDD"), list.items.map(MediaInfo::id))
        assertEquals(listOf("01.01 Sample clip (A)", "extras.zip", "01.02 Sample clip (B)"), list.items.map(MediaInfo::title))
        assertEquals(315_000_000L, list.totalBytes)
        assertEquals("https://pixeldrain.com/api/file/Fi1eAAAA/thumbnail", list.thumbnailUrl)
        assertTrue(list.items.all { it.canonicalUrl != null && it.engineUrl != null })
    }

    @Test
    fun `list with one media file is a single item`() {
        val content = PixeldrainMapper.list(listFixture("pixeldrain-list-single.json"), "OneL1st0")
        val info = (content as LinkContent.Single).info
        assertEquals("Vid0BBBB", info.id)
        assertEquals("only clip", info.title)
        assertEquals("webm", info.formats.single().ext)
    }

    @Test
    fun `blank list title falls back to the id`() {
        val dto = listFixture("pixeldrain-list.json").copy(title = "  ")
        assertEquals("ListId01", (PixeldrainMapper.list(dto, "ListId01") as LinkContent.FileList).list.title)
    }

    @Test
    fun `list without media is NO_MEDIA_IN_LIST`() {
        expect(ErrorCode.NO_MEDIA_IN_LIST) { PixeldrainMapper.list(listFixture("pixeldrain-list-no-media.json"), "NoMed1a0") }
    }

    @Test
    fun `list whose media files are all limited is RATE_LIMITED`() {
        expect(ErrorCode.RATE_LIMITED) { PixeldrainMapper.list(listFixture("pixeldrain-list-limited.json"), "Lim1tL1s") }
    }

    @Test
    fun `list with success false is PRIVATE_OR_REMOVED`() {
        val dto = json.decodeFromString(PixeldrainListDto.serializer(), resource("pixeldrain-not-found.json"))
        expect(ErrorCode.PRIVATE_OR_REMOVED) { PixeldrainMapper.list(dto, "x") }
    }

    @Test
    fun `failure responses map by code and value`() {
        fun code(http: Int, value: String? = null) = PixeldrainMapper.failure(PixeldrainResponse.Failure(http, value, null), "file=x").code
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, code(404))
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, code(200, "not_found"))
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, code(451))
        assertEquals(ErrorCode.RATE_LIMITED, code(429))
        assertEquals(ErrorCode.RATE_LIMITED, code(403, "file_rate_limited_captcha_required"))
        assertEquals(ErrorCode.NETWORK, code(502))
        assertEquals(ErrorCode.UNKNOWN, code(400))
        val detail = PixeldrainMapper.failure(PixeldrainResponse.Failure(429, "v", "m"), "file=x").detail!!
        assertTrue(detail.contains("http=429") && detail.contains("value=v"))
    }

    @Test
    fun `transport exceptions map to TIMEOUT, NETWORK or UNKNOWN`() {
        assertEquals(ErrorCode.TIMEOUT, PixeldrainMapper.exception(SocketTimeoutException("t"), "x").code)
        assertEquals(ErrorCode.TIMEOUT, PixeldrainMapper.exception(InterruptedIOException("timeout"), "x").code)
        assertEquals(ErrorCode.NETWORK, PixeldrainMapper.exception(IOException("reset"), "x").code)
        assertEquals(ErrorCode.UNKNOWN, PixeldrainMapper.exception(SerializationException("bad"), "x").code)
        assertEquals(ErrorCode.UNKNOWN, PixeldrainMapper.exception(IllegalStateException("x"), "x").code)
        assertEquals(ErrorCode.UNKNOWN, PixeldrainMapper.exception(ResponseTooLargeException(8), "x").code)
    }
}
