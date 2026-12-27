package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.NewDownload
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

sealed interface EnqueueListResult {
    data class Enqueued(val itemIds: List<Long>) : EnqueueListResult

    /** The selected files and the temporary copies of those running together do not fit. Nothing inserted. */
    data object NotEnoughSpace : EnqueueListResult
}

/**
 * Adds the selected files of a list as separate Original rows, in list order, in one transaction.
 * No duplicate check and the last format choice is not touched (the format sheet is not involved).
 */
class EnqueueListUseCase @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val storageInfo: StorageInfo,
    private val scheduler: DownloadScheduler,
    private val errorLog: ErrorLogStore,
) {

    /** Unknown sizes count as 0. @return null when the items may be added. */
    suspend fun precheck(items: List<MediaInfo>): EnqueueListResult? {
        val parallel = preferencesRepository.preferences.first().maxConcurrentDownloads
        val need = SpaceNeeds.list(items.map { it.fileSizeBytes ?: 0L }, parallel)
        return if (storageInfo.fits(need)) null else EnqueueListResult.NotEnoughSpace
    }

    /**
     * @param initialError STORAGE_PERMISSION_DENIED inserts every row as FAILED and does not start the queue.
     * @throws FdvException when the insert fails; already written to ErrorLogStore.
     */
    suspend operator fun invoke(items: List<MediaInfo>, initialError: ErrorCode? = null): EnqueueListResult {
        val platform = items.firstOrNull()?.platform
        try {
            val downloads = items.map { info ->
                val sourceUrl = info.canonicalUrl
                val engineUrl = info.engineUrl
                if (sourceUrl == null || engineUrl == null) {
                    throw FdvException(ErrorCode.UNKNOWN, "list item ${info.id} has no canonical/engine url")
                }
                NewDownload(info, sourceUrl, engineUrl, FormatChoice.Original, initialError)
            }
            val ids = downloadRepository.enqueueAll(downloads)
            if (initialError == null && ids.isNotEmpty()) scheduler.start()
            return EnqueueListResult.Enqueued(ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FdvException) {
            errorLog.append(e.code, "enqueue list: ${e.detail}", platform)
            throw e
        } catch (e: Exception) {
            val detail = "enqueue list: ${e.javaClass.simpleName}: ${e.message}"
            errorLog.append(ErrorCode.UNKNOWN, detail, platform)
            throw FdvException(ErrorCode.UNKNOWN, detail, e)
        }
    }
}
