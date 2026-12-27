package com.fdv.videodownloader.core.data.mapper

import com.fdv.videodownloader.core.database.entity.DownloadItemEntity
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer

internal inline fun <reified T : Enum<T>> String?.toEnumOrNull(): T? =
    this?.let { name -> enumValues<T>().firstOrNull { it.name == name } }

/** Rows written by 1.0.0 only contain VIDEO / AUDIO; anything unknown reads as video, as before. */
internal fun DownloadItemEntity.choice(): FormatChoice = when (choiceType) {
    DownloadItemEntity.CHOICE_AUDIO -> FormatChoice.Audio(audioContainer.toEnumOrNull<AudioContainer>() ?: AudioContainer.M4A)
    DownloadItemEntity.CHOICE_ORIGINAL -> FormatChoice.Original
    else -> FormatChoice.Video(videoHeight ?: FormatChoice.MAX_VIDEO_HEIGHT)
}

fun DownloadItemEntity.asModel(): DownloadItem = DownloadItem(
    id = id,
    sourceUrl = sourceUrl,
    platform = platform.toEnumOrNull<Platform>() ?: Platform.OTHER,
    extractorKey = extractorKey,
    mediaId = mediaId,
    title = title,
    uploader = uploader,
    thumbnailUrl = thumbnailUrl,
    durationSeconds = durationSec,
    choice = choice(),
    // Unknown status (should not happen) is shown as failed rather than crashing.
    status = status.toEnumOrNull<DownloadStatus>() ?: DownloadStatus.FAILED,
    downloadedBytes = downloadedBytes,
    totalBytes = totalBytes,
    contentUri = contentUri,
    fileName = fileName,
    mimeType = mimeType,
    fileSizeBytes = fileSize,
    fileMissing = fileMissing,
    errorCode = errorCode.toEnumOrNull<ErrorCode>() ?: if (status == DownloadStatus.FAILED.name) ErrorCode.UNKNOWN else null,
    createdAt = createdAt,
    startedAt = startedAt,
    completedAt = completedAt,
    videoContainer = videoContainer.toEnumOrNull<VideoContainer>() ?: VideoContainer.MP4,
    archiveType = archiveType,
)

internal data class ChoiceColumns(val type: String, val height: Int?, val audio: String?)

internal fun FormatChoice.columns(): ChoiceColumns = when (this) {
    is FormatChoice.Video -> ChoiceColumns(DownloadItemEntity.CHOICE_VIDEO, height, null)
    is FormatChoice.Audio -> ChoiceColumns(DownloadItemEntity.CHOICE_AUDIO, null, container.name)
    FormatChoice.Original -> ChoiceColumns(DownloadItemEntity.CHOICE_ORIGINAL, null, null)
}

internal fun newEntity(
    info: MediaInfo,
    platform: Platform,
    sourceUrl: String,
    normalizedUrl: String,
    choice: FormatChoice,
    initialError: ErrorCode?,
    now: Long,
    videoContainer: VideoContainer = VideoContainer.MP4,
): DownloadItemEntity {
    val c = choice.columns()
    return DownloadItemEntity(
        sourceUrl = sourceUrl,
        normalizedUrl = normalizedUrl,
        platform = platform.name,
        extractorKey = info.extractorKey,
        mediaId = info.id,
        title = info.title,
        uploader = info.uploader,
        thumbnailUrl = info.thumbnailUrl,
        durationSec = info.durationSeconds,
        choiceType = c.type,
        videoHeight = c.height,
        audioContainer = c.audio,
        status = if (initialError == null) DownloadStatus.QUEUED.name else DownloadStatus.FAILED.name,
        downloadedBytes = null,
        // The whole file is downloaded as is, so a known source size is the final size.
        totalBytes = if (choice == FormatChoice.Original) info.fileSizeBytes else null,
        contentUri = null,
        fileName = null,
        mimeType = null,
        fileSize = null,
        fileMissing = false,
        errorCode = initialError?.name,
        errorDetail = null,
        createdAt = now,
        startedAt = null,
        completedAt = null,
        videoContainer = videoContainer.name,
        archiveType = info.archiveType,
    )
}
