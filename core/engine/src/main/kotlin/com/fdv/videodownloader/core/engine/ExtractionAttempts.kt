package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaInfo

/**
 * How often, and with which options, a link is extracted. YouTube serves the same video to several kinds of
 * clients. The default ones of yt-dlp need its JavaScript solver, which can take longer than a minute on a phone,
 * so a client that does without it goes first and the default ones only follow when they may do better.
 *
 * yt-dlp skips a client name it does not know (any more) and uses its default clients instead, so the first
 * attempt then already is the default one. That is why it gets the long limit as well.
 */
internal object ExtractionAttempts {

    /** @property infoTimeoutMs limit for reading the media info; downloads have none. */
    data class Attempt(val options: List<YtDlpOption>, val infoTimeoutMs: Long)

    private const val FAST_YOUTUBE_CLIENT = "visionos"
    private const val TIMEOUT_MS = 30_000L
    private const val YOUTUBE_TIMEOUT_MS = 90_000L

    private val YOUTUBE = listOf(
        Attempt(listOf(YtDlpOption("--extractor-args", "youtube:player_client=$FAST_YOUTUBE_CLIENT")), YOUTUBE_TIMEOUT_MS),
        Attempt(emptyList(), YOUTUBE_TIMEOUT_MS),
    )
    private val OTHER = listOf(Attempt(emptyList(), TIMEOUT_MS))

    private val YOUTUBE_URL = Regex(
        """https?://(?:[^/?#@]*\.)?(?:youtube\.com|youtube-nocookie\.com|youtu\.be)(?::\d+)?(?:[/?#].*)?""",
        RegexOption.IGNORE_CASE,
    )

    /** In order, never empty. */
    fun forUrl(url: String): List<Attempt> = if (YOUTUBE_URL.matches(url)) YOUTUBE else OTHER

    /**
     * Runs [attempt] for each of [attempts] until one succeeds.
     * @param isCancelled the user stopped it; the failure is only a consequence of that.
     * @throws FdvException the error of the last attempt that ran.
     */
    inline fun <T> run(attempts: List<Attempt>, isCancelled: () -> Boolean, attempt: (Attempt) -> T): T {
        for (current in attempts.dropLast(1)) {
            try {
                return attempt(current)
            } catch (e: FdvException) {
                if (isCancelled() || !anotherClientMayHelp(e)) throw e
            }
        }
        return attempt(attempts.last())
    }

    /** An answer without anything to download counts as a failure while there is another attempt. */
    fun requireFormats(info: MediaInfo): MediaInfo {
        if (info.formats.none { it.hasVideo || it.hasAudio }) {
            throw FdvException(ErrorCode.EXTRACTOR_ERROR, "no usable formats")
        }
        return info
    }

    fun anotherClientMayHelp(error: FdvException): Boolean {
        val detail = error.detail.orEmpty()
        return when (error.code) {
            ErrorCode.EXTRACTOR_ERROR,
            ErrorCode.LOGIN_REQUIRED,
            ErrorCode.DRM_PROTECTED, // Some clients only get protected formats of a normal video.
            ErrorCode.UNKNOWN,
            -> !detail.contains(TOO_MANY_REQUESTS, ignoreCase = true)
            ErrorCode.PRIVATE_OR_REMOVED -> GONE.none { detail.contains(it, ignoreCase = true) }
            // yt-dlp has already repeated the request. Only a refusal by the server may depend on the client.
            ErrorCode.NETWORK, ErrorCode.TIMEOUT ->
                detail.contains("HTTP Error", ignoreCase = true) && !detail.contains(TOO_MANY_REQUESTS, ignoreCase = true)
            else -> false
        }
    }

    private const val TOO_MANY_REQUESTS = "HTTP Error 429"

    /** The same for every client. */
    private val GONE = listOf("Private video", "video is private", "has been removed", "has been terminated", "does not exist")
}
