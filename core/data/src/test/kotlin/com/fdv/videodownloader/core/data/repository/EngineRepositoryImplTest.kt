package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.scheduler.EngineLock
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.engine.EngineDownloadRequest
import com.fdv.videodownloader.core.engine.EngineUpdateResult
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaInfo
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Engine update states and local error logging, through EngineRepositoryImpl with a fake engine. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineRepositoryImplTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeEngine : DownloadEngine {
        override val state = MutableStateFlow(EngineState.READY)
        var updateCalls = 0
        var gate: CompletableDeferred<Unit>? = null
        var next: () -> EngineUpdateResult = { EngineUpdateResult.UpToDate }
        override suspend fun initialize() = Unit
        override suspend fun fetchInfo(url: String): MediaInfo = throw UnsupportedOperationException()
        override fun download(request: EngineDownloadRequest): Flow<EngineDownloadEvent> = emptyFlow()
        override suspend fun version(): String = "2026.12.10"
        override suspend fun update(): EngineUpdateResult {
            updateCalls++
            gate?.await()
            return next()
        }
    }

    private val engine = FakeEngine()
    private val lock = EngineLock()
    private val logFile get() = File(tmp.root, "logs/errors.log")

    private fun TestScope.repository(): EngineRepositoryImpl {
        val io = StandardTestDispatcher(testScheduler)
        val log = ErrorLogStore(logFile, { "1.0.0" }, { engine.version() }, io) { 42L }
        return EngineRepositoryImpl(engine, lock, log, backgroundScope)
    }

    @Test
    fun `new version reports Updated with the version`() = runTest {
        engine.next = { EngineUpdateResult.Updated("2026.12.20") }
        val repo = repository()
        assertEquals(EngineUpdateState.Updated("2026.12.20"), repo.update())
        assertEquals(EngineUpdateState.Updated("2026.12.20"), repo.updateState.value)
    }

    @Test
    fun `latest version reports UpToDate`() = runTest {
        val repo = repository()
        assertEquals(EngineUpdateState.UpToDate, repo.update())
    }

    @Test
    fun `state is InProgress while the update runs`() = runTest {
        engine.gate = CompletableDeferred()
        val repo = repository()
        val call = async { repo.update() }
        runCurrent()
        assertEquals(EngineUpdateState.InProgress, repo.updateState.value)
        engine.gate!!.complete(Unit)
        assertEquals(EngineUpdateState.UpToDate, call.await())
    }

    @Test
    fun `network failure gives Failed and writes a local log line`() = runTest {
        engine.next = { throw FdvException(ErrorCode.NETWORK, "Unable to resolve host github.com") }
        val repo = repository()
        assertEquals(EngineUpdateState.Failed, repo.update())
        assertEquals(EngineUpdateState.Failed, repo.updateState.value)
        val line = logFile.readLines().single()
        assertTrue(line, line.contains("\"code\":\"NETWORK\""))
        assertTrue(line, line.contains("\"engine\":\"2026.12.10\""))
        assertTrue(line, line.contains("\"app\":\"1.0.0\""))
    }

    @Test
    fun `unexpected exception gives Failed and logs UNKNOWN`() = runTest {
        engine.next = { throw IllegalStateException("boom") }
        val repo = repository()
        assertEquals(EngineUpdateState.Failed, repo.update())
        assertTrue(logFile.readText().contains("\"code\":\"UNKNOWN\""))
    }

    @Test
    fun `two screens pressing Update share one engine update`() = runTest {
        engine.gate = CompletableDeferred()
        engine.next = { EngineUpdateResult.Updated("2026.12.20") }
        val repo = repository()
        val a = async { repo.update() }
        val b = async { repo.update() }
        runCurrent()
        engine.gate!!.complete(Unit)
        assertEquals(EngineUpdateState.Updated("2026.12.20"), a.await())
        assertEquals(EngineUpdateState.Updated("2026.12.20"), b.await())
        assertEquals(1, engine.updateCalls)
    }

    @Test
    fun `update waits while the engine lock is held by the queue`() = runTest {
        val release = CompletableDeferred<Unit>()
        launch { lock.withLock { release.await() } }
        runCurrent()
        val repo = repository()
        val call = async { repo.update() }
        runCurrent()
        assertEquals(0, engine.updateCalls)
        assertFalse(repo.updateState.value == EngineUpdateState.InProgress)
        release.complete(Unit)
        call.await()
        assertEquals(1, engine.updateCalls)
    }
}
