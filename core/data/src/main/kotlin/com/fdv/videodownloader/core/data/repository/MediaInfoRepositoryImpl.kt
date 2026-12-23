package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaInfo
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

class MediaInfoRepositoryImpl @Inject constructor(
    private val engine: DownloadEngine,
    private val errorLog: ErrorLogStore,
) : MediaInfoRepository {

    override suspend fun fetch(url: String): MediaInfo {
        try {
            // While the engine initialises the UI just shows loading; the 30 s budget starts once READY.
            // Init failed earlier: try again on this user action, outside the 30 s budget.
            if (engine.state.first { it != EngineState.INITIALIZING } == EngineState.FAILED) {
                engine.initialize()
                if (engine.state.value != EngineState.READY) throw FdvException(ErrorCode.UNKNOWN, "engine init failed")
            }
            // Timing out cancels fetchInfo, which destroys the yt-dlp process.
            return withTimeoutOrNull(FETCH_TIMEOUT_MS) { engine.fetchInfo(url) }
                ?: throw FdvException(ErrorCode.TIMEOUT, "info timeout after ${FETCH_TIMEOUT_MS / 1000}s")
        } catch (e: CancellationException) {
            throw e
        } catch (e: FdvException) {
            errorLog.append(e.code, e.detail)
            throw e
        } catch (e: Exception) {
            val wrapped = FdvException(ErrorCode.UNKNOWN, "${e.javaClass.simpleName}: ${e.message}", e)
            errorLog.append(wrapped.code, wrapped.detail)
            throw wrapped
        }
    }

    companion object {
        const val FETCH_TIMEOUT_MS = 30_000L
    }
}
