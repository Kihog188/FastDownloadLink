package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.engine.EngineDownloadRequest
import com.fdv.videodownloader.core.engine.EngineUpdateResult
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 30 s timeout, waiting for engine init, error mapping and local log. */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaInfoRepositoryImplTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val info = MediaInfo(
        id = "abc", extractorKey = "Youtube", webpageUrl = "https://www.youtube.com/watch?v=abc",
        platform = Platform.YOUTUBE, title = "T", uploader = null, thumbnailUrl = null, durationSeconds = 10,
        formats = emptyList(),
    )

    private inner class FakeEngine : DownloadEngine {
        override val state = MutableStateFlow(EngineState.READY)
        var fetch: suspend (String) -> MediaInfo = { info }
        var initCalls = 0
        var initResult = EngineState.READY
        override suspend fun initialize() {
            initCalls++
            state.value = initResult
        }
        override suspend fun fetchInfo(url: String): MediaInfo = fetch(url)
        override fun download(request: EngineDownloadRequest): Flow<EngineDownloadEvent> = emptyFlow()
        override suspend fun version(): String = "2026.12.10"
        override suspend fun update(): EngineUpdateResult = EngineUpdateResult.UpToDate
    }

    private val engine = FakeEngine()
    private val logFile get() = File(tmp.root, "errors.log")

    private fun TestScope.repository() = MediaInfoRepositoryImpl(
        engine,
        ErrorLogStore(logFile, { "1.0.0" }, { "2026.12.10" }, UnconfinedTestDispatcher(testScheduler)),
    )

    private suspend fun MediaInfoRepositoryImpl.fetchError(url: String = "https://youtu.be/abc"): ErrorCode =
        try {
            fetch(url)
            fail("expected FdvException")
            error("unreachable")
        } catch (e: FdvException) {
            e.code
        }

    @Test
    fun `returns the engine result`() = runTest {
        assertEquals(info, repository().fetch("https://youtu.be/abc"))
    }

    @Test
    fun `more than 30 seconds gives TIMEOUT`() = runTest {
        engine.fetch = { CompletableDeferred<MediaInfo>().await() }
        val repo = repository()
        val call = async { runCatching { repo.fetch("https://youtu.be/abc") } }
        advanceTimeBy(29_999)
        runCurrent()
        assertFalse(call.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(ErrorCode.TIMEOUT, (call.await().exceptionOrNull() as FdvException).code)
        assertTrue(logFile.readText().contains("\"code\":\"TIMEOUT\""))
    }

    @Test
    fun `waits for engine init and the 30 s budget starts only when ready`() = runTest {
        engine.state.value = EngineState.INITIALIZING
        val repo = repository()
        val call = async { repo.fetch("https://youtu.be/abc") }
        advanceTimeBy(60_000)
        runCurrent()
        assertFalse(call.isCompleted)
        engine.state.value = EngineState.READY
        assertEquals(info, call.await())
    }

    @Test
    fun `failed init is retried on the next fetch`() = runTest {
        engine.state.value = EngineState.FAILED
        val repo = repository()
        assertEquals(info, repo.fetch("https://youtu.be/abc"))
        assertEquals(1, engine.initCalls)
    }

    @Test
    fun `init failing again gives UNKNOWN`() = runTest {
        engine.state.value = EngineState.FAILED
        engine.initResult = EngineState.FAILED
        assertEquals(ErrorCode.UNKNOWN, repository().fetchError())
    }

    @Test
    fun `engine error codes pass through and are logged`() = runTest {
        engine.fetch = { throw FdvException(ErrorCode.LOGIN_REQUIRED, "ERROR: [Instagram] login required") }
        assertEquals(ErrorCode.LOGIN_REQUIRED, repository().fetchError())
        assertTrue(logFile.readText().contains("\"code\":\"LOGIN_REQUIRED\""))
    }

    @Test
    fun `any other exception becomes UNKNOWN`() = runTest {
        engine.fetch = { throw IllegalStateException("Traceback") }
        assertEquals(ErrorCode.UNKNOWN, repository().fetchError())
        assertTrue(logFile.readText().contains("IllegalStateException"))
    }
}
