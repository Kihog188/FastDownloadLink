package com.fdv.videodownloader.core.common.ui

import androidx.annotation.StringRes
import com.fdv.videodownloader.core.common.R
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.Platform

/** Maps domain enums to string resources shared by features and notifications. */

@StringRes
fun ErrorCode.messageRes(): Int = when (this) {
    ErrorCode.INVALID_URL -> R.string.error_invalid_url
    ErrorCode.UNSUPPORTED_URL -> R.string.error_unsupported_url
    ErrorCode.PLAYLIST_NOT_SUPPORTED -> R.string.error_playlist_not_supported
    ErrorCode.LOGIN_REQUIRED -> R.string.error_login_required
    ErrorCode.PRIVATE_OR_REMOVED -> R.string.error_private_or_removed
    ErrorCode.GEO_BLOCKED -> R.string.error_geo_blocked
    ErrorCode.DRM_PROTECTED -> R.string.error_drm_protected
    ErrorCode.LIVE_NOT_SUPPORTED -> R.string.error_live_not_supported
    ErrorCode.EXTRACTOR_ERROR -> R.string.error_extractor
    ErrorCode.NETWORK -> R.string.error_network
    ErrorCode.TIMEOUT -> R.string.error_timeout
    ErrorCode.NO_SPACE -> R.string.error_no_space
    ErrorCode.STORAGE_PERMISSION_DENIED -> R.string.error_storage_permission_denied
    ErrorCode.POSTPROCESS_ERROR -> R.string.error_postprocess
    ErrorCode.UNKNOWN -> R.string.error_unknown
    ErrorCode.RATE_LIMITED, ErrorCode.FILE_LOCKED -> R.string.error_rate_limited
    ErrorCode.UNSUPPORTED_FILE -> R.string.error_unsupported_file
    ErrorCode.NO_MEDIA_IN_LIST -> R.string.error_no_media_in_list
}

@StringRes
fun Platform.labelRes(): Int = when (this) {
    Platform.YOUTUBE -> R.string.platform_youtube
    Platform.TIKTOK -> R.string.platform_tiktok
    Platform.X -> R.string.platform_x
    Platform.INSTAGRAM -> R.string.platform_instagram
    Platform.FACEBOOK -> R.string.platform_facebook
    Platform.PIXELDRAIN -> R.string.platform_pixeldrain
    Platform.OTHER -> R.string.platform_other
}

@StringRes
fun DownloadStatus.labelRes(): Int = when (this) {
    DownloadStatus.QUEUED -> R.string.status_waiting
    DownloadStatus.DOWNLOADING -> R.string.status_downloading
    DownloadStatus.PROCESSING -> R.string.status_processing
    DownloadStatus.CONVERTING -> R.string.status_converting
    DownloadStatus.COMPLETED -> R.string.status_completed
    DownloadStatus.FAILED -> R.string.status_failed
    DownloadStatus.CANCELED -> R.string.status_cancelled
    DownloadStatus.INTERRUPTED -> R.string.status_interrupted
}
