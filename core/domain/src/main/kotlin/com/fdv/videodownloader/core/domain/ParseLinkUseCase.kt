package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.Platform
import java.net.URI
import java.util.Locale
import javax.inject.Inject

sealed interface LinkParseResult {
    /**
     * @param sourceUrl first URL found in the text (scheme added if it was missing); shown in the field and
     *   stored for "Copy link".
     * @param normalizedUrl [sourceUrl] without tracking parameters and fragment; passed to the engine.
     *   Pixeldrain: https://pixeldrain.com/u/<id> or https://pixeldrain.com/l/<id>.
     * @param platform text label only. OTHER still goes to the engine.
     * @param target where to fetch metadata; Engine(normalizedUrl) for every non-Pixeldrain link.
     */
    data class Valid(
        val sourceUrl: String,
        val normalizedUrl: String,
        val platform: Platform,
        val target: LinkTarget = LinkTarget.Engine(normalizedUrl),
    ) : LinkParseResult

    /** Share / Paste text without any URL. */
    data object NoUrlFound : LinkParseResult

    /** Typed text that is not a URL. */
    data object Invalid : LinkParseResult

    /** Pure playlist link. [sourceUrl] lets the field show what was received. */
    data class PlaylistNotSupported(val sourceUrl: String) : LinkParseResult

    /**
     * Recognised host, unsupported page (pixeldrain.com/d/…, the home page…). Shown as UNSUPPORTED_URL in the
     * result area; never sent to the engine.
     */
    data class Unsupported(val sourceUrl: String, val platform: Platform) : LinkParseResult
}

/**
 * Extracts and normalises the first supported URL of a text. Pure Kotlin (java.net.URI), no
 * network and no engine call.
 */
class ParseLinkUseCase @Inject constructor() {

    operator fun invoke(text: String, fromShare: Boolean): LinkParseResult {
        val noUrl = if (fromShare) LinkParseResult.NoUrlFound else LinkParseResult.Invalid
        val candidate = candidates(text).firstNotNullOfOrNull { parseCandidate(it) } ?: return noUrl
        val (uri, source) = candidate
        val host = uri.host.lowercase(Locale.ROOT).removePrefix("www.")
        val platform = platformForHost(host)
        if (platform == Platform.YOUTUBE && isPurePlaylist(uri)) {
            return LinkParseResult.PlaylistNotSupported(source)
        }
        if (platform == Platform.PIXELDRAIN) return parsePixeldrain(uri, source)
        return LinkParseResult.Valid(
            sourceUrl = source,
            normalizedUrl = normalize(uri, platform),
            platform = platform,
        )
    }

    /**
     * URLs with a scheme plus scheme-less links of the 5 main hosts, in text order. URL characters are limited to
     * printable ASCII so text glued to a link ("…/abc/，xem") is not swallowed.
     */
    private fun candidates(text: String): List<String> {
        val found = mutableListOf<Pair<Int, String>>()
        SCHEME_URL.findAll(text).forEach { found += it.range.first to it.value }
        BARE_HOST_URL.findAll(text).forEach { match ->
            // Skip bare matches that are part of a URL already found with a scheme.
            val inside = found.any { (start, value) -> match.range.first in start until start + value.length }
            if (!inside) found += match.range.first to "https://${match.value}"
        }
        return found.sortedBy { it.first }.map { trimTrailing(it.second) }
    }

    private fun trimTrailing(url: String): String {
        var end = url.length
        while (end > 0) {
            val c = url[end - 1]
            val strip = c in TRAILING_PUNCTUATION || (c == ')' && !url.substring(0, end).contains('('))
            if (!strip) break
            end--
        }
        return url.substring(0, end)
    }

    private fun parseCandidate(url: String): Pair<URI, String>? {
        val uri = try {
            URI(url)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host
        if (scheme != "http" && scheme != "https") return null
        if (host.isNullOrBlank() || !host.contains('.') || host.startsWith('.') || host.endsWith('.')) return null
        return uri to url
    }

    /**
     * `/u/<id>`, `/api/file/<id>[/info]` -> file; `/l/<id>` -> list. Query and fragment are dropped. A known
     * prefix without a valid id is Invalid; any other path is Unsupported.
     */
    private fun parsePixeldrain(uri: URI, source: String): LinkParseResult {
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        fun file(id: String?) = pixeldrainResult(source, id, isList = false)
        return when {
            segments.firstOrNull() == "u" && segments.size <= 2 -> file(segments.getOrNull(1))
            segments.firstOrNull() == "l" && segments.size <= 2 -> pixeldrainResult(source, segments.getOrNull(1), isList = true)
            segments.size >= 2 && segments[0] == "api" && segments[1] == "file" -> when {
                segments.size <= 3 -> file(segments.getOrNull(2))
                segments.size == 4 && segments[3] == "info" -> file(segments[2])
                else -> LinkParseResult.Unsupported(source, Platform.PIXELDRAIN)
            }
            else -> LinkParseResult.Unsupported(source, Platform.PIXELDRAIN)
        }
    }

    private fun pixeldrainResult(source: String, id: String?, isList: Boolean): LinkParseResult {
        if (id == null || !PIXELDRAIN_ID.matches(id)) return LinkParseResult.Invalid
        return if (isList) {
            LinkParseResult.Valid(source, "$PIXELDRAIN_BASE/l/$id", Platform.PIXELDRAIN, LinkTarget.PixeldrainList(id))
        } else {
            LinkParseResult.Valid(source, "$PIXELDRAIN_BASE/u/$id", Platform.PIXELDRAIN, LinkTarget.PixeldrainFile(id))
        }
    }

    private fun isPurePlaylist(uri: URI): Boolean {
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val params = queryNames(uri.rawQuery)
        return path.equals("/playlist", ignoreCase = true) && "list" in params && "v" !in params
    }

    private fun normalize(uri: URI, platform: Platform): String {
        val kept = uri.rawQuery
            ?.split('&')
            ?.filter { it.isNotEmpty() && !isTracking(it.substringBefore('='), platform) }
            .orEmpty()
        return buildString {
            append(uri.scheme.lowercase(Locale.ROOT)).append("://").append(uri.rawAuthority)
            append(uri.rawPath.orEmpty())
            if (kept.isNotEmpty()) append('?').append(kept.joinToString("&"))
        }
    }

    private fun isTracking(rawName: String, platform: Platform): Boolean {
        val name = rawName.lowercase(Locale.ROOT)
        if (name in TRACKING_PARAMS || name.startsWith("utm_")) return true
        // Twitter/X share links add ?s=20&t=<token>; on YouTube `t` is the start time and must stay.
        return platform == Platform.X && name in X_TRACKING_PARAMS
    }

    private fun queryNames(rawQuery: String?): Set<String> =
        rawQuery?.split('&')?.map { it.substringBefore('=').lowercase(Locale.ROOT) }?.toSet().orEmpty()

    companion object {
        private val SCHEME_URL = Regex("""https?://[^\s<>"'`{}|\\^\[\]\P{ASCII}]+""", RegexOption.IGNORE_CASE)

        private val BARE_HOST_URL = Regex(
            """(?<![\w.@/-])(?:(?:www|m|mobile|music|vm|vt|web)\.)?""" +
                """(?:youtube\.com|youtu\.be|tiktok\.com|twitter\.com|x\.com|instagram\.com|facebook\.com|fb\.watch|pixeldrain\.com)""" +
                """/[^\s<>"'`{}|\\^\[\]\P{ASCII}]*""",
            RegexOption.IGNORE_CASE,
        )

        private val TRAILING_PUNCTUATION = setOf(
            '.', ',', ';', ':', '!', '?', ']', '}', '>', '\'', '"', '…', '»', '”', '’',
            '。', '，', '！', '？', '）', '】', '」', '』',
        )

        private val TRACKING_PARAMS = setOf(
            "si", "feature", "igsh", "igshid", "fbclid", "mibextid", "_t", "_r",
        )
        private val X_TRACKING_PARAMS = setOf("s", "t", "ref_src")

        private val HOSTS: List<Pair<String, Platform>> = listOf(
            "youtube.com" to Platform.YOUTUBE,
            "youtu.be" to Platform.YOUTUBE,
            "tiktok.com" to Platform.TIKTOK,
            "twitter.com" to Platform.X,
            "x.com" to Platform.X,
            "instagram.com" to Platform.INSTAGRAM,
            "facebook.com" to Platform.FACEBOOK,
            "fb.watch" to Platform.FACEBOOK,
        )

        private const val PIXELDRAIN_HOST = "pixeldrain.com"
        private const val PIXELDRAIN_BASE = "https://pixeldrain.com"
        private val PIXELDRAIN_ID = Regex("[A-Za-z0-9]+")

        /**
         * Exact host or any subdomain (m., mobile., music., vm., vt., web.…). [host] is lower-case without "www.".
         * Pixeldrain is matched on the exact host only; its other subdomains go to the engine as OTHER.
         */
        internal fun platformForHost(host: String): Platform {
            if (host == PIXELDRAIN_HOST) return Platform.PIXELDRAIN
            return HOSTS.firstOrNull { (domain, _) -> host == domain || host.endsWith(".$domain") }?.second ?: Platform.OTHER
        }
    }
}
