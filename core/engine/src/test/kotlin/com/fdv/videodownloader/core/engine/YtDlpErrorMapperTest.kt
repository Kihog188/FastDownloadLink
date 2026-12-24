package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.model.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Samples are typical yt-dlp stderr lines. Add real strings here whenever a new message is seen.
 */
class YtDlpErrorMapperTest {

    private fun assertMaps(expected: ErrorCode, stderr: String) =
        assertEquals(stderr, expected, YtDlpErrorMapper.map(stderr))

    @Test
    fun `null or blank is unknown`() {
        assertMaps(ErrorCode.UNKNOWN, "")
        assertEquals(ErrorCode.UNKNOWN, YtDlpErrorMapper.map(null))
    }

    @Test
    fun `no space`() {
        assertMaps(ErrorCode.NO_SPACE, "ERROR: unable to write data: [Errno 28] No space left on device")
    }

    @Test
    fun `unsupported url`() {
        assertMaps(ErrorCode.UNSUPPORTED_URL, "ERROR: Unsupported URL: https://example.com/page")
    }

    @Test
    fun drm() {
        assertMaps(ErrorCode.DRM_PROTECTED, "ERROR: [generic] This video is DRM protected")
    }

    @Test
    fun live() {
        assertMaps(ErrorCode.LIVE_NOT_SUPPORTED, "ERROR: [youtube] abc: This live event will begin in 3 hours.")
        assertMaps(ErrorCode.LIVE_NOT_SUPPORTED, "ERROR: [youtube] abc: Premieres in 2 days")
    }

    @Test
    fun `login required variants`() {
        assertMaps(
            ErrorCode.LOGIN_REQUIRED,
            "ERROR: [youtube] k3Xb9Qm2LwE: Sign in to confirm you're not a bot. Use --cookies-from-browser or --cookies for the authentication.",
        )
        assertMaps(
            ErrorCode.LOGIN_REQUIRED,
            "ERROR: [Instagram] Cx1: Requested content is not available, rate-limit reached or login required. Use --cookies",
        )
        assertMaps(ErrorCode.LOGIN_REQUIRED, "ERROR: [youtube] abc: Sign in to confirm your age. This video may be inappropriate for some users.")
        assertMaps(ErrorCode.LOGIN_REQUIRED, "ERROR: [facebook] 123: You need to log in to access this content")
    }

    @Test
    fun `login wins over video unavailable because of rule order`() {
        assertMaps(ErrorCode.LOGIN_REQUIRED, "ERROR: [youtube] abc: Video unavailable. This video is age-restricted")
    }

    @Test
    fun `private or removed`() {
        assertMaps(ErrorCode.PRIVATE_OR_REMOVED, "ERROR: [youtube] abc: Private video. Sign in if you've been granted access")
        assertMaps(ErrorCode.PRIVATE_OR_REMOVED, "ERROR: [youtube] abc: Video unavailable. This video has been removed by the uploader")
        assertMaps(ErrorCode.PRIVATE_OR_REMOVED, "ERROR: [TikTok] 7300: Unable to download webpage: HTTP Error 404: Not Found")
    }

    @Test
    fun `geo blocked`() {
        assertMaps(
            ErrorCode.GEO_BLOCKED,
            "ERROR: [youtube] abc: The uploader has not made this video available in your country",
        )
    }

    @Test
    fun timeout() {
        assertMaps(ErrorCode.TIMEOUT, "ERROR: [twitter] 1: Unable to download JSON metadata: The read operation timed out")
    }

    @Test
    fun network() {
        assertMaps(
            ErrorCode.NETWORK,
            "ERROR: [youtube] abc: Unable to download webpage: <urlopen error [Errno 7] No address associated with hostname> " +
                "(caused by URLError(gaierror(7, 'Temporary failure in name resolution')))",
        )
        assertMaps(ErrorCode.NETWORK, "ERROR: unable to download video data: HTTP Error 503: Service Unavailable")
    }

    @Test
    fun postprocess() {
        assertMaps(ErrorCode.POSTPROCESS_ERROR, "ERROR: Postprocessing: Conversion failed!")
        assertMaps(ErrorCode.POSTPROCESS_ERROR, "ERROR: ffmpeg exited with code 1")
    }

    @Test
    fun extractor() {
        assertMaps(ErrorCode.EXTRACTOR_ERROR, "ERROR: [youtube] abc: nsig extraction failed: Some formats may be missing")
        assertMaps(ErrorCode.EXTRACTOR_ERROR, "ERROR: [TikTok] 1: Unable to extract universal data for rehydration; please report this issue")
        assertMaps(ErrorCode.EXTRACTOR_ERROR, "ERROR: [youtube] abc: Requested format is not available. Use --list-formats")
    }

    @Test
    fun `anything else is unknown`() {
        assertMaps(ErrorCode.UNKNOWN, "ERROR: something completely new happened")
    }

    @Test
    fun `warning lines are ignored when an ERROR line exists`() {
        val stderr = """
            WARNING: [youtube] Falling back to generic n function search; this live event check is unrelated, use --cookies
            ERROR: [youtube] abc: Unable to extract initial player response
        """.trimIndent()
        assertMaps(ErrorCode.EXTRACTOR_ERROR, stderr)
    }

    @Test
    fun `shorten keeps the tail and the limit`() {
        val long = "x".repeat(5_000) + "ERROR: tail"
        val short = YtDlpErrorMapper.shorten(long)!!
        assertEquals(2_048, short.length)
        assertTrue(short.endsWith("ERROR: tail"))
    }

    @Test
    fun `rate limit signals map 403, 429 and html responses to RATE_LIMITED`() {
        val forbidden = "ERROR: [generic] Unable to download webpage: HTTP Error 403: Forbidden"
        val tooMany = "ERROR: unable to download video data: HTTP Error 429: Too Many Requests"
        val html = "ERROR: Unsupported URL: https://pixeldrain.com/api/file/abc"
        listOf(forbidden, tooMany, html).forEach {
            assertEquals(it, ErrorCode.RATE_LIMITED, YtDlpErrorMapper.map(it, rateLimitSignals = true))
        }
        assertEquals(
            ErrorCode.PRIVATE_OR_REMOVED,
            YtDlpErrorMapper.map("ERROR: [generic] Unable to download webpage: HTTP Error 404: Not Found", rateLimitSignals = true),
        )
    }

    @Test
    fun `without rate limit signals the v1 mapping is unchanged`() {
        assertEquals(
            ErrorCode.NETWORK,
            YtDlpErrorMapper.map("ERROR: [generic] Unable to download webpage: HTTP Error 403: Forbidden"),
        )
        assertEquals(ErrorCode.UNSUPPORTED_URL, YtDlpErrorMapper.map("ERROR: Unsupported URL: https://example.com/"))
        assertEquals(ErrorCode.UNKNOWN, YtDlpErrorMapper.map("ERROR: HTTP Error 429: Too Many Requests"))
    }

    @Test
    fun `rate limit signals only look at ERROR lines`() {
        val stderr = """
            WARNING: retrying after HTTP Error 429
            ERROR: [generic] abc: timed out
        """.trimIndent()
        assertEquals(ErrorCode.TIMEOUT, YtDlpErrorMapper.map(stderr, rateLimitSignals = true))
    }
}
