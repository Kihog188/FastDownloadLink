package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParseLinkUseCaseTest {

    private val parse = ParseLinkUseCase()

    private fun valid(text: String, fromShare: Boolean = true): LinkParseResult.Valid {
        val result = parse(text, fromShare)
        assertTrue("expected Valid for <$text> but was $result", result is LinkParseResult.Valid)
        return result as LinkParseResult.Valid
    }

    private fun assertPlatform(expected: Platform, vararg urls: String) = urls.forEach {
        assertEquals(it, expected, valid(it).platform)
    }

    // --- Platforms ------------------------------------------------------------------

    @Test
    fun youtube() = assertPlatform(
        Platform.YOUTUBE,
        "https://www.youtube.com/watch?v=k3Xb9Qm2LwE",
        "https://youtu.be/k3Xb9Qm2LwE",
        "https://www.youtube.com/shorts/abcDEF12345",
        "https://m.youtube.com/watch?v=k3Xb9Qm2LwE",
        "https://music.youtube.com/watch?v=k3Xb9Qm2LwE",
        "http://youtube.com/watch?v=k3Xb9Qm2LwE",
    )

    @Test
    fun tiktok() = assertPlatform(
        Platform.TIKTOK,
        "https://www.tiktok.com/@someone/video/7301234567890123456",
        "https://vm.tiktok.com/ZMabcdef/",
        "https://vt.tiktok.com/ZSabcdef/",
        "https://www.tiktok.com/t/ZTabcdef/",
        "https://m.tiktok.com/v/7301234567890123456.html",
    )

    @Test
    fun x() = assertPlatform(
        Platform.X,
        "https://twitter.com/someone/status/1789000000000000000",
        "https://x.com/someone/status/1789000000000000000",
        "https://mobile.twitter.com/someone/status/1789000000000000000",
    )

    @Test
    fun instagram() = assertPlatform(
        Platform.INSTAGRAM,
        "https://www.instagram.com/p/Cx1AbCdEfGh/",
        "https://www.instagram.com/reel/Cx1AbCdEfGh/",
        "https://www.instagram.com/reels/Cx1AbCdEfGh/",
        "https://www.instagram.com/tv/Cx1AbCdEfGh/",
    )

    @Test
    fun facebook() = assertPlatform(
        Platform.FACEBOOK,
        "https://www.facebook.com/somepage/videos/1234567890/",
        "https://www.facebook.com/watch?v=1234567890",
        "https://www.facebook.com/reel/1234567890",
        "https://www.facebook.com/share/v/1AbCdEf/",
        "https://www.facebook.com/share/r/1AbCdEf/",
        "https://fb.watch/abcDEF/",
        "https://m.facebook.com/watch/?v=1234567890",
        "https://web.facebook.com/watch?v=1234567890",
    )

    @Test
    fun `other sites are still valid with OTHER label`() {
        val r = valid("https://vimeo.com/22439234")
        assertEquals(Platform.OTHER, r.platform)
        assertEquals("https://vimeo.com/22439234", r.normalizedUrl)
    }

    @Test
    fun `look-alike hosts are not the big five`() {
        assertEquals(Platform.OTHER, valid("https://notyoutube.com/watch?v=a").platform)
        assertEquals(Platform.OTHER, valid("https://wix.com/x").platform)
    }

    // --- Text mixed with links ------------------------------------------------------

    @Test
    fun `first url is taken from shared text`() {
        val r = valid("Xem video này https://vt.tiktok.com/ZSabc123/ #fyp https://youtu.be/other")
        assertEquals("https://vt.tiktok.com/ZSabc123/", r.sourceUrl)
        assertEquals(Platform.TIKTOK, r.platform)
    }

    @Test
    fun `trailing punctuation and glued text are removed`() {
        assertEquals("https://youtu.be/abc", valid("Link: https://youtu.be/abc.").sourceUrl)
        assertEquals("https://youtu.be/abc", valid("(https://youtu.be/abc)").sourceUrl)
        assertEquals("https://youtu.be/abc", valid("xem https://youtu.be/abc，hay lắm").sourceUrl)
        assertEquals("https://youtu.be/abc", valid("\"https://youtu.be/abc\"").sourceUrl)
    }

    @Test
    fun `instagram share text with caption`() {
        val r = valid("Check out this reel! https://www.instagram.com/reel/Cx1AbC/?igsh=MWQ1ZGUxMzBkMA==")
        assertEquals("https://www.instagram.com/reel/Cx1AbC/", r.normalizedUrl)
        assertEquals("https://www.instagram.com/reel/Cx1AbC/?igsh=MWQ1ZGUxMzBkMA==", r.sourceUrl)
    }

    @Test
    fun `scheme-less link of a main host is accepted`() {
        val r = valid("youtube.com/watch?v=abc", fromShare = false)
        assertEquals("https://youtube.com/watch?v=abc", r.sourceUrl)
        assertEquals(Platform.YOUTUBE, r.platform)
        assertEquals(Platform.X, valid("xem x.com/u/status/1 nhé").platform)
    }

    @Test
    fun `scheme-less link of an unknown host is not a url`() {
        assertEquals(LinkParseResult.Invalid, parse("example.com/video", fromShare = false))
    }

    // --- Tracking parameters --------------------------------------------------------

    @Test
    fun `tracking parameters are stripped and others kept in order`() {
        assertEquals("https://youtu.be/abc", valid("https://youtu.be/abc?si=XyZ123").normalizedUrl)
        assertEquals(
            "https://www.youtube.com/watch?v=abc&t=42s",
            valid("https://www.youtube.com/watch?v=abc&feature=share&t=42s&utm_source=x&UTM_Medium=y").normalizedUrl,
        )
        assertEquals(
            "https://www.tiktok.com/@u/video/1?is_from_webapp=1",
            valid("https://www.tiktok.com/@u/video/1?_r=1&_t=8abc&is_from_webapp=1").normalizedUrl,
        )
        assertEquals(
            "https://www.facebook.com/share/v/1AbC/",
            valid("https://www.facebook.com/share/v/1AbC/?mibextid=qi2Omg&fbclid=IwAR").normalizedUrl,
        )
        assertEquals("https://x.com/u/status/1", valid("https://x.com/u/status/1?s=20&t=abcDEF").normalizedUrl)
    }

    @Test
    fun `youtube t parameter is a timestamp and is kept`() {
        assertEquals("https://youtu.be/abc?t=30", valid("https://youtu.be/abc?t=30&si=x").normalizedUrl)
    }

    @Test
    fun `fragment is dropped`() {
        assertEquals("https://www.youtube.com/watch?v=abc", valid("https://www.youtube.com/watch?v=abc#comments").normalizedUrl)
    }

    // --- Playlists --------------------------------------------------------

    @Test
    fun `pure playlist is rejected`() {
        val r = parse("https://www.youtube.com/playlist?list=PLabc", fromShare = true)
        assertEquals(LinkParseResult.PlaylistNotSupported("https://www.youtube.com/playlist?list=PLabc"), r)
        assertTrue(parse("https://music.youtube.com/playlist?list=OLAK5", fromShare = false) is LinkParseResult.PlaylistNotSupported)
    }

    @Test
    fun `video inside a playlist is valid and list is kept for the engine`() {
        val r = valid("https://www.youtube.com/watch?v=abc&list=PLabc&index=2")
        assertEquals("https://www.youtube.com/watch?v=abc&list=PLabc&index=2", r.normalizedUrl)
    }

    // --- No URL / invalid -------------------------------------------------

    @Test
    fun `no url from share or paste`() {
        assertEquals(LinkParseResult.NoUrlFound, parse("video nấu ăn hôm qua", fromShare = true))
        assertEquals(LinkParseResult.NoUrlFound, parse("", fromShare = true))
    }

    @Test
    fun `typed text without url is invalid`() {
        assertEquals(LinkParseResult.Invalid, parse("video nấu ăn hôm qua", fromShare = false))
        assertEquals(LinkParseResult.Invalid, parse("https://", fromShare = false))
        assertEquals(LinkParseResult.Invalid, parse("ftp://youtube.com/x", fromShare = false))
        assertEquals(LinkParseResult.Invalid, parse("https://localhost/x", fromShare = false))
    }

    @Test
    fun `uppercase scheme and host`() {
        val r = valid("HTTPS://WWW.YOUTUBE.COM/watch?v=abc")
        assertEquals(Platform.YOUTUBE, r.platform)
        assertEquals("https://WWW.YOUTUBE.COM/watch?v=abc", r.normalizedUrl)
    }

    // --- Pixeldrain -----------------------------------------------------------------

    @Test
    fun `pixeldrain file links normalise to the u page and target the file api`() {
        listOf(
            "https://pixeldrain.com/u/AbCd1234",
            "http://pixeldrain.com/u/AbCd1234",
            "https://www.pixeldrain.com/u/AbCd1234/",
            "https://pixeldrain.com/u/AbCd1234?download",
            "https://pixeldrain.com/api/file/AbCd1234",
            "https://pixeldrain.com/api/file/AbCd1234/info",
            "https://pixeldrain.com/api/file/AbCd1234?download",
            "https://PIXELDRAIN.com/u/AbCd1234#x",
        ).forEach { url ->
            val result = valid(url, fromShare = false)
            assertEquals(url, Platform.PIXELDRAIN, result.platform)
            assertEquals(url, "https://pixeldrain.com/u/AbCd1234", result.normalizedUrl)
            assertEquals(url, LinkTarget.PixeldrainFile("AbCd1234"), result.target)
        }
    }

    @Test
    fun `pixeldrain list links keep the l page and drop the fragment`() {
        listOf("https://pixeldrain.com/l/ListId01", "https://pixeldrain.com/l/ListId01#item=3", "pixeldrain.com/l/ListId01").forEach {
            val result = valid(it)
            assertEquals(it, "https://pixeldrain.com/l/ListId01", result.normalizedUrl)
            assertEquals(it, LinkTarget.PixeldrainList("ListId01"), result.target)
        }
    }

    @Test
    fun `pixeldrain link without scheme inside shared text is found and keeps the source`() {
        val result = valid("Xem nè pixeldrain.com/u/AbCd1234 hay lắm")
        assertEquals("https://pixeldrain.com/u/AbCd1234", result.sourceUrl)
        assertEquals(Platform.PIXELDRAIN, result.platform)
    }

    @Test
    fun `pixeldrain prefix without a valid id is invalid`() {
        listOf(
            "https://pixeldrain.com/u/",
            "https://pixeldrain.com/l",
            "https://pixeldrain.com/api/file",
            "https://pixeldrain.com/u/abc-def",
            "https://pixeldrain.com/u/abc_def",
        ).forEach { assertEquals(it, LinkParseResult.Invalid, parse(it, fromShare = false)) }
    }

    @Test
    fun `other pixeldrain pages are unsupported and never go to the engine`() {
        listOf(
            "https://pixeldrain.com",
            "https://pixeldrain.com/",
            "https://pixeldrain.com/d/abc123",
            "https://pixeldrain.com/user/someone",
            "https://pixeldrain.com/api/file/abc/thumbnail",
            "https://pixeldrain.com/u/abc/extra",
        ).forEach {
            assertEquals(it, LinkParseResult.Unsupported(it, Platform.PIXELDRAIN), parse(it, fromShare = false))
        }
    }

    @Test
    fun `other links target the engine with the normalised url`() {
        val result = valid("https://youtu.be/k3Xb9Qm2LwE?si=abc")
        assertEquals(LinkTarget.Engine("https://youtu.be/k3Xb9Qm2LwE"), result.target)
        val direct = valid("https://example.com/media/clip.mp4")
        assertEquals(Platform.OTHER, direct.platform)
        assertEquals(LinkTarget.Engine("https://example.com/media/clip.mp4"), direct.target)
    }

    @Test
    fun `pixeldrain subdomains are not pixeldrain`() {
        assertEquals(Platform.OTHER, valid("https://sia.pixeldrain.com/u/abc").platform)
    }
}
