package com.fdv.videodownloader.core.model

/** User-facing error codes. */
enum class ErrorCode(
    val retryable: Boolean,
    val suggestsEngineUpdate: Boolean,
) {
    INVALID_URL(retryable = false, suggestsEngineUpdate = false),
    UNSUPPORTED_URL(retryable = false, suggestsEngineUpdate = false),
    PLAYLIST_NOT_SUPPORTED(retryable = false, suggestsEngineUpdate = false),
    LOGIN_REQUIRED(retryable = false, suggestsEngineUpdate = false),
    PRIVATE_OR_REMOVED(retryable = false, suggestsEngineUpdate = false),
    GEO_BLOCKED(retryable = false, suggestsEngineUpdate = false),
    DRM_PROTECTED(retryable = false, suggestsEngineUpdate = false),
    LIVE_NOT_SUPPORTED(retryable = false, suggestsEngineUpdate = false),
    EXTRACTOR_ERROR(retryable = true, suggestsEngineUpdate = true),
    NETWORK(retryable = true, suggestsEngineUpdate = false),
    TIMEOUT(retryable = true, suggestsEngineUpdate = false),
    /** Retryable: a file that finished downloading is kept, so a retry only repeats the save. */
    NO_SPACE(retryable = true, suggestsEngineUpdate = false),
    STORAGE_PERMISSION_DENIED(retryable = false, suggestsEngineUpdate = false),
    POSTPROCESS_ERROR(retryable = true, suggestsEngineUpdate = false),
    UNKNOWN(retryable = true, suggestsEngineUpdate = true),
    /** The source refuses downloads for now (HTTP 429/403, captcha page, availability flag). */
    RATE_LIMITED(retryable = true, suggestsEngineUpdate = false),
    /** The source refuses this one file (captcha, direct download blocked). Never holds back other rows. */
    FILE_LOCKED(retryable = true, suggestsEngineUpdate = false),
    /** A file-host item that is not video, audio or a supported archive. */
    UNSUPPORTED_FILE(retryable = false, suggestsEngineUpdate = false),
    /** A file list without any supported file. Never stored on a queue row. */
    NO_MEDIA_IN_LIST(retryable = false, suggestsEngineUpdate = false),
}

/**
 * Failure carrying a user-facing [code]. Thrown by the engine and repositories and caught by
 * ViewModels / the download queue. [detail] is a shortened technical log for ErrorLogStore and
 * must never be shown in the UI.
 */
class FdvException(
    val code: ErrorCode,
    val detail: String? = null,
    cause: Throwable? = null,
) : Exception(detail ?: code.name, cause)
