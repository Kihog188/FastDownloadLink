package com.fdv.videodownloader.core.network

import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Responses are built by an interceptor: no request ever leaves the JVM. */
class OkHttpResumableClientTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val url = "https://example.com/file"
    private val version = "Tue, 01 Dec 2026 10:00:00 GMT"
    private val content = ByteArray(200_000) { (it % 251).toByte() }

    private val part get() = File(tmp.root, "archive.part")
    private val meta get() = File(tmp.root, "archive.meta")
    private val requests = mutableListOf<Request>()
    private val progress = mutableListOf<Pair<Long, Long?>>()

    private fun response(request: Request, code: Int, body: ResponseBody, vararg headers: Pair<String, String>): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test").body(body)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()

    private fun client(callTimeoutMs: Long = 0, answer: (Call, Request) -> Response): ResumableHttpClient = OkHttpResumableClient(
        OkHttpClient.Builder()
            .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
            .addInterceptor { chain ->
                requests += chain.request()
                answer(chain.call(), chain.request())
            }
            .build(),
        Dispatchers.IO,
    )

    private fun Request.offset(): Int = header("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt()

    private fun full(request: Request, bytes: ByteArray = content, modified: String = version) =
        response(request, 200, bytes.toResponseBody(), "Last-Modified" to modified)

    private fun partial(request: Request, from: Int = request.offset(), total: Int = content.size) = response(
        request, 206, content.copyOfRange(from, content.size).toResponseBody(),
        "Last-Modified" to version, "Content-Range" to "bytes $from-${content.size - 1}/$total",
    )

    private fun havePart(size: Int, total: Int = content.size, modified: String = version) {
        part.writeBytes(content.copyOf(size))
        meta.writeText("$modified\n$total")
    }

    private fun ResumableHttpClient.fetch(): FetchResult = runBlocking {
        fetch(url, part, meta) { done, total -> progress += done to total }
    }

    private fun assertComplete(result: FetchResult) {
        assertEquals(FetchResult.Done(content.size.toLong()), result)
        assertArrayEquals(content, part.readBytes())
    }

    /** A body fed by [read]; -1 ends it. */
    private fun feed(length: Long, next: (Buffer) -> Long) = object : ResponseBody() {
        private val buffered = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = next(sink)
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength() = length
        override fun source(): BufferedSource = buffered
    }

    @Test
    fun `a fresh download asks for the plain file and reports progress`() {
        assertComplete(client { _, request -> full(request) }.fetch())
        val request = requests.single()
        assertNull(request.header("Range"))
        assertNull(request.header("If-Range"))
        assertEquals("identity", request.header("Accept-Encoding"))
        assertEquals("$version\n${content.size}", meta.readText())
        assertEquals(0L to content.size.toLong(), progress.first())
        assertEquals(content.size.toLong() to content.size.toLong(), progress.last())
    }

    @Test
    fun `a matching 206 is appended`() {
        havePart(120_000)
        assertComplete(client { _, request -> partial(request) }.fetch())
        val request = requests.single()
        assertEquals("bytes=120000-", request.header("Range"))
        assertEquals(version, request.header("If-Range"))
        assertEquals(120_000L to content.size.toLong(), progress.first())
    }

    @Test
    fun `a 206 from another position starts over once`() {
        havePart(120_000)
        val result = client { _, request ->
            if (request.header("Range") != null) partial(request, from = 100_000) else full(request)
        }.fetch()
        assertComplete(result)
        assertEquals(2, requests.size)
    }

    @Test
    fun `a 206 of a file with another size starts over`() {
        havePart(120_000)
        val result = client { _, request ->
            if (request.header("Range") != null) partial(request, total = content.size + 1) else full(request)
        }.fetch()
        assertComplete(result)
        assertEquals(2, requests.size)
    }

    @Test
    fun `an answer that never fits is an error after two requests`() {
        havePart(120_000)
        val client = client { _, request -> response(request, 206, "x".toResponseBody()) }
        assertTrue(runCatching { client.fetch() }.exceptionOrNull() is IOException)
        assertEquals(2, requests.size)
    }

    @Test
    fun `a 200 while resuming replaces the part`() {
        havePart(120_000, total = 500_000, modified = "Mon, 02 Nov 2026 10:00:00 GMT")
        assertComplete(client { _, request -> full(request) }.fetch())
        assertEquals(1, requests.size)
        assertEquals("$version\n${content.size}", meta.readText())
    }

    @Test
    fun `a 416 with a complete part is done`() {
        havePart(content.size)
        assertComplete(client { _, request -> response(request, 416, "".toResponseBody()) }.fetch())
        assertEquals(1, requests.size)
    }

    @Test
    fun `a 416 with an incomplete part starts over`() {
        havePart(120_000)
        val result = client { _, request ->
            if (request.header("Range") != null) response(request, 416, "".toResponseBody()) else full(request)
        }.fetch()
        assertComplete(result)
        assertEquals(2, requests.size)
    }

    @Test
    fun `a part whose source version is unknown is not continued`() {
        part.writeBytes(ByteArray(10) { 1 })
        assertComplete(client { _, request -> full(request) }.fetch())
        assertNull(requests.single().header("Range"))

        requests.clear()
        havePart(1_000, modified = "")
        assertComplete(client { _, request -> full(request) }.fetch())
        assertNull(requests.single().header("Range"))
    }

    @Test
    fun `a lost connection keeps the part and the next call continues`() {
        val broken = client { _, request ->
            var sent = false
            val body = feed(content.size.toLong()) { sink ->
                if (sent) throw IOException("reset")
                sent = true
                sink.write(content, 0, 8_000)
                8_000
            }
            response(request, 200, body, "Last-Modified" to version)
        }
        assertEquals("reset", runCatching { broken.fetch() }.exceptionOrNull()?.message)
        assertEquals(8_000L, part.length())

        assertComplete(client { _, request -> partial(request) }.fetch())
        assertEquals("bytes=8000-", requests.last().header("Range"))
    }

    @Test
    fun `a body that ends early is an error`() {
        val client = client { _, request ->
            var sent = false
            val body = feed(content.size.toLong()) { sink ->
                if (sent) -1 else 5_000L.also { sent = true; sink.write(content, 0, 5_000) }
            }
            response(request, 200, body, "Last-Modified" to version)
        }
        assertTrue(runCatching { client.fetch() }.exceptionOrNull() is IOException)
        assertEquals(5_000L, part.length())
    }

    @Test
    fun `a refusal is returned with its value and keeps the part`() {
        havePart(120_000)
        val result = client { _, request ->
            response(request, 403, """{"success":false,"value":"hotlink_detected","message":"m"}""".toResponseBody())
        }.fetch()
        assertEquals(FetchResult.Refused(PixeldrainResponse.Failure(403, "hotlink_detected", "m")), result)
        assertEquals(120_000L, part.length())
        assertTrue(meta.exists())
    }

    @Test
    fun `the call timeout of the shared client does not cut a slow file`() {
        val client = client(callTimeoutMs = 200) { call, request ->
            var chunks = 0
            val body = feed(10) { sink ->
                Thread.sleep(100)
                if (call.isCanceled()) throw IOException("timeout")
                if (chunks++ == 5) -1 else 2L.also { sink.write(ByteArray(2)) }
            }
            response(request, 200, body, "Last-Modified" to version)
        }
        assertEquals(FetchResult.Done(10), client.fetch())
    }

    @Test
    fun `cancelling while the socket hangs closes the call and stops writing`() = runBlocking {
        val hanging = CountDownLatch(1)
        var ended = false
        val client = client { call, request ->
            val body = feed(content.size.toLong()) {
                hanging.countDown()
                while (!call.isCanceled()) Thread.sleep(5)
                ended = true
                throw IOException("Canceled")
            }
            response(request, 200, body, "Last-Modified" to version)
        }
        var failure: Throwable? = null
        val job = launch(Dispatchers.Default) {
            try {
                client.fetch(url, part, meta) { _, _ -> }
                fail("expected cancellation")
            } catch (e: Throwable) {
                failure = e
                throw e
            }
        }
        assertTrue(hanging.await(5, TimeUnit.SECONDS))
        val start = System.nanoTime()
        job.cancelAndJoin()
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3_000)
        // Returned only after the blocked read ended, so the caller may delete the files.
        assertTrue(ended)
        assertTrue("$failure", failure is kotlinx.coroutines.CancellationException)
        assertFalse(job.isActive)
    }
}
