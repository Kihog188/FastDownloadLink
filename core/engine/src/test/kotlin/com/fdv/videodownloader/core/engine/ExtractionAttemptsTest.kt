package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.engine.ExtractionAttempts.Attempt
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaFormat
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import java.io.File
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractionAttemptsTest {

    private val youtube = ExtractionAttempts.forUrl("https://www.youtube.com/watch?v=abc")
    private val runs = mutableListOf<Attempt>()
    private var cancelled = false

    private fun run(attempts: List<Attempt> = youtube, block: (Attempt) -> String): String =
        ExtractionAttempts.run(attempts, { cancelled }) {
            runs += it
            block(it)
        }

    /** An engine failure as it arrives here: mapped from yt-dlp's stderr. */
    private fun failure(stderr: String) = FdvException(YtDlpErrorMapper.map(stderr), YtDlpErrorMapper.shorten(stderr))

    @Test
    fun `youtube tries the fast client first and the default clients second`() {
        assertEquals(
            listOf(listOf("--extractor-args", "youtube:player_client=visionos"), emptyList()),
            youtube.map { YtDlpArgs.toTokens(it.options) },
        )
        assertEquals(listOf(90_000L, 90_000L), youtube.map { it.infoTimeoutMs })
    }

    @Test
    fun `every form of youtube address is recognized`() {
        listOf(
            "https://youtu.be/abc", "https://youtube.com/shorts/abc", "https://m.youtube.com/watch?v=abc",
            "https://music.youtube.com/watch?v=abc", "HTTPS://WWW.YOUTUBE.COM/watch?v=abc", "http://www.youtube.com:80/live/abc",
            "https://www.youtube-nocookie.com/embed/abc",
        ).forEach { assertEquals(it, youtube, ExtractionAttempts.forUrl(it)) }
    }

    @Test
    fun `other addresses run once without extra options and with the short limit`() {
        listOf(
            "https://www.tiktok.com/@a/video/1", "https://example.com/?u=https://youtu.be/abc", "https://notyoutube.com/watch?v=abc",
            "https://youtube.com.example.com/watch", "https://youtu.be@example.com/abc", "https://example.com/youtube.com/abc",
        ).forEach { assertEquals(it, listOf(Attempt(emptyList(), 30_000)), ExtractionAttempts.forUrl(it)) }
    }

    @Test
    fun `a success is the only run`() {
        assertEquals("ok", run { "ok" })
        assertEquals(youtube.take(1), runs)
    }

    @Test
    fun `failures that depend on the client lead to one more run`() {
        listOf(
            "ERROR: [youtube] abc: Unable to extract initial player response",
            "ERROR: [youtube] abc: No video formats found!",
            "ERROR: [youtube] abc: Requested format is not available. Use --list-formats",
            "ERROR: [youtube] abc: This video is not available",
            "ERROR: [youtube] abc: Video unavailable",
            "ERROR: [youtube] abc: Sign in to confirm your age. This video may be inappropriate for some users.",
            "ERROR: [youtube] abc: Sign in to confirm you're not a bot. Use --cookies",
            "ERROR: [youtube] abc: This video is DRM protected",
            "ERROR: [youtube] abc: Unable to download webpage: HTTP Error 403: Forbidden",
            "ERROR: unable to download video data: HTTP Error 403: Forbidden",
            "KeyError: 'videoDetails'",
        ).forEach { stderr ->
            runs.clear()
            assertEquals(stderr, "ok", run { if (it == youtube.first()) throw failure(stderr) else "ok" })
            assertEquals(stderr, youtube, runs)
        }
    }

    @Test
    fun `failures that are the same for every client end at once`() {
        listOf(
            "ERROR: [youtube] abc: Unable to download webpage: Failed to resolve 'www.youtube.com'",
            "ERROR: [youtube] abc: Unable to download webpage: The read operation timed out",
            "ERROR: [youtube] abc: Unable to download webpage: HTTP Error 429: Too Many Requests",
            "ERROR: [youtube] abc: Private video. Sign in if you've been granted access to this video",
            "ERROR: [youtube] abc: Video unavailable. This video has been removed by the uploader",
            "ERROR: [youtube] abc: The uploader has not made this video available in your country",
            "ERROR: [youtube] abc: This live event will begin in 2 hours.",
            "ERROR: unable to write data: [Errno 28] No space left on device",
            "ERROR: Postprocessing: Conversion failed!",
        ).forEach { stderr ->
            runs.clear()
            val error = failure(stderr)
            assertSame(stderr, error, assertThrows(FdvException::class.java) { run { throw error } })
            assertEquals(stderr, 1, runs.size)
        }
    }

    @Test
    fun `own time limit and playlists end at once`() {
        assertFalse(ExtractionAttempts.anotherClientMayHelp(FdvException(ErrorCode.TIMEOUT, "info timeout after 90s")))
        assertFalse(ExtractionAttempts.anotherClientMayHelp(FdvException(ErrorCode.PLAYLIST_NOT_SUPPORTED, "_type=playlist")))
    }

    @Test
    fun `the error of the second run is reported and there is no third`() {
        val second = failure("ERROR: [youtube] abc: Unable to extract something else")
        val thrown = assertThrows(FdvException::class.java) {
            run { throw if (it == youtube.first()) failure("ERROR: [youtube] abc: Video unavailable") else second }
        }
        assertSame(second, thrown)
        assertEquals(youtube, runs)
    }

    @Test
    fun `other sites are never run twice`() {
        assertThrows(FdvException::class.java) {
            run(ExtractionAttempts.forUrl("https://example.com/v/1")) { throw failure("ERROR: Unable to extract title") }
        }
        assertEquals(1, runs.size)
    }

    @Test
    fun `cancellation ends it`() {
        assertThrows(CancellationException::class.java) { run { throw CancellationException("stop") } }
        assertEquals(1, runs.size)
        runs.clear()
        assertThrows(FdvException::class.java) {
            run {
                cancelled = true
                throw failure("ERROR: Unable to extract title")
            }
        }
        assertEquals(1, runs.size)
    }

    @Test
    fun `refused saved info leads to at most three runs`() {
        val order = mutableListOf<String>()
        assertThrows(FdvException::class.java) {
            CachedInfoFallback.run(File("saved.json"), { false }, {}) { saved ->
                if (saved != null) {
                    order += "saved"
                    throw failure("ERROR: unable to download video data: HTTP Error 403: Forbidden")
                }
                run {
                    order += if (it.options.isEmpty()) "default" else "fast"
                    throw failure("ERROR: unable to download video data: HTTP Error 403: Forbidden")
                }
            }
        }
        assertEquals(listOf("saved", "fast", "default"), order)
    }

    @Test
    fun `an answer without media is a failure another client may fix`() {
        val empty = MediaInfo(
            id = "abc", extractorKey = "Youtube", webpageUrl = "https://youtu.be/abc", platform = Platform.YOUTUBE, title = "T",
            uploader = null, thumbnailUrl = null, durationSeconds = 10, formats = emptyList(),
        )
        val error = assertThrows(FdvException::class.java) { ExtractionAttempts.requireFormats(empty) }
        assertTrue(ExtractionAttempts.anotherClientMayHelp(error))
        val usable = empty.copy(formats = listOf(MediaFormat("140", "m4a", null, null, "mp4a.40.2", 50, 128.0)))
        assertSame(usable, ExtractionAttempts.requireFormats(usable))
    }
}
