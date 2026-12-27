package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.storage.SpaceNeeds
import com.fdv.videodownloader.core.data.storage.StorageInfo
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

sealed interface EnqueueResult {
    data class Enqueued(val itemId: Long) : EnqueueResult

    /** Same media + same choice already finished and the file still exists. */
    data class AlreadyDownloaded(val itemId: Long) : EnqueueResult

    /** The temporary and the saved copy do not fit together. Nothing inserted. */
    data object NotEnoughSpace : EnqueueResult
}

/**
 * Adds a download to the queue.
 *
 * Split in [precheck] + [invoke] so the ViewModel can request WRITE_EXTERNAL_STORAGE (API 26-28) between
 * the duplicate / space checks and the insert.
 */
class EnqueueDownloadUseCase @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val storageInfo: StorageInfo,
    private val scheduler: DownloadScheduler,
    private val errorLog: ErrorLogStore,
) {

    /** @return null when the download may be added, otherwise the blocking result. */
    suspend fun precheck(info: MediaInfo, choice: FormatChoice, estimatedBytes: Long?, force: Boolean): EnqueueResult? {
        if (!force) {
            downloadRepository.findCompletedDuplicate(info, choice)?.let { return EnqueueResult.AlreadyDownloaded(it.id) }
        }
        if (estimatedBytes != null && !storageInfo.fits(SpaceNeeds.single(estimatedBytes))) return EnqueueResult.NotEnoughSpace
        return null
    }

    /**
     * @throws FdvException when inserting / starting fails; the failure is already written to ErrorLogStore.
     *
     * Runs [precheck] (skipped when [initialError] is set), saves the choice for next time (an archive offers no
     * choice, so it keeps the previous one), inserts the row and starts the queue. The row keeps the video container
     * that is set now. With [initialError] the row is inserted directly as FAILED (storage permission denied)
     * and the queue is not started.
     */
    suspend operator fun invoke(
        info: MediaInfo,
        link: LinkParseResult.Valid,
        choice: FormatChoice,
        estimatedBytes: Long?,
        force: Boolean,
        initialError: ErrorCode? = null,
    ): EnqueueResult {
        if (initialError == null) {
            precheck(info, choice, estimatedBytes, force)?.let { return it }
        }
        try {
            if (info.archiveType == null) preferencesRepository.setLastChoice(choice)
            val id = downloadRepository.enqueue(
                info = info,
                // File hosts store their canonical page and hand a direct file URL to the engine.
                sourceUrl = info.canonicalUrl ?: link.sourceUrl,
                normalizedUrl = info.engineUrl ?: link.normalizedUrl,
                choice = choice,
                initialError = initialError,
                videoContainer = preferencesRepository.preferences.first().videoContainer,
            )
            if (initialError == null) scheduler.start()
            return EnqueueResult.Enqueued(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FdvException) {
            errorLog.append(e.code, "enqueue: ${e.detail}", info.platform)
            throw e
        } catch (e: Exception) {
            // Unexpected (database error, disk full…): logged locally, surfaced as UNKNOWN.
            val detail = "enqueue: ${e.javaClass.simpleName}: ${e.message}"
            errorLog.append(ErrorCode.UNKNOWN, detail, info.platform)
            throw FdvException(ErrorCode.UNKNOWN, detail, e)
        }
    }
}
