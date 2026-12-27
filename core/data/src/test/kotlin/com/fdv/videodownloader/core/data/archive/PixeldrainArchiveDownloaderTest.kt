package com.fdv.videodownloader.core.data.archive

import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.network.FetchResult
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.PixeldrainResponse
import com.fdv.videodownloader.core.network.ResumableHttpClient
import com.fdv.videodownloader.core.network.dto.PixeldrainFileDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PixeldrainArchiveDownloaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** Plays one step per call; each step gets the part file and the progress callback. */
    private class FakeHttp : ResumableHttpClient {
        val steps = ArrayDeque<(File, (Long, Long?) -> Unit) -> FetchResult>()
        var calls = 0
        override suspend fun fetch(url: String, part: File, meta: File, onBytes: (Long, Long?) -> Unit): FetchResult {
            calls++
            meta.writeText("version")
            return steps.removeFirst()(part, onBytes)
        }
    }

    private val http = FakeHttp()
    private val api = mockk<PixeldrainApi>()
    private val dir get() = File(tmp.root, "7")
    private val part get() = File(dir, "archive.part")

    private fun TestScope.download(expected: Long? = 4) = PixeldrainArchiveDownloader(
        http, api, Clock.systemUTC(), StandardTestDispatcher(testScheduler),
    ).download("https://example.com/file", "abc", expected, dir)

    private suspend fun TestScope.error(expected: Long? = 4): FdvException =
        runCatching { download(expected).toList() }.exceptionOrNull() as FdvException

    private fun complete(text: String = "data") {
        http.steps += { part, onBytes ->
            part.writeText(text)
            onBytes(text.length.toLong(), text.length.toLong())
            FetchResult.Done(text.length.toLong())
        }
    }

    private fun lose(times: Int, received: Boolean = false, error: IOException = IOException("reset")) = repeat(times) {
        http.steps += { part, onBytes ->
            part.writeText("d")
            onBytes(0, 4)
            if (received) onBytes(1, 4)
            throw error
        }
    }

    private fun currentSize(size: Long) {
        coEvery { api.fileInfo("abc") } returns PixeldrainResponse.Success(PixeldrainFileDto(id = "abc", size = size))
    }

    @Test
    fun `finishes with the file and leaves nothing else`() = runTest {
        complete()
        val events = download().toList()
        val file = (events.last() as EngineDownloadEvent.Finished).file
        assertEquals("data", file.readText())
        assertEquals(listOf("archive.bin"), dir.list()!!.toList())
        assertEquals(1f, (events.first() as EngineDownloadEvent.Progress).progress.fraction)
        coVerify(exactly = 0) { api.fileInfo(any()) }
    }

    @Test
    fun `a finished file of a killed process is used without a request`() = runTest {
        dir.mkdirs()
        File(dir, "archive.bin").writeText("data")
        val events = download().toList()
        assertTrue(events.single() is EngineDownloadEvent.Finished)
        assertEquals(0, http.calls)
    }

    @Test
    fun `lost connections are retried after 1, 3 and 9 seconds`() = runTest {
        lose(3)
        complete()
        download().toList()
        assertEquals(4, http.calls)
        assertEquals(13_000L, testScheduler.currentTime)
    }

    @Test
    fun `the fourth failure in a row ends the download and keeps the part`() = runTest {
        lose(4)
        assertEquals(ErrorCode.NETWORK, error().code)
        assertEquals(4, http.calls)
        assertTrue(part.exists())
    }

    @Test
    fun `a timeout is reported as such`() = runTest {
        lose(4, error = SocketTimeoutException("timeout"))
        assertEquals(ErrorCode.TIMEOUT, error().code)
    }

    @Test
    fun `received data starts the count again`() = runTest {
        lose(3)
        lose(1, received = true)
        lose(2)
        complete()
        download().toList()
        assertEquals(7, http.calls)
        // 1 + 3 + 9, then from the start again.
        assertEquals(13_000L + 13_000L, testScheduler.currentTime)
    }

    @Test
    fun `a source that starts over every time is given up`() = runTest {
        lose(10, received = true)
        assertEquals(ErrorCode.NETWORK, error().code)
        // The first attempt got further than nothing; the next three only repeated it.
        assertEquals(4, http.calls)
    }

    @Test
    fun `a write that keeps failing at the same place is given up`() = runTest {
        repeat(10) {
            http.steps += { _, onBytes ->
                onBytes(0, 4)
                onBytes(2, 4)
                throw IOException("write failed: EIO")
            }
        }
        assertEquals(ErrorCode.NETWORK, error().code)
        assertEquals(4, http.calls)
    }

    @Test
    fun `bytes of an earlier download do not count as progress`() = runTest {
        dir.mkdirs()
        part.writeText("dat")
        repeat(10) {
            http.steps += { _, onBytes ->
                onBytes(0, 4)
                onBytes(3, 4)
                throw IOException("reset")
            }
        }
        assertEquals(ErrorCode.NETWORK, error().code)
        assertEquals(4, http.calls)
    }

    @Test
    fun `a full volume is not retried`() = runTest {
        lose(1, error = IOException("write failed: ENOSPC (No space left on device)"))
        assertEquals(ErrorCode.NO_SPACE, error().code)
        assertEquals(1, http.calls)
    }

    @Test
    fun `refusals are mapped without a retry`() = runTest {
        http.steps += { _, _ -> FetchResult.Refused(PixeldrainResponse.Failure(403, "hotlink_detected", null)) }
        val locked = error()
        assertEquals(ErrorCode.FILE_LOCKED, locked.code)
        assertTrue(locked.detail!!.contains("hotlink_detected"))
        http.steps += { _, _ -> FetchResult.Refused(PixeldrainResponse.Failure(429, null, null)) }
        assertEquals(ErrorCode.RATE_LIMITED, error().code)
        assertEquals(2, http.calls)
    }

    @Test
    fun `another size is accepted when the source has that size now`() = runTest {
        complete("longer")
        currentSize(6)
        assertEquals("longer", (download().toList().last() as EngineDownloadEvent.Finished).file.readText())
    }

    @Test
    fun `a size that never matches deletes the part`() = runTest {
        complete("html page")
        currentSize(4)
        assertEquals(ErrorCode.NETWORK, error().code)
        assertFalse(part.exists())
        assertFalse(File(dir, "archive.meta").exists())
        assertFalse(File(dir, "archive.bin").exists())
    }

    @Test
    fun `an unknown size is checked with the source`() = runTest {
        complete()
        currentSize(4)
        assertTrue(download(expected = null).toList().last() is EngineDownloadEvent.Finished)
        coVerify(exactly = 1) { api.fileInfo("abc") }
    }

    @Test
    fun `the part is kept when the size cannot be checked`() = runTest {
        complete("longer")
        coEvery { api.fileInfo("abc") } throws IOException("reset")
        assertEquals(ErrorCode.NETWORK, error().code)
        assertTrue(part.exists())
    }
}
