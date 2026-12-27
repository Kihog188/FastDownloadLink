package com.fdv.videodownloader.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One row of the download queue / history.
 *
 * Enum-like columns (`platform`, `status`, `choice_type`, `audio_container`, `video_container`, `error_code`)
 * are stored as the enum name in TEXT and parsed leniently in core:data, so a renamed or removed enum constant
 * never crashes reading old rows.
 */
@Entity(
    tableName = "download_items",
    indices = [
        Index(value = ["status"]),
        Index(value = ["extractor_key", "media_id"]),
        Index(value = ["completed_at"]),
    ],
)
data class DownloadItemEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "source_url") val sourceUrl: String,
    @ColumnInfo(name = "normalized_url") val normalizedUrl: String,
    @ColumnInfo(name = "platform") val platform: String,
    @ColumnInfo(name = "extractor_key") val extractorKey: String?,
    @ColumnInfo(name = "media_id") val mediaId: String?,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "uploader") val uploader: String?,
    @ColumnInfo(name = "thumbnail_url") val thumbnailUrl: String?,
    @ColumnInfo(name = "duration_sec") val durationSec: Long?,
    /** [CHOICE_VIDEO], [CHOICE_AUDIO] or [CHOICE_ORIGINAL] (no height / container). */
    @ColumnInfo(name = "choice_type") val choiceType: String,
    @ColumnInfo(name = "video_height") val videoHeight: Int?,
    @ColumnInfo(name = "audio_container") val audioContainer: String?,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "downloaded_bytes") val downloadedBytes: Long?,
    @ColumnInfo(name = "total_bytes") val totalBytes: Long?,
    @ColumnInfo(name = "content_uri") val contentUri: String?,
    @ColumnInfo(name = "file_name") val fileName: String?,
    @ColumnInfo(name = "mime_type") val mimeType: String?,
    @ColumnInfo(name = "file_size") val fileSize: Long?,
    @ColumnInfo(name = "file_missing", defaultValue = "0") val fileMissing: Boolean = false,
    @ColumnInfo(name = "error_code") val errorCode: String?,
    /** Shortened technical log (<= 2 KB). Never shown in the UI. */
    @ColumnInfo(name = "error_detail") val errorDetail: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "started_at") val startedAt: Long?,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
    /** Container chosen for a [CHOICE_VIDEO] row when it was added; other rows ignore it. */
    @ColumnInfo(name = "video_container", defaultValue = "MP4") val videoContainer: String = "MP4",
    /** "ZIP", "RAR"... for an archive, null for video and audio. */
    @ColumnInfo(name = "archive_type") val archiveType: String? = null,
) {
    companion object {
        const val CHOICE_VIDEO = "VIDEO"
        const val CHOICE_AUDIO = "AUDIO"
        const val CHOICE_ORIGINAL = "ORIGINAL"
    }
}

/** Projection used by the startup temp-dir sweep. */
data class IdAndStatus(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "status") val status: String,
)

/** Projection used to re-check MediaStore availability of finished files. */
data class CompletedFileRef(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "content_uri") val contentUri: String?,
    @ColumnInfo(name = "file_missing") val fileMissing: Boolean,
)
