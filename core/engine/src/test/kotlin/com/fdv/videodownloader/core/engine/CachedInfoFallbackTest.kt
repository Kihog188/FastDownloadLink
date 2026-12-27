package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.engine.CachedInfoFallback.Action
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import java.io.File
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class CachedInfoFallbackTest {

    private val saved = File("saved.json")
    private val attempts = mutableListOf<File?>()
    private var discards = 0
    private var cancelled = false

    private fun run(cachedInfo: File?, attempt: (File?) -> String): String = CachedInfoFallback.run(
        cachedInfo = cachedInfo,
        isCancelled = { cancelled },
        discard = { discards++ },
        attempt = {
            attempts += it
            attempt(it)
        },
    )

    /** An engine failure as it reaches the fallback: mapped from yt-dlp's stderr. */
    private fun failure(stderr: String) = FdvException(YtDlpErrorMapper.map(stderr), stderr)

    @Test
    fun `saved info that works is the only run`() {
        assertEquals("ok", run(saved) { "ok" })
        assertEquals(listOf<File?>(saved), attempts)
        assertEquals(0, discards)
    }

    @Test
    fun `without saved info a failure is not retried`() {
        val error = failure("ERROR: unable to download video data: HTTP Error 403: Forbidden")
        assertSame(error, assertThrows(FdvException::class.java) { run(null) { throw error } })
        assertEquals(listOf<File?>(null), attempts)
        assertEquals(0, discards)
    }

    @Test
    fun `failures that stale info can cause discard it and run once from the url`() {
        listOf(
            "ERROR: unable to download video data: HTTP Error 403: Forbidden",
            "ERROR: unable to download video data: HTTP Error 404: Not Found",
            "ERROR: unable to download video data: HTTP Error 410: Gone",
            "ERROR: unable to download video data: HTTP Error 503: Service Unavailable",
            "ERROR: [generic] clip: Requested format is not available. Use --list-formats for a list of available formats",
            "json.decoder.JSONDecodeError: Expecting value: line 1 column 1 (char 0)",
            "FileNotFoundError: [Errno 2] No such file or directory: 'saved.json'",
            "KeyError: 'extractor'",
            "ERROR: ffmpeg exited with code 8",
        ).forEach { stderr ->
            attempts.clear()
            discards = 0
            assertEquals(stderr, "ok", run(saved) { if (it != null) throw failure(stderr) else "ok" })
            assertEquals(stderr, listOf(saved, null), attempts)
            assertEquals(stderr, 1, discards)
        }
    }

    @Test
    fun `a second failure is surfaced without a third run`() {
        val second = failure("ERROR: Private video")
        val thrown = assertThrows(FdvException::class.java) {
            run(saved) { throw if (it != null) failure("ERROR: HTTP Error 403: Forbidden") else second }
        }
        assertSame(second, thrown)
        assertEquals(listOf(saved, null), attempts)
        assertEquals(1, discards)
    }

    @Test
    fun `a cancelled download is not retried and keeps the saved info`() {
        assertThrows(FdvException::class.java) {
            run(saved) {
                cancelled = true
                throw FdvException(ErrorCode.UNKNOWN, "process destroyed")
            }
        }
        assertEquals(listOf<File?>(saved), attempts)
        assertEquals(0, discards)
    }

    @Test
    fun `coroutine cancellation passes through`() {
        assertThrows(CancellationException::class.java) { run(saved) { throw CancellationException("stop") } }
        assertEquals(listOf<File?>(saved), attempts)
        assertEquals(0, discards)
    }

    @Test
    fun `no space left is not retried`() {
        assertThrows(FdvException::class.java) {
            run(saved) { throw failure("ERROR: unable to write data: [Errno 28] No space left on device") }
        }
        assertEquals(listOf<File?>(saved), attempts)
        assertEquals(0, discards)
    }

    @Test
    fun `lost connection is surfaced at once but the next retry extracts again`() {
        listOf("ERROR: Network is unreachable", "ERROR: Read timed out.").forEach {
            assertEquals(it, Action.DISCARD_AND_SURFACE, CachedInfoFallback.actionFor(failure(it)))
        }
    }
}
