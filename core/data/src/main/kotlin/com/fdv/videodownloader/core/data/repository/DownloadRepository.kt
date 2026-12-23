package com.fdv.videodownloader.core.data.repository

import android.content.IntentSender
import com.fdv.videodownloader.core.model.ActiveDownload
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import kotlinx.coroutines.flow.Flow

interface DownloadRepository {
    /** Every item that is not COMPLETED, FIFO, merged with live progress. */
    fun observeActive(): Flow<List<ActiveDownload>>

    /** COMPLETED items, newest first. */
    fun observeCompleted(): Flow<List<DownloadItem>>

    /** True while any item is DOWNLOADING or PROCESSING. */
    fun observeHasRunning(): Flow<Boolean>

    suspend fun get(id: Long): DownloadItem?

    /**
     * Inserts a row and returns its id. Does not start the service.
     * [initialError] != null inserts the row directly as FAILED with that code (Android 8-9 storage
     * permission denied: the item still appears in the list with "Open settings").
     */
    suspend fun enqueue(
        info: MediaInfo,
        sourceUrl: String,
        normalizedUrl: String,
        choice: FormatChoice,
        initialError: ErrorCode? = null,
    ): Long

    suspend fun findCompletedDuplicate(info: MediaInfo, choice: FormatChoice): DownloadItem?

    /** FAILED / CANCELED / INTERRUPTED -> QUEUED, keeping url and choice. */
    suspend fun requeue(id: Long)

    /** Removes an unfinished item from the list and deletes its temp files. */
    suspend fun removeFromList(id: Long)

    suspend fun deleteHistory(id: Long, alsoDeleteFile: Boolean): DeleteResult

    /** Re-checks MediaStore for COMPLETED items and updates fileMissing. */
    suspend fun refreshFileAvailability()

    suspend fun fileExists(id: Long): Boolean
}

sealed interface DeleteResult {
    data object Done : DeleteResult

    /** Android 10+: the app no longer owns the media file; ask the user via the system dialog. */
    data class NeedsUserConsent(val intentSender: IntentSender) : DeleteResult

    data object Failed : DeleteResult
}
