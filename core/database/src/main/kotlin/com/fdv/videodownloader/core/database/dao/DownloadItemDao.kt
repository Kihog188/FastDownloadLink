package com.fdv.videodownloader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.fdv.videodownloader.core.database.entity.CompletedFileRef
import com.fdv.videodownloader.core.database.entity.DownloadItemEntity
import com.fdv.videodownloader.core.database.entity.IdAndStatus
import kotlinx.coroutines.flow.Flow

/**
 * Queries for the download queue and history.
 *
 * Every state transition is a conditional UPDATE on the expected current status, so concurrent
 * actions (cancel vs. completion, claim vs. cancel) cannot overwrite each other. The returned Int
 * is the number of rows changed: 0 means the transition did not apply.
 */
@Dao
interface DownloadItemDao {

    @Insert
    suspend fun insert(entity: DownloadItemEntity): Long

    @Update
    suspend fun update(entity: DownloadItemEntity)

    @Query("SELECT * FROM download_items WHERE status != 'COMPLETED' ORDER BY id ASC")
    fun observeActive(): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE status = 'COMPLETED' ORDER BY completed_at DESC, id DESC")
    fun observeCompleted(): Flow<List<DownloadItemEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM download_items WHERE status IN ('DOWNLOADING','PROCESSING'))")
    fun observeHasRunning(): Flow<Boolean>

    @Query("SELECT COUNT(*) FROM download_items WHERE status IN ('QUEUED','DOWNLOADING','PROCESSING')")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT * FROM download_items WHERE id = :id")
    suspend fun get(id: Long): DownloadItemEntity?

    @Query("SELECT * FROM download_items WHERE status = 'QUEUED' ORDER BY id ASC LIMIT 1")
    suspend fun nextQueued(): DownloadItemEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM download_items WHERE status = 'QUEUED')")
    suspend fun hasQueued(): Boolean

    @Query(
        "UPDATE download_items SET status = 'DOWNLOADING', started_at = :now, error_code = NULL, error_detail = NULL " +
            "WHERE id = :id AND status = 'QUEUED'",
    )
    suspend fun claim(id: Long, now: Long): Int

    /** Startup reconciliation: nothing can be running in a fresh process. */
    @Query("UPDATE download_items SET status = 'INTERRUPTED' WHERE status IN ('DOWNLOADING','PROCESSING')")
    suspend fun interruptRunning(): Int

    @Query("UPDATE download_items SET status = 'PROCESSING' WHERE id = :id AND status IN ('DOWNLOADING','PROCESSING')")
    suspend fun markProcessing(id: Long): Int

    @Query("UPDATE download_items SET downloaded_bytes = :downloaded, total_bytes = :total WHERE id = :id")
    suspend fun updateBytes(id: Long, downloaded: Long?, total: Long?)

    @Query(
        "UPDATE download_items SET status = 'COMPLETED', content_uri = :contentUri, file_name = :fileName, " +
            "mime_type = :mimeType, file_size = :fileSize, file_missing = 0, completed_at = :now, " +
            "downloaded_bytes = :fileSize, total_bytes = :fileSize, error_code = NULL, error_detail = NULL " +
            "WHERE id = :id AND status IN ('DOWNLOADING','PROCESSING')",
    )
    suspend fun markCompleted(id: Long, contentUri: String, fileName: String, mimeType: String, fileSize: Long, now: Long): Int

    @Query(
        "UPDATE download_items SET status = 'FAILED', error_code = :errorCode, error_detail = :errorDetail " +
            "WHERE id = :id AND status IN ('DOWNLOADING','PROCESSING')",
    )
    suspend fun markFailed(id: Long, errorCode: String, errorDetail: String?): Int

    @Query("UPDATE download_items SET status = 'CANCELED' WHERE id = :id AND status IN ('QUEUED','DOWNLOADING','PROCESSING')")
    suspend fun markCanceled(id: Long): Int

    @Query("UPDATE download_items SET status = 'CANCELED' WHERE id = :id AND status = 'QUEUED'")
    suspend fun cancelIfQueued(id: Long): Int

    @Query("UPDATE download_items SET status = 'CANCELED' WHERE status = 'QUEUED'")
    suspend fun cancelAllQueued(): Int

    @Query("UPDATE download_items SET status = 'INTERRUPTED' WHERE id = :id AND status IN ('DOWNLOADING','PROCESSING')")
    suspend fun markInterrupted(id: Long): Int

    /** "Retry" / "Download again": same url and choice. Keeps byte counters for resumed .part files. */
    @Query(
        "UPDATE download_items SET status = 'QUEUED', error_code = NULL, error_detail = NULL, started_at = NULL " +
            "WHERE id = :id AND status IN ('FAILED','CANCELED','INTERRUPTED')",
    )
    suspend fun requeue(id: Long): Int

    /** "Download again" for a finished item whose file is gone: back to the queue as a fresh download. */
    @Query(
        "UPDATE download_items SET status = 'QUEUED', content_uri = NULL, file_name = NULL, mime_type = NULL, " +
            "file_size = NULL, file_missing = 0, completed_at = NULL, started_at = NULL, downloaded_bytes = NULL, " +
            "total_bytes = NULL, error_code = NULL, error_detail = NULL WHERE id = :id AND status = 'COMPLETED'",
    )
    suspend fun requeueCompleted(id: Long): Int

    @Query(
        """SELECT * FROM download_items WHERE status = 'COMPLETED' AND extractor_key = :extractorKey AND media_id = :mediaId
           AND choice_type = :choiceType AND video_height IS :height AND audio_container IS :audioContainer AND file_missing = 0
           ORDER BY completed_at DESC LIMIT 1""",
    )
    suspend fun findCompleted(
        extractorKey: String,
        mediaId: String,
        choiceType: String,
        height: Int?,
        audioContainer: String?,
    ): DownloadItemEntity?

    @Query("SELECT id, status FROM download_items")
    suspend fun getIdsAndStatuses(): List<IdAndStatus>

    @Query("SELECT id, content_uri, file_missing FROM download_items WHERE status = 'COMPLETED'")
    suspend fun getCompletedFileRefs(): List<CompletedFileRef>

    @Query("UPDATE download_items SET file_missing = :missing WHERE id = :id")
    suspend fun setFileMissing(id: Long, missing: Boolean)

    @Query("DELETE FROM download_items WHERE id = :id")
    suspend fun delete(id: Long)
}
