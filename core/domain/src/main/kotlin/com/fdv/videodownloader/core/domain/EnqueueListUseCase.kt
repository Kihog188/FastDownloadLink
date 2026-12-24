package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.NewDownload
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.storage.StorageInfo
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

sealed interface EnqueueListResult {
    data class Enqueued(val itemIds: List<Long>) : EnqueueListResult

    /** Sum of known sizes > free space. Nothing inserted. */
    data object NotEnoughSpace : EnqueueListResult
}

/**
 * Adds the selected files of a list as separate Original rows, in list order, in one transaction.
 * No duplicate check and the last format choice is not touched (the format sheet is not involved).
 */
class EnqueueListUseCase @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val storageInfo: StorageInfo,
    private val scheduler: DownloadScheduler,
    private val errorLog: ErrorLogStore,
) {

    /** Unknown sizes count as 0. @return null when the items may be added. */
    fun precheck(items: List<MediaInfo>): EnqueueListResult? {
        val total = items.sumOf { it.fileSizeBytes ?: 0L }
        return if (total > storageInfo.freeBytes()) EnqueueListResult.NotEnoughSpace else null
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
