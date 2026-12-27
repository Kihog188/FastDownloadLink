package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.pixeldrain.PixeldrainMapper
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.MediaList
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.PixeldrainResponse
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

class MediaInfoRepositoryImpl @Inject constructor(
    private val engine: DownloadEngine,
    private val pixeldrain: PixeldrainApi,
    private val listCache: MediaListCache,
    private val errorLog: ErrorLogStore,
) : MediaInfoRepository {

    override suspend fun fetch(target: LinkTarget): LinkContent = when (target) {
        is LinkTarget.Engine -> LinkContent.Single(fetchFromEngine(target.url))
        is LinkTarget.PixeldrainFile -> fetchPixeldrain("file=${target.id}") {
            when (val response = pixeldrain.fileInfo(target.id)) {
                is PixeldrainResponse.Success -> LinkContent.Single(PixeldrainMapper.file(response.body))
                is PixeldrainResponse.Failure -> throw PixeldrainMapper.failure(response, "file=${target.id}")
            }
        }
        is LinkTarget.PixeldrainList -> fetchPixeldrain("list=${target.id}") {
            when (val response = pixeldrain.list(target.id)) {
                is PixeldrainResponse.Success -> PixeldrainMapper.list(response.body, target.id)
                is PixeldrainResponse.Failure -> throw PixeldrainMapper.failure(response, "list=${target.id}")
            }
        }.also { if (it is LinkContent.FileList) listCache.put(it.list) }
    }

    override fun cachedList(listId: String): MediaList? = listCache.get(listId)

    private suspend fun fetchFromEngine(url: String) = try {
        // While the engine initialises the UI just shows loading; the time budget starts once READY.
        // Init failed earlier: try again on this user action, outside the budget.
        if (engine.state.first { it != EngineState.INITIALIZING } == EngineState.FAILED) {
            engine.initialize()
            if (engine.state.value != EngineState.READY) throw FdvException(ErrorCode.UNKNOWN, "engine init failed")
        }
        // Timing out cancels fetchInfo, which destroys the yt-dlp process.
        val timeoutMs = engine.infoTimeoutMs(url)
        withTimeoutOrNull(timeoutMs) { engine.fetchInfo(url) }
            ?: throw FdvException(ErrorCode.TIMEOUT, "info timeout after ${timeoutMs / 1000}s")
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

    /** Does not wait for the engine. Timing out cancels the HTTP call. */
    private suspend fun fetchPixeldrain(what: String, block: suspend () -> LinkContent): LinkContent = try {
        withTimeoutOrNull(FETCH_TIMEOUT_MS) { block() }
            ?: throw FdvException(ErrorCode.TIMEOUT, "pixeldrain $what timeout after ${FETCH_TIMEOUT_MS / 1000}s")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val mapped = PixeldrainMapper.exception(e, what)
        errorLog.append(mapped.code, mapped.detail, Platform.PIXELDRAIN)
        throw mapped
    }

    companion object {
        const val FETCH_TIMEOUT_MS = 30_000L
    }
}
