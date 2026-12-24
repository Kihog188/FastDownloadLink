package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.network.NetworkStatus
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.repository.EngineUpdateCheckRepository
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.EngineUpdateState
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

sealed interface AutoUpdateOutcome {
    /** Not due, engine not ready, offline or a download is running: nothing was done. */
    data object Skipped : AutoUpdateOutcome

    /** The update ran; the timestamp is recorded only for Updated / UpToDate. */
    data class Done(val state: EngineUpdateState) : AutoUpdateOutcome

    /** Unexpected error outside the update itself (for example the preferences store). */
    data class Error(val cause: Exception) : AutoUpdateOutcome
}

/**
 * Background yt-dlp update run once per process start, after engine init. Goes through [UpdateEngineUseCase], so
 * it shares the in-flight update with a manual one, holds EngineLock and returns Busy while a download runs.
 */
class AutoUpdateEngineUseCase @Inject constructor(
    private val updateEngine: UpdateEngineUseCase,
    private val engineRepository: EngineRepository,
    private val checkRepository: EngineUpdateCheckRepository,
    private val networkStatus: NetworkStatus,
    private val clock: Clock,
) {
    suspend operator fun invoke(): AutoUpdateOutcome = try {
        runOnce()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AutoUpdateOutcome.Error(e)
    }

    private suspend fun runOnce(): AutoUpdateOutcome {
        if (engineRepository.engineState.value != EngineState.READY) return AutoUpdateOutcome.Skipped
        if (!isDue(checkRepository.lastCheckAt(), clock.millis())) return AutoUpdateOutcome.Skipped
        if (!networkStatus.isOnline()) return AutoUpdateOutcome.Skipped
        return when (val outcome = updateEngine()) {
            EngineUpdateOutcome.Busy -> AutoUpdateOutcome.Skipped
            is EngineUpdateOutcome.Done -> {
                val state = outcome.state
                if (state is EngineUpdateState.Updated || state == EngineUpdateState.UpToDate) {
                    checkRepository.setLastCheckAt(clock.millis())
                }
                AutoUpdateOutcome.Done(state)
            }
        }
    }

    companion object {
        val INTERVAL_MILLIS: Long = TimeUnit.DAYS.toMillis(7)

        /**
         * Due when nothing was recorded yet (fresh install still on the bundled yt-dlp), when the last success is
         * at least [INTERVAL_MILLIS] old, or when the clock is behind the stored time (clock was changed).
         */
        fun isDue(lastCheckAt: Long?, now: Long): Boolean {
            if (lastCheckAt == null) return true
            if (now < lastCheckAt) return true
            return now - lastCheckAt >= INTERVAL_MILLIS
        }
    }
}
