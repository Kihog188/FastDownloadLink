package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.engine.EngineDownloadRequest
import com.fdv.videodownloader.core.engine.EngineUpdateResult
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.PixeldrainResponse
import com.fdv.videodownloader.core.network.dto.PixeldrainFileDto
import com.fdv.videodownloader.core.network.dto.PixeldrainListDto
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 30 s timeout, waiting for engine init, Pixeldrain API, error mapping and local log. */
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
        var timeoutMs: Long? = null
        override fun infoTimeoutMs(url: String) = timeoutMs ?: super.infoTimeoutMs(url)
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

    private class FakePixeldrain : PixeldrainApi {
        var file: suspend (String) -> PixeldrainResponse<PixeldrainFileDto> = { error("not stubbed") }
        var list: suspend (String) -> PixeldrainResponse<PixeldrainListDto> = { error("not stubbed") }
        override suspend fun fileInfo(id: String) = file(id)
        override suspend fun list(id: String) = list.invoke(id)
        override suspend fun probeFile(id: String): PixeldrainResponse<Unit> = error("not used")
    }

    private val engine = FakeEngine()
    private val pixeldrain = FakePixeldrain()
    private val cache = MediaListCache()
    private val logFile get() = File(tmp.root, "errors.log")

    private fun TestScope.repository() = MediaInfoRepositoryImpl(
        engine,
        pixeldrain,
        cache,
        ErrorLogStore(logFile, { "1.0.0" }, { "2026.12.10" }, UnconfinedTestDispatcher(testScheduler)),
    )

    private suspend fun MediaInfoRepositoryImpl.fetch(url: String): MediaInfo =
        (fetch(LinkTarget.Engine(url)) as LinkContent.Single).info

    private suspend fun MediaInfoRepositoryImpl.fetchError(target: LinkTarget = LinkTarget.Engine("https://youtu.be/abc")): ErrorCode =
        try {
            fetch(target)
            fail("expected FdvException")
            error("unreachable")
        } catch (e: FdvException) {
            e.code
        }

    private fun videoDto(id: String, canDownload: Boolean = true) = PixeldrainFileDto(
        id = id, name = "$id.mp4", size = 1_000, mimeType = "video/mp4", thumbnailHref = "/file/$id/thumbnail",
        canDownload = canDownload,
    )

    @Test
    fun `returns the engine result`() = runTest {
        assertEquals(info, repository().fetch("https://youtu.be/abc"))
    }

    @Test
    fun `pixeldrain file uses the api without waiting for the engine`() = runTest {
        engine.state.value = EngineState.INITIALIZING
        pixeldrain.file = { PixeldrainResponse.Success(videoDto(it)) }
        val content = repository().fetch(LinkTarget.PixeldrainFile("abc"))
        val single = content as LinkContent.Single
        assertEquals("abc", single.info.id)
        assertEquals(Platform.PIXELDRAIN, single.info.platform)
    }

    @Test
    fun `pixeldrain list is cached for the picker, single results are not`() = runTest {
        pixeldrain.list = { PixeldrainResponse.Success(PixeldrainListDto(id = it, title = "L", files = listOf(videoDto("a"), videoDto("b")))) }
        val repo = repository()
        val content = repo.fetch(LinkTarget.PixeldrainList("L1")) as LinkContent.FileList
        assertEquals(content.list, repo.cachedList("L1"))
        assertNull(repo.cachedList("other"))

        pixeldrain.list = { PixeldrainResponse.Success(PixeldrainListDto(id = it, files = listOf(videoDto("a")))) }
        assertTrue(repo.fetch(LinkTarget.PixeldrainList("L2")) is LinkContent.Single)
        assertNull(repo.cachedList("L2"))
        assertEquals(content.list, repo.cachedList("L1"))
    }

    @Test
    fun `pixeldrain 404 is PRIVATE_OR_REMOVED and logged with the platform`() = runTest {
        pixeldrain.file = { PixeldrainResponse.Failure(404, "not_found", null) }
        assertEquals(ErrorCode.PRIVATE_OR_REMOVED, repository().fetchError(LinkTarget.PixeldrainFile("abc")))
        val log = logFile.readText()
        assertTrue(log.contains("\"platform\":\"PIXELDRAIN\""))
        assertTrue(log.contains("http=404"))
    }

    @Test
    fun `pixeldrain limited file is RATE_LIMITED`() = runTest {
        pixeldrain.file = { PixeldrainResponse.Success(videoDto(it, canDownload = false)) }
        assertEquals(ErrorCode.RATE_LIMITED, repository().fetchError(LinkTarget.PixeldrainFile("abc")))
    }

    @Test
    fun `pixeldrain transport error is NETWORK`() = runTest {
        pixeldrain.file = { throw IOException("reset") }
        assertEquals(ErrorCode.NETWORK, repository().fetchError(LinkTarget.PixeldrainFile("abc")))
    }

    @Test
    fun `pixeldrain call hanging more than 30 seconds gives TIMEOUT`() = runTest {
        pixeldrain.list = { CompletableDeferred<PixeldrainResponse<PixeldrainListDto>>().await() }
        val repo = repository()
        val call = async { runCatching { repo.fetch(LinkTarget.PixeldrainList("L")) } }
        advanceTimeBy(29_999)
        runCurrent()
        assertFalse(call.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(ErrorCode.TIMEOUT, (call.await().exceptionOrNull() as FdvException).code)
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
    fun `a longer limit of the engine is respected`() = runTest {
        engine.timeoutMs = 180_000
        engine.fetch = { delay(179_000); info }
        assertEquals(info, repository().fetch("https://youtu.be/abc"))
        engine.fetch = { delay(181_000); info }
        assertEquals(ErrorCode.TIMEOUT, repository().fetchError())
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
