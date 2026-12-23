package com.fdv.videodownloader.core.data.storage

import android.content.Context
import com.fdv.videodownloader.core.model.DownloadStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Private per-item temp dirs at `noBackupFilesDir/downloads/<itemId>/`.
 * The dir is reused on retry so yt-dlp `--continue` can resume `.part` files.
 */
@Singleton
class TempFileStore(private val root: File) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, "downloads"))

    fun dirFor(itemId: Long): File = File(root, itemId.toString())

    fun delete(itemId: Long) {
        dirFor(itemId).deleteRecursively()
    }

    /**
     * Startup sweep: deletes dirs without a row, of COMPLETED / CANCELED rows, and of FAILED / INTERRUPTED
     * rows untouched for more than 7 days. QUEUED dirs are kept.
     */
    fun sweep(statuses: Map<Long, DownloadStatus>, now: Long) {
        val dirs = root.listFiles() ?: return
        for (dir in dirs) {
            val id = dir.name.toLongOrNull()
            val status = id?.let { statuses[it] }
            val delete = when (status) {
                null, DownloadStatus.COMPLETED, DownloadStatus.CANCELED -> true
                DownloadStatus.FAILED, DownloadStatus.INTERRUPTED -> now - dir.lastModified() > STALE_AFTER_MS
                DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PROCESSING -> false
            }
            if (delete) dir.deleteRecursively()
        }
    }

    companion object {
        val STALE_AFTER_MS: Long = TimeUnit.DAYS.toMillis(7)
    }
}
