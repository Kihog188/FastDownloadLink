package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.EngineUpdateState
import kotlinx.coroutines.flow.StateFlow

interface EngineRepository {
    val engineState: StateFlow<EngineState>

    /** Shared by Home, Downloads and Settings so every screen shows the same update progress. */
    val updateState: StateFlow<EngineUpdateState>

    /**
     * Extracts Python / yt-dlp / ffmpeg (blocking, seconds on first run). Called once by AppInitializer on a
     * background scope. `app` does not depend on core:engine, so it initialises through here.
     */
    suspend fun initialize()

    suspend fun currentVersion(): String?

    /** Runs the update while holding the engine mutex shared with the download queue. */
    suspend fun update(): EngineUpdateState
}
