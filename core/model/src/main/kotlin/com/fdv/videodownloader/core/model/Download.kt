package com.fdv.videodownloader.core.model

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PROCESSING,

    /** Re-encoding a file the device cannot decode in hardware. Determinate progress when the duration is known. */
    CONVERTING,
    COMPLETED,
    FAILED,
    CANCELED,
    INTERRUPTED,
    ;

    val isRunning: Boolean get() = this == DOWNLOADING || this == PROCESSING || this == CONVERTING
    val isPending: Boolean get() = this == QUEUED || isRunning
    val canRetry: Boolean get() = this == FAILED || this == CANCELED || this == INTERRUPTED
}

/** One row of the download queue / history. Times are epoch millis. */
data class DownloadItem(
    val id: Long,
    val sourceUrl: String,
    val platform: Platform,
    val extractorKey: String?,
    val mediaId: String?,
    val title: String,
    val uploader: String?,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
    val choice: FormatChoice,
    val status: DownloadStatus,
    val downloadedBytes: Long?,
    val totalBytes: Long?,
    /** MediaStore content URI, set when COMPLETED. */
    val contentUri: String?,
    val fileName: String?,
    val mimeType: String?,
    val fileSizeBytes: Long?,
    val fileMissing: Boolean,
    val errorCode: ErrorCode?,
    val createdAt: Long,
    val startedAt: Long?,
    val completedAt: Long?,
    /** Setting at the time the row was added; later changes of the setting do not affect it. */
    val videoContainer: VideoContainer = VideoContainer.MP4,
    /** "ZIP", "RAR"...; null = video/audio. For an archive, [title] is the full original file name. */
    val archiveType: String? = null,
) {
    val isArchive: Boolean get() = archiveType != null
}

/** Live, in-memory progress of a running download. */
data class DownloadProgress(
    /** 0f..1f, null when indeterminate (e.g. merging / converting). */
    val fraction: Float?,
    val bytesPerSecond: Long?,
    val etaSeconds: Long?,
    val downloadedBytes: Long?,
    val totalBytes: Long?,
)

data class ActiveDownload(
    val item: DownloadItem,
    val progress: DownloadProgress?,
)
