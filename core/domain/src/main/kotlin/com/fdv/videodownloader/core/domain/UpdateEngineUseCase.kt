package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.model.EngineUpdateState
import javax.inject.Inject
import kotlinx.coroutines.flow.first

sealed interface EngineUpdateOutcome {
    /** A download is running: nothing was done. */
    data object Busy : EngineUpdateOutcome

    /** [state] is Updated, UpToDate or Failed. */
    data class Done(val state: EngineUpdateState) : EngineUpdateOutcome
}

/**
 * Engine update entry point used by Home, Downloads and Settings. The queue cannot start a new download while the
 * update holds EngineLock; the small window between this check and taking the lock is accepted (a download
 * claimed in that window simply runs on the old binary file, which yt-dlp already loaded).
 */
class UpdateEngineUseCase @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val engineRepository: EngineRepository,
) {
    suspend operator fun invoke(): EngineUpdateOutcome {
        if (downloadRepository.observeHasRunning().first()) return EngineUpdateOutcome.Busy
        return EngineUpdateOutcome.Done(engineRepository.update())
    }
}
