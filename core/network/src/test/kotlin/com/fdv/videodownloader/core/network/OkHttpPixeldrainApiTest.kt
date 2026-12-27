package com.fdv.videodownloader.core.network

import com.fdv.videodownloader.core.network.di.NetworkModule
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import kotlinx.serialization.SerializationException
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Responses are built by an interceptor: no request ever leaves the JVM. */
class OkHttpPixeldrainApiTest {

    private val requested = mutableListOf<String>()

    private fun api(code: Int, body: String, contentType: String = "application/json"): PixeldrainApi {
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    requested += chain.request().url.toString()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("test")
                        .body(body.toResponseBody(contentType.toMediaType()))
                        .build()
                },
            )
            .build()
        return OkHttpPixeldrainApi(client, Dispatchers.Unconfined)
    }

    private fun apiWithBody(body: ResponseBody): PixeldrainApi {
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("test")
                        .body(body)
                        .build()
                },
            )
            .build()
        return OkHttpPixeldrainApi(client, Dispatchers.Unconfined)
    }

    /** A body that does not announce its length (chunked). */
    private fun streamedBody(bytes: Long): ResponseBody = object : ResponseBody() {
        override fun contentType() = "application/json".toMediaType()
        override fun contentLength() = -1L
        override fun source(): BufferedSource = Buffer().apply {
            write(ByteArray(bytes.toInt()) { 'a'.code.toByte() })
        }
    }

    private fun failingApi(error: IOException): PixeldrainApi {
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw error })
            .build()
        return OkHttpPixeldrainApi(client, Dispatchers.Unconfined)
    }

    @Test
    fun `file info success parses the body and ignores unknown keys`() = runTest {
        val body = """{"id":"abc","name":"Clip.mp4","size":123,"mime_type":"video/mp4","thumbnail_href":"/file/abc/thumbnail",
            |"can_download":true,"availability":"","views":9,"date_upload":"2026-01-01T00:00:00Z"}""".trimMargin()
        val result = api(200, body).fileInfo("abc")
        assertEquals(listOf("https://pixeldrain.com/api/file/abc/info"), requested)
        val dto = (result as PixeldrainResponse.Success).body
        assertEquals("abc", dto.id)
        assertEquals("Clip.mp4", dto.name)
        assertEquals(123L, dto.size)
        assertEquals("video/mp4", dto.mimeType)
        assertTrue(dto.canDownload)
    }

    @Test
    fun `list success uses the list endpoint and defaults missing fields`() = runTest {
        val body = """{"success":true,"id":"L1","title":"T","files":[{"id":"a","name":"a.mp4","mime_type":"video/mp4"}]}"""
        val result = api(200, body).list("L1")
        assertEquals(listOf("https://pixeldrain.com/api/list/L1"), requested)
        val dto = (result as PixeldrainResponse.Success).body
        val file = dto.files.single()
        assertEquals(0L, file.size)
        assertTrue(file.canDownload)
        assertEquals("", file.availability)
    }

    @Test
    fun `probe asks for one byte and never reads a successful body`() = runTest {
        var range: String? = null
        val unread = object : ResponseBody() {
            override fun contentType() = "application/zip".toMediaType()
            override fun contentLength() = -1L
            override fun source(): BufferedSource = throw IllegalStateException("body must not be read")
            override fun close() = Unit
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requested += chain.request().url.toString()
            range = chain.request().header("Range")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("test").body(unread).build()
        }.build()

        assertEquals(PixeldrainResponse.Success(Unit), OkHttpPixeldrainApi(client, Dispatchers.Unconfined).probeFile("abc"))
        assertEquals("bytes=0-0", range)
        assertEquals(listOf("https://pixeldrain.com/api/file/abc"), requested)
    }

    @Test
    fun `probe returns the reason of a refusal`() = runTest {
        assertEquals(
            PixeldrainResponse.Failure(403, "hotlink_detected", null),
            api(403, """{"success":false,"value":"hotlink_detected"}""").probeFile("a"),
        )
    }

    @Test
    fun `404 with pixeldrain json is a failure with its value`() = runTest {
        val result = api(404, """{"success":false,"value":"not_found","message":"The entity you requested could not be found"}""")
            .fileInfo("abc")
        assertEquals(
            PixeldrainResponse.Failure(404, "not_found", "The entity you requested could not be found"),
            result,
        )
    }

    @Test
    fun `200 with success false is a failure`() = runTest {
        val result = api(200, """{"success":false,"value":"not_found"}""").list("x")
        assertEquals(PixeldrainResponse.Failure(200, "not_found", null), result)
    }

    @Test
    fun `429 and 403 keep the http code`() = runTest {
        assertEquals(
            PixeldrainResponse.Failure(429, "file_rate_limited_captcha_required", null),
            api(429, """{"success":false,"value":"file_rate_limited_captcha_required"}""").fileInfo("a"),
        )
        assertEquals(
            PixeldrainResponse.Failure(403, null, null),
            api(403, "<html><body>Forbidden</body></html>", "text/html").fileInfo("a"),
        )
    }

    @Test
    fun `html error body is a failure without value`() = runTest {
        assertEquals(PixeldrainResponse.Failure(503, null, null), api(503, "<html>busy</html>", "text/html").list("a"))
    }

    @Test
    fun `malformed 2xx body throws SerializationException`() = runTest {
        try {
            api(200, "<html>captcha</html>", "text/html").fileInfo("a")
            fail("expected SerializationException")
        } catch (e: SerializationException) {
            // expected
        }
    }

    @Test
    fun `transport errors are rethrown as IOException`() = runTest {
        try {
            failingApi(IOException("boom")).fileInfo("a")
            fail("expected IOException")
        } catch (e: IOException) {
            assertEquals("boom", e.message)
        }
    }

    @Test
    fun `the provided client never follows redirects`() {
        val client = NetworkModule.okHttpClient()
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }

    @Test
    fun `a redirect response is a failure with its code`() = runTest {
        assertEquals(PixeldrainResponse.Failure(302, null, null), api(302, "", "text/html").fileInfo("a"))
    }

    @Test
    fun `a body larger than the limit is rejected`() = runTest {
        try {
            apiWithBody(streamedBody(OkHttpPixeldrainApi.MAX_BODY_BYTES + 1)).list("a")
            fail("expected ResponseTooLargeException")
        } catch (e: ResponseTooLargeException) {
            assertEquals(OkHttpPixeldrainApi.MAX_BODY_BYTES, e.limitBytes)
        }
    }

    @Test
    fun `a declared content length above the limit is rejected before reading`() = runTest {
        val body = object : ResponseBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = OkHttpPixeldrainApi.MAX_BODY_BYTES + 1
            override fun source(): BufferedSource = Buffer()
        }
        try {
            apiWithBody(body).list("a")
            fail("expected ResponseTooLargeException")
        } catch (e: ResponseTooLargeException) {
            // expected
        }
    }

    @Test
    fun `a body exactly at the limit is read`() {
        val text = streamedBody(OkHttpPixeldrainApi.MAX_BODY_BYTES).readLimited(OkHttpPixeldrainApi.MAX_BODY_BYTES)
        assertEquals(OkHttpPixeldrainApi.MAX_BODY_BYTES, text.length.toLong())
    }

    @Test
    fun `an unexpected exception while reading the body reaches the caller`() = runTest {
        val body = object : ResponseBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = -1L
            override fun source(): BufferedSource = throw IllegalStateException("broken body")
        }
        try {
            apiWithBody(body).fileInfo("a")
            fail("expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("broken body", e.message)
        }
    }

    @Test
    fun `cancelling the coroutine cancels the http call`() = runTest {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val call = AtomicReference<Call>()
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    call.set(chain.call())
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    throw IOException("released")
                },
            )
            .build()
        val api = OkHttpPixeldrainApi(client, Dispatchers.Unconfined)

        val job = launch(Dispatchers.Default) { api.fileInfo("a") }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancelAndJoin()

        assertTrue(call.get().isCanceled())
        release.countDown()
    }
}
