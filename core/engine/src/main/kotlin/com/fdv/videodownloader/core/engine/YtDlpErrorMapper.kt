package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.common.redactUrls
import com.fdv.videodownloader.core.model.ErrorCode

/**
 * Maps yt-dlp stderr / exception messages to user-facing [ErrorCode]s.
 * Ordered, case-insensitive "contains" rules: the first
 * matching rule wins.
 *
 * When the text contains `ERROR:` lines, only those lines are matched, so that unrelated WARNING lines
 * (which may mention cookies, live streams, etc.) cannot change the result.
 */
object YtDlpErrorMapper {

    private val rules: List<Pair<ErrorCode, List<String>>> = listOf(
        ErrorCode.NO_SPACE to listOf("No space left on device", "Errno 28"),
        ErrorCode.UNSUPPORTED_URL to listOf("Unsupported URL"),
        ErrorCode.DRM_PROTECTED to listOf("DRM"),
        ErrorCode.LIVE_NOT_SUPPORTED to listOf(
            "is live",
            "live event",
            "Premieres in",
            "This live event will begin",
            "is_upcoming",
        ),
        ErrorCode.LOGIN_REQUIRED to listOf(
            "Sign in to confirm",
            "confirm you're not a bot",
            "confirm you’re not a bot",
            "login required",
            "log in",
            "requires authentication",
            "rate-limit reached or login required",
            "--cookies",
            "age-restricted",
            "inappropriate for some users",
            "You need to log in",
        ),
        ErrorCode.PRIVATE_OR_REMOVED to listOf(
            "Private video",
            "This video is private",
            "Video unavailable",
            "has been removed",
            "does not exist",
            "account has been terminated",
            "This post is unavailable",
            "HTTP Error 404",
            "HTTP Error 410",
        ),
        ErrorCode.GEO_BLOCKED to listOf(
            "not available in your country",
            "geo restrict",
            "blocked it in your country",
            "not made this video available in your country",
        ),
        ErrorCode.TIMEOUT to listOf("timed out", "Read timed out", "TimeoutError"),
        ErrorCode.NETWORK to listOf(
            "Unable to download webpage",
            "Failed to resolve",
            "Name or service not known",
            "Temporary failure in name resolution",
            "Network is unreachable",
            "Connection refused",
            "Connection reset",
            "Remote end closed connection",
            "getaddrinfo failed",
            "SSLError",
            "HTTP Error 5",
        ),
        ErrorCode.POSTPROCESS_ERROR to listOf(
            "Postprocessing",
            "ffmpeg exited with code",
            "Conversion failed",
            "Error opening output",
            "Invalid data found when processing input",
        ),
        ErrorCode.EXTRACTOR_ERROR to listOf(
            "Unable to extract",
            "Unable to parse",
            "nsig extraction failed",
            "Signature extraction failed",
            "Requested format is not available",
            "Got error: KeyError",
            "please report this issue",
            "ExtractorError",
            "No video formats found",
            "JavaScript runtime",
        ),
    )

    /** Checked before [rules] when the source signals download limits through HTTP status / HTML bodies. */
    private val rateLimitPatterns = listOf(
        "HTTP Error 429",
        "Too Many Requests",
        "HTTP Error 403",
        "Unsupported URL",
    )

    /**
     * @param rateLimitSignals the source answers limited downloads with 403/429 or a non-media page, so those
     *   map to [ErrorCode.RATE_LIMITED]. When false the mapping ignores rate limiting entirely.
     */
    fun map(message: String?, rateLimitSignals: Boolean = false): ErrorCode {
        if (message.isNullOrBlank()) return ErrorCode.UNKNOWN
        val haystack = errorLines(message)
        if (rateLimitSignals && rateLimitPatterns.any { haystack.contains(it, ignoreCase = true) }) {
            return ErrorCode.RATE_LIMITED
        }
        for ((code, patterns) in rules) {
            if (patterns.any { haystack.contains(it, ignoreCase = true) }) return code
        }
        return ErrorCode.UNKNOWN
    }

    private fun errorLines(message: String): String {
        val lines = message.lineSequence().filter { it.trimStart().startsWith("ERROR:") }.toList()
        return if (lines.isEmpty()) message else lines.joinToString("\n")
    }

    /** Shortens a raw engine log for Room / ErrorLogStore. URLs keep only their host. Keeps the
     *  tail, where yt-dlp prints the ERROR line. */
    fun shorten(message: String?, maxChars: Int = 2_048): String? {
        if (message == null) return null
        val trimmed = redactUrls(message).trim()
        return if (trimmed.length <= maxChars) trimmed else "…" + trimmed.takeLast(maxChars - 1)
    }
}
