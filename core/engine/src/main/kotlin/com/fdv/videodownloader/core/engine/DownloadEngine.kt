package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.model.DownloadProgress
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.VideoContainer
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Boundary around the yt-dlp engine. Everything outside core:engine talks to this
 * interface only, so the engine can be replaced without touching other modules.
 */
interface DownloadEngine {
    val state: StateFlow<EngineState>

    /** Extracts Python/yt-dlp/ffmpeg on first run. Blocking work, call once from AppInitializer. */
    suspend fun initialize()

    /**
     * Runs `yt-dlp -J` for [url]. Waits for [EngineState.READY] first. The result is kept for a short time so
     * that [download] of the same URL can start without extracting again.
     * @throws com.fdv.videodownloader.core.model.FdvException with a mapped error code.
     */
    suspend fun fetchInfo(url: String): MediaInfo

    /** Longest time [fetchInfo] may take for [url] once the engine is ready, over all its attempts. */
    fun infoTimeoutMs(url: String): Long = 30_000L

    /**
     * Cold flow that runs one download. Cancelling the collector must kill the yt-dlp process
     * (destroyProcessById). Emits [EngineDownloadEvent.Finished] last on success; failures are
     * thrown as [com.fdv.videodownloader.core.model.FdvException].
     */
    fun download(request: EngineDownloadRequest): Flow<EngineDownloadEvent>

    /** Forgets what [fetchInfo] kept for [url], once no download needs it any more. */
    suspend fun discardInfo(url: String) {}

    suspend fun version(): String?

    /** Updates yt-dlp from the official stable channel. @throws com.fdv.videodownloader.core.model.FdvException on failure. */
    suspend fun update(): EngineUpdateResult
}

data class EngineDownloadRequest(
    /** "dl-<itemId>"; used to cancel the process. */
    val processId: String,
    val url: String,
    val choice: FormatChoice,
    /** Private temp dir for this item; reused on retry so yt-dlp can resume .part files. */
    val outputDir: File,
    /** Source signals download limits with HTTP 403/429 or a non-media body: map those to RATE_LIMITED. */
    val rateLimitSignals: Boolean = false,
    /** [url] is known to be one plain file (file host API), not a page or a stream manifest. */
    val directFile: Boolean = false,
    /** Only used by [FormatChoice.Video]. */
    val container: VideoContainer = VideoContainer.MP4,
) {
    /** File host downloads never go through [DownloadEngine.fetchInfo] and always start from [url]. */
    internal val canUseSavedInfo: Boolean get() = !directFile && !rateLimitSignals
}

sealed interface EngineDownloadEvent {
    data class Progress(val progress: DownloadProgress) : EngineDownloadEvent
    /** ffmpeg merge / audio extraction started (UI shows indeterminate progress). */
    data object Processing : EngineDownloadEvent
    data class Finished(val file: File) : EngineDownloadEvent
}

sealed interface EngineUpdateResult {
    data class Updated(val version: String) : EngineUpdateResult
    data object UpToDate : EngineUpdateResult
}
