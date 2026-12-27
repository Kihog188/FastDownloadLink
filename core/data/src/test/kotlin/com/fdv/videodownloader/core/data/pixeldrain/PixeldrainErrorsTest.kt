package com.fdv.videodownloader.core.data.pixeldrain

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.PixeldrainResponse
import io.mockk.coEvery
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PixeldrainErrorsTest {

    private fun code(http: Int, value: String? = null) = errorCodeFor(PixeldrainResponse.Failure(http, value, null))

    @Test
    fun `reasons of one file do not count as a limit`() {
        listOf("file_rate_limited_captcha_required", "virus_detected_captcha_required", "hotlink_detected").forEach {
            assertEquals(it, ErrorCode.FILE_LOCKED, code(403, it))
        }
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, code(404))
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, code(404, "not_found"))
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, code(451))
    }

    @Test
    fun `limits of the network or the server concern every file`() {
        assertEquals(ErrorCode.RATE_LIMITED, code(429))
        assertEquals(ErrorCode.RATE_LIMITED, code(403))
        assertEquals(ErrorCode.RATE_LIMITED, code(403, "something_new"))
        listOf(
            "max_concurrent_downloads", "transfer_limit_exceeded", "download_limit_exceeded",
            "ip_download_limited_captcha_required", "server_overload_captcha_required",
        ).forEach { assertEquals(it, ErrorCode.RATE_LIMITED, code(503, it)) }
    }

    @Test
    fun `server errors are network errors`() {
        assertEquals(ErrorCode.NETWORK, code(500))
        assertEquals(ErrorCode.NETWORK, code(503))
        assertEquals(ErrorCode.UNKNOWN, code(302))
    }

    private val api = mockk<PixeldrainApi>()
    private val classifier = ApiPixeldrainLimitClassifier(api)

    @Test
    fun `classifier recognizes a refusal of the file itself`() = runTest {
        coEvery { api.probeFile("a") } returns PixeldrainResponse.Failure(403, "hotlink_detected", null)
        assertEquals(ErrorCode.FILE_LOCKED, classifier.classify("a"))
        coEvery { api.probeFile("a") } returns PixeldrainResponse.Failure(404, "not_found", null)
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, classifier.classify("a"))
    }

    @Test
    fun `classifier keeps the limit whenever the reason stays unknown`() = runTest {
        coEvery { api.probeFile("a") } returns PixeldrainResponse.Failure(403, "transfer_limit_exceeded", null)
        assertEquals(ErrorCode.RATE_LIMITED, classifier.classify("a"))
        coEvery { api.probeFile("a") } returns PixeldrainResponse.Failure(502, null, null)
        assertEquals(ErrorCode.RATE_LIMITED, classifier.classify("a"))
        coEvery { api.probeFile("a") } returns PixeldrainResponse.Success(Unit)
        assertEquals(ErrorCode.RATE_LIMITED, classifier.classify("a"))
        coEvery { api.probeFile("a") } throws IOException("reset")
        assertEquals(ErrorCode.RATE_LIMITED, classifier.classify("a"))
        coEvery { api.probeFile("a") } coAnswers { awaitCancellation() }
        assertEquals(ErrorCode.RATE_LIMITED, classifier.classify("a"))
        assertEquals(ApiPixeldrainLimitClassifier.TIMEOUT_MS, testScheduler.currentTime)
    }
}
