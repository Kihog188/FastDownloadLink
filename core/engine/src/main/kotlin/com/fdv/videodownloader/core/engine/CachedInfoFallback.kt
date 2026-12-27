package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import java.io.File

/**
 * Runs a download from saved extraction info and, when that info may be the reason for a failure, once more
 * from the URL. Knows nothing about the native engine, so the rules are unit-tested.
 */
internal object CachedInfoFallback {

    enum class Action {
        /** Unrelated to the saved info: report the error and keep the entry. */
        SURFACE,

        /** Report the error, but let a later retry by the user extract again. */
        DISCARD_AND_SURFACE,

        DISCARD_AND_RETRY,
    }

    /**
     * @param cachedInfo saved info file, or null to run from the URL straight away.
     * @param isCancelled the download was cancelled; the failure is only a consequence of it.
     * @param discard removes the saved info.
     * @param attempt runs from the given file, or from the URL when null.
     */
    inline fun <T> run(
        cachedInfo: File?,
        isCancelled: () -> Boolean,
        discard: (FdvException) -> Unit,
        attempt: (File?) -> T,
    ): T {
        if (cachedInfo != null) {
            try {
                return attempt(cachedInfo)
            } catch (e: FdvException) {
                if (isCancelled()) throw e
                val action = actionFor(e)
                if (action != Action.SURFACE) discard(e)
                if (action != Action.DISCARD_AND_RETRY) throw e
            }
        }
        return attempt(null)
    }

    /**
     * Retrying is the default because stale info fails in many ways: 403 / 404 / 410, a missing format, unreadable
     * JSON (a Python traceback), ffmpeg rejecting an expired stream. The exceptions:
     * - no space left: a new extraction cannot help.
     * - no connection / timeout without an HTTP status: yt-dlp has already retried, and a second run would only
     *   delay the error. The entry is still dropped in case it points at a dead media server.
     */
    fun actionFor(error: FdvException): Action = when (error.code) {
        ErrorCode.NO_SPACE -> Action.SURFACE
        ErrorCode.NETWORK, ErrorCode.TIMEOUT ->
            if (error.detail?.contains("HTTP Error", ignoreCase = true) == true) {
                Action.DISCARD_AND_RETRY
            } else {
                Action.DISCARD_AND_SURFACE
            }
        else -> Action.DISCARD_AND_RETRY
    }
}
