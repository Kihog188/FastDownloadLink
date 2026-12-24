package com.fdv.videodownloader.core.data.storage

import android.content.Context
import com.fdv.videodownloader.core.model.DownloadStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Private per-item temp dirs at `noBackupFilesDir/downloads/<itemId>/`.
 * The dir is reused on retry so yt-dlp `--continue` can resume `.part` files.
 *
 * Layout:
 * - `<id>/`: yt-dlp output (partial and finished files, regular files only).
 * - `<id>/done/`: the finished download, moved here as soon as the engine is done. A retry with a file here
 *   skips the download.
 * - `<id>/conv/`: partial output of a conversion. Never survives a restart.
 */
@Singleton
class TempFileStore(private val root: File) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, "downloads"))

    fun dirFor(itemId: Long): File = File(root, itemId.toString())

    /** `<id>/done/`: holds exactly one file once the engine finished. Presence means "download complete". */
    fun finishedDirFor(itemId: Long): File = File(dirFor(itemId), DONE_DIR)

    /** The finished file, or null when the download has not completed (empty files are ignored). */
    fun finishedFile(itemId: Long): File? =
        finishedDirFor(itemId).listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.maxByOrNull { it.lastModified() }

    /**
     * Moves [file] into `<id>/done/` after clearing it. Rename first (same volume, instant), then
     * [Files.move] as a fallback.
     * @return the moved file.
     * @throws IOException when the file cannot be moved.
     */
    fun keepFinished(itemId: Long, file: File): File {
        val done = finishedDirFor(itemId)
        if (file.parentFile?.absoluteFile == done.absoluteFile) return file
        done.listFiles()?.forEach { it.deleteRecursively() }
        if (!done.isDirectory && !done.mkdirs()) throw IOException("Cannot create ${done.name}")
        val target = File(done, file.name)
        if (file.renameTo(target)) return target
        try {
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            throw IOException("Cannot move finished file: ${e.javaClass.simpleName}", e)
        }
        return target
    }

    /** `<id>/conv/`: partial conversion output. */
    fun conversionDirFor(itemId: Long): File = File(dirFor(itemId), CONVERSION_DIR)

    fun clearConversion(itemId: Long) {
        conversionDirFor(itemId).deleteRecursively()
    }

    fun delete(itemId: Long) {
        dirFor(itemId).deleteRecursively()
    }

    /**
     * Startup sweep: deletes dirs without a row, of COMPLETED / CANCELED rows, and of FAILED / INTERRUPTED
     * rows untouched for more than 7 days. QUEUED dirs are kept. Partial conversion output (`conv/`) of every
     * kept dir is deleted: a conversion never resumes.
     */
    fun sweep(statuses: Map<Long, DownloadStatus>, now: Long) {
        val dirs = root.listFiles() ?: return
        for (dir in dirs) {
            val id = dir.name.toLongOrNull()
            val status = id?.let { statuses[it] }
            val delete = when (status) {
                null, DownloadStatus.COMPLETED, DownloadStatus.CANCELED -> true
                DownloadStatus.FAILED, DownloadStatus.INTERRUPTED -> now - dir.lastModified() > STALE_AFTER_MS
                DownloadStatus.QUEUED,
                DownloadStatus.DOWNLOADING,
                DownloadStatus.PROCESSING,
                DownloadStatus.CONVERTING,
                -> false
            }
            if (delete) {
                dir.deleteRecursively()
            } else {
                File(dir, CONVERSION_DIR).deleteRecursively()
            }
        }
    }

    companion object {
        val STALE_AFTER_MS: Long = TimeUnit.DAYS.toMillis(7)
        private const val DONE_DIR = "done"
        private const val CONVERSION_DIR = "conv"
    }
}
