package com.fdv.videodownloader.core.data.queue

import com.fdv.videodownloader.core.data.mapper.asModel
import com.fdv.videodownloader.core.data.mapper.toEnumOrNull
import com.fdv.videodownloader.core.data.repository.SavedInfoCleaner
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.SavedMedia
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/** A QUEUED row plus the URL to hand to the engine. */
data class QueuedDownload(
    val item: DownloadItem,
    val normalizedUrl: String,
)

/**
 * Persistence surface used by DownloadQueueManager (core:download). Lets core:download stay off
 * core:database and lets the queue be
 * unit-tested with an in-memory fake. Not meant for features.
 *
 * All transitions are conditional on the current status; Boolean results tell whether they applied.
 */
interface DownloadQueueStore {
    /** Startup: running rows (DOWNLOADING/PROCESSING/CONVERTING) -> INTERRUPTED, then sweep orphan temp dirs and
     *  half-written files in shared storage. */
    suspend fun reconcileAfterProcessStart(now: Long)

    /** Oldest QUEUED row that is not held back by a rate-limited Pixeldrain row. */
    suspend fun nextQueued(): QueuedDownload?

    /** Fails when the row is no longer QUEUED or is held back by a rate-limited Pixeldrain row. */
    suspend fun claim(id: Long, now: Long): Boolean
    /** Running -> PROCESSING; a CONVERTING row stays CONVERTING. */
    suspend fun markProcessing(id: Long)

    /** Running (DOWNLOADING/PROCESSING/CONVERTING) -> CONVERTING. */
    suspend fun markConverting(id: Long)
    suspend fun updateBytes(id: Long, downloadedBytes: Long?, totalBytes: Long?)
    suspend fun markCompleted(id: Long, saved: SavedMedia, now: Long): Boolean
    suspend fun markFailed(id: Long, code: ErrorCode, detail: String?): Boolean
    suspend fun cancelIfQueued(id: Long): Boolean
    suspend fun markCanceled(id: Long): Boolean
    /** Also discards the saved link info of the canceled rows. */
    suspend fun cancelAllQueued()
    suspend fun markInterrupted(id: Long): Boolean
    /** Deletes what the preview saved for the link of a finished or canceled row, unless another row needs it. */
    suspend fun discardSavedInfo(id: Long)

    /** A QUEUED row exists that is not held back. */
    suspend fun hasRunnableQueued(): Boolean

    /** Running (DOWNLOADING/PROCESSING/CONVERTING) + QUEUED rows that are not held back. */
    fun observeRunnablePendingCount(): Flow<Int>

    /** A Pixeldrain row other than [excludingId] is FAILED with RATE_LIMITED. */
    suspend fun hasRateLimitBarrier(excludingId: Long): Boolean
}

@Singleton
class RoomDownloadQueueStore @Inject constructor(
    private val dao: DownloadItemDao,
    private val tempFiles: TempFileStore,
    private val savedInfo: SavedInfoCleaner,
    private val saver: MediaStoreSaver,
) : DownloadQueueStore {

    override suspend fun reconcileAfterProcessStart(now: Long) {
        dao.interruptRunning()
        val statuses = dao.getIdsAndStatuses().associate { row ->
            row.id to (row.status.toEnumOrNull<DownloadStatus>() ?: DownloadStatus.FAILED)
        }
        tempFiles.sweep(statuses, now)
        saver.deleteUnfinished()
    }

    override suspend fun nextQueued(): QueuedDownload? =
        dao.nextQueued()?.let { QueuedDownload(it.asModel(), it.normalizedUrl) }

    override suspend fun claim(id: Long, now: Long): Boolean = dao.claim(id, now) > 0

    override suspend fun markProcessing(id: Long) {
        dao.markProcessing(id)
    }

    override suspend fun markConverting(id: Long) {
        dao.markConverting(id)
    }

    override suspend fun updateBytes(id: Long, downloadedBytes: Long?, totalBytes: Long?) {
        dao.updateBytes(id, downloadedBytes, totalBytes)
    }

    override suspend fun markCompleted(id: Long, saved: SavedMedia, now: Long): Boolean =
        dao.markCompleted(id, saved.contentUri, saved.displayName, saved.mimeType, saved.sizeBytes, now) > 0

    override suspend fun markFailed(id: Long, code: ErrorCode, detail: String?): Boolean =
        dao.markFailed(id, code.name, detail?.take(MAX_DETAIL)) > 0

    override suspend fun cancelIfQueued(id: Long): Boolean = dao.cancelIfQueued(id) > 0

    override suspend fun markCanceled(id: Long): Boolean = dao.markCanceled(id) > 0

    override suspend fun cancelAllQueued() {
        val urls = dao.getQueuedUrls()
        dao.cancelAllQueued()
        urls.forEach { savedInfo.discard(it, NO_ROW) }
    }

    override suspend fun discardSavedInfo(id: Long) {
        dao.get(id)?.let { savedInfo.discard(it.normalizedUrl, id) }
    }

    override suspend fun markInterrupted(id: Long): Boolean = dao.markInterrupted(id) > 0

    override suspend fun hasRunnableQueued(): Boolean = dao.hasRunnableQueued()

    override fun observeRunnablePendingCount(): Flow<Int> = dao.observeRunnablePendingCount()

    override suspend fun hasRateLimitBarrier(excludingId: Long): Boolean = dao.hasRateLimitBarrier(excludingId)

    private companion object {
        const val MAX_DETAIL = 2_048

        /** Ids start at 1: every row counts. */
        const val NO_ROW = 0L
    }
}
