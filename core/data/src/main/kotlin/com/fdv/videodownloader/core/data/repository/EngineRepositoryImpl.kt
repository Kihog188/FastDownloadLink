package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.common.di.ApplicationScope
import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.scheduler.EngineLock
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineUpdateResult
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The update runs in the application scope: leaving the screen that started it must not kill yt-dlp's
 * self-update half way. Concurrent callers (two screens) share the same in-flight update.
 * The final state (Updated / UpToDate / Failed) is kept so Downloads can switch the "Update" action to "Retry".
 */
@Singleton
class EngineRepositoryImpl @Inject constructor(
    private val engine: DownloadEngine,
    private val engineLock: EngineLock,
    private val errorLog: ErrorLogStore,
    @ApplicationScope private val appScope: CoroutineScope,
) : EngineRepository {

    override val engineState: StateFlow<EngineState> = engine.state

    private val _updateState = MutableStateFlow<EngineUpdateState>(EngineUpdateState.Idle)
    override val updateState: StateFlow<EngineUpdateState> = _updateState.asStateFlow()

    private val inFlightMutex = Mutex()
    private var inFlight: Deferred<EngineUpdateState>? = null

    override suspend fun initialize() {
        engine.initialize()
        if (engine.state.value == EngineState.FAILED) {
            errorLog.append(ErrorCode.UNKNOWN, "engine init failed")
        }
    }

    override suspend fun currentVersion(): String? = engine.version()

    override suspend fun update(): EngineUpdateState {
        val deferred = inFlightMutex.withLock {
            inFlight?.takeIf { it.isActive } ?: appScope.async { runUpdate() }.also { inFlight = it }
        }
        return deferred.await()
    }

    private suspend fun runUpdate(): EngineUpdateState = engineLock.withLock {
        _updateState.value = EngineUpdateState.InProgress
        val result = try {
            when (val r = engine.update()) {
                is EngineUpdateResult.Updated -> EngineUpdateState.Updated(r.version)
                EngineUpdateResult.UpToDate -> EngineUpdateState.UpToDate
            }
        } catch (e: CancellationException) {
            _updateState.value = EngineUpdateState.Failed
            throw e
        } catch (e: FdvException) {
            errorLog.append(e.code, "engine update: ${e.detail}")
            EngineUpdateState.Failed
        } catch (e: Exception) {
            errorLog.append(ErrorCode.UNKNOWN, "engine update: ${e.javaClass.simpleName}: ${e.message}")
            EngineUpdateState.Failed
        }
        _updateState.value = result
        result
    }
}
