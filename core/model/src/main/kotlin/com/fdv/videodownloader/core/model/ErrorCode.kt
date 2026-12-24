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
    NO_SPACE(retryable = false, suggestsEngineUpdate = false),
    STORAGE_PERMISSION_DENIED(retryable = false, suggestsEngineUpdate = false),
    POSTPROCESS_ERROR(retryable = true, suggestsEngineUpdate = false),
    UNKNOWN(retryable = true, suggestsEngineUpdate = true),
    /** The source refuses downloads for now (HTTP 429/403, captcha page, availability flag). */
    RATE_LIMITED(retryable = true, suggestsEngineUpdate = false),
    /** A file-host item that is neither video nor audio. */
    UNSUPPORTED_FILE(retryable = false, suggestsEngineUpdate = false),
    /** A file list without any video/audio file. Never stored on a queue row. */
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
