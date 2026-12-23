package com.fdv.videodownloader.core.engine.dto

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaFormat
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Subset of `yt-dlp -J` output. Every field is optional: extractors differ a lot.
 * Numbers that yt-dlp may print as floats (duration, sizes, bitrates) are Double.
 */
@Serializable
data class YtDlpInfoJson(
    @SerialName("_type") val type: String? = null,
    @SerialName("id") val id: String? = null,
    @SerialName("extractor_key") val extractorKey: String? = null,
    @SerialName("webpage_url") val webpageUrl: String? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("uploader") val uploader: String? = null,
    @SerialName("channel") val channel: String? = null,
    @SerialName("thumbnail") val thumbnail: String? = null,
    @SerialName("duration") val duration: Double? = null,
    @SerialName("live_status") val liveStatus: String? = null,
    @SerialName("is_live") val isLive: Boolean? = null,
    @SerialName("formats") val formats: List<YtDlpFormatJson>? = null,
    // Single-format extractors may put the format fields at the top level instead of `formats`.
    @SerialName("format_id") val formatId: String? = null,
    @SerialName("ext") val ext: String? = null,
    @SerialName("vcodec") val vcodec: String? = null,
    @SerialName("acodec") val acodec: String? = null,
    @SerialName("width") val width: Int? = null,
    @SerialName("height") val height: Int? = null,
    @SerialName("tbr") val tbr: Double? = null,
    @SerialName("filesize") val filesize: Double? = null,
    @SerialName("filesize_approx") val filesizeApprox: Double? = null,
)

@Serializable
data class YtDlpFormatJson(
    @SerialName("format_id") val formatId: String? = null,
    @SerialName("ext") val ext: String? = null,
    @SerialName("vcodec") val vcodec: String? = null,
    @SerialName("acodec") val acodec: String? = null,
    @SerialName("width") val width: Int? = null,
    @SerialName("height") val height: Int? = null,
    @SerialName("fps") val fps: Double? = null,
    @SerialName("tbr") val tbr: Double? = null,
    @SerialName("abr") val abr: Double? = null,
    @SerialName("filesize") val filesize: Double? = null,
    @SerialName("filesize_approx") val filesizeApprox: Double? = null,
    @SerialName("protocol") val protocol: String? = null,
    @SerialName("format_note") val formatNote: String? = null,
)

object YtDlpInfoParser {

    internal val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        explicitNulls = false
    }

    /** @throws FdvException UNKNOWN when the output is not valid JSON. */
    fun parse(output: String): YtDlpInfoJson = try {
        json.decodeFromString(YtDlpInfoJson.serializer(), jsonDocument(output))
    } catch (e: Exception) {
        throw FdvException(ErrorCode.UNKNOWN, "Unable to parse yt-dlp JSON: ${e.message}", e)
    }

    /**
     * yt-dlp prints one JSON document (normally on a single line) but stray lines may come before it.
     * Start at the first line that opens an object and keep everything after it: taking only the *last*
     * line starting with `{` would pick a nested object when the document is pretty-printed.
     */
    private fun jsonDocument(output: String): String {
        val lines = output.lines()
        val start = lines.indexOfFirst { it.trimStart().startsWith("{") }
        return if (start < 0) output else lines.subList(start, lines.size).joinToString("\n")
    }
}

/**
 * Converts the DTO to the domain model.
 * @throws FdvException PLAYLIST_NOT_SUPPORTED for playlists / multi-item posts, LIVE_NOT_SUPPORTED for
 *   live or upcoming streams.
 */
fun YtDlpInfoJson.toMediaInfo(requestedUrl: String): MediaInfo {
    if (type == "playlist" || type == "multi_video") {
        throw FdvException(ErrorCode.PLAYLIST_NOT_SUPPORTED, "_type=$type")
    }
    if (isLive == true || liveStatus == "is_live" || liveStatus == "is_upcoming") {
        throw FdvException(ErrorCode.LIVE_NOT_SUPPORTED, "live_status=$liveStatus")
    }
    val mediaId = id ?: throw FdvException(ErrorCode.UNKNOWN, "yt-dlp JSON has no id")
    val formatList = formats?.takeIf { it.isNotEmpty() }
        ?: listOf(
            YtDlpFormatJson(
                formatId = formatId ?: "default",
                ext = ext,
                vcodec = vcodec,
                acodec = acodec,
                width = width,
                height = height,
                tbr = tbr,
                filesize = filesize,
                filesizeApprox = filesizeApprox,
            ),
        )
    return MediaInfo(
        id = mediaId,
        extractorKey = extractorKey ?: "Generic",
        webpageUrl = webpageUrl ?: requestedUrl,
        platform = platformForExtractor(extractorKey),
        title = title?.takeIf { it.isNotBlank() } ?: mediaId,
        uploader = (uploader ?: channel)?.takeIf { it.isNotBlank() },
        thumbnailUrl = thumbnail?.takeIf { it.isNotBlank() },
        durationSeconds = duration?.takeIf { it > 0 }?.let { Math.round(it) },
        formats = formatList.mapNotNull { it.toMediaFormat() },
    )
}

/**
 * - `vcodec`/`acodec` "none" -> null (no such stream). Missing codec info with a known size means
 *   "unknown codec": kept as "unknown" so the format still counts as having video / audio.
 * - [MediaFormat.height] is the **short side** (yt-dlp's `res`), so a vertical 1080x1920 clip is "1080p",
 *   matching `-S res:H` in YtDlpArgs.
 * - Storyboards (mhtml / images) are dropped.
 */
internal fun YtDlpFormatJson.toMediaFormat(): MediaFormat? {
    val id = formatId ?: return null
    if (ext == "mhtml" || formatNote?.contains("storyboard", ignoreCase = true) == true) return null
    val hasDimensions = height != null || width != null
    val video = when {
        vcodec == "none" -> null
        vcodec != null -> vcodec
        hasDimensions -> "unknown"
        else -> null
    }
    val audio = when {
        acodec == "none" -> null
        acodec != null -> acodec
        // Unknown codecs on both sides usually means a progressive (muxed) stream.
        vcodec == null && hasDimensions -> "unknown"
        // Audio-only format without codec info (e.g. some HLS audio renditions).
        vcodec == "none" -> "unknown"
        else -> null
    }
    if (video == null && audio == null) return null
    val shortSide = listOfNotNull(width, height).filter { it > 0 }.minOrNull()
    return MediaFormat(
        formatId = id,
        ext = ext ?: "",
        height = if (video != null) shortSide else null,
        videoCodec = video,
        audioCodec = audio,
        fileSizeBytes = (filesize ?: filesizeApprox)?.takeIf { it > 0 }?.toLong(),
        bitrateKbps = tbr ?: abr,
    )
}

/** Platform from yt-dlp's extractor key ("Youtube", "TikTok", "VMTiktok", "Twitter", "Instagram", "Facebook", "FacebookReel"…). */
internal fun platformForExtractor(extractorKey: String?): Platform {
    val key = extractorKey?.lowercase() ?: return Platform.OTHER
    return when {
        key.startsWith("youtube") -> Platform.YOUTUBE
        key.contains("tiktok") -> Platform.TIKTOK
        key.startsWith("twitter") -> Platform.X
        key.startsWith("instagram") -> Platform.INSTAGRAM
        key.startsWith("facebook") -> Platform.FACEBOOK
        else -> Platform.OTHER
    }
}
