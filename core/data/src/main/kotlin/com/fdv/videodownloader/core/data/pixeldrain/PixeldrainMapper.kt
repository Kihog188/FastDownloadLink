package com.fdv.videodownloader.core.data.pixeldrain

import com.fdv.videodownloader.core.model.ArchiveNames
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.MediaExtensions
import com.fdv.videodownloader.core.model.MediaFormat
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.MediaList
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.PixeldrainResponse
import com.fdv.videodownloader.core.network.ResponseTooLargeException
import com.fdv.videodownloader.core.network.dto.PixeldrainFileDto
import com.fdv.videodownloader.core.network.dto.PixeldrainListDto
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.serialization.SerializationException

/** Pure mapping from Pixeldrain API bodies to domain models. Every failure is an [FdvException] with a log detail. */
internal object PixeldrainMapper {

    /** extractor_key of Pixeldrain rows; with media_id = file id it identifies already downloaded files. */
    const val EXTRACTOR_KEY = "Pixeldrain"

    private const val FILE_PAGE = "${PixeldrainApi.BASE_URL}/u/"
    private const val FILE_CONTENT = "${PixeldrainApi.BASE_URL}/api/file/"
    private const val API_ROOT = "${PixeldrainApi.BASE_URL}/api"
    private const val TRUSTED_PREFIX = "${PixeldrainApi.BASE_URL}/"

    /** File ids end up in URLs, file names and LazyColumn keys: only plain alphanumeric ids are accepted. */
    private val VALID_ID = Regex("[A-Za-z0-9]+")

    private val MIME_EXTENSIONS = mapOf(
        "video/mp4" to "mp4",
        "video/x-matroska" to "mkv",
        "video/webm" to "webm",
        "video/quicktime" to "mov",
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/ogg" to "ogg",
        "audio/flac" to "flac",
        "audio/wav" to "wav",
    )

    fun canonicalUrl(id: String): String = FILE_PAGE + id
    fun engineUrl(id: String): String = FILE_CONTENT + id

    private fun PixeldrainFileDto.isMedia(): Boolean {
        val mime = mimeType.lowercase()
        return mime.startsWith("video/") || mime.startsWith("audio/")
    }

    private fun PixeldrainFileDto.archiveType(): String? = ArchiveNames.typeOf(name, mimeType)

    /** The name decides first: hosts often report archives as plain binary data. */
    private fun PixeldrainFileDto.isSupported(): Boolean = archiveType() != null || isMedia()

    private fun PixeldrainFileDto.isDownloadable(): Boolean = canDownload && availability.isEmpty()

    private fun PixeldrainFileDto.hasValidId(): Boolean = VALID_ID.matches(id)

    private fun PixeldrainFileDto.limitDetail(): String =
        "pixeldrain file=$id can_download=$canDownload availability=$availability message=$availabilityMessage"

    /** @throws FdvException UNSUPPORTED_FILE (not video, audio or an archive) or RATE_LIMITED (download refused). */
    fun file(dto: PixeldrainFileDto): MediaInfo {
        if (!dto.hasValidId()) throw FdvException(ErrorCode.UNKNOWN, "pixeldrain file has an invalid id")
        if (!dto.isSupported()) throw FdvException(ErrorCode.UNSUPPORTED_FILE, "pixeldrain file=${dto.id} mime=${dto.mimeType}")
        if (!dto.isDownloadable()) throw FdvException(ErrorCode.RATE_LIMITED, dto.limitDetail())
        return dto.toMediaInfo()
    }

    /**
     * Keeps downloadable video/audio files and every archive in API order. Files with an empty or malformed id are dropped and
     * a repeated id keeps only its first occurrence, so every row has a unique key.
     * Video/audio files with a non-empty `availability` (e.g. captcha required) or `can_download: false` are
     * hidden. Such archives stay, marked as not available: a set with a missing part cannot be extracted.
     * @throws FdvException NO_MEDIA_IN_LIST, RATE_LIMITED (supported files present but none downloadable), or the
     *   [failure] mapping when the body says `success: false`.
     */
    fun list(dto: PixeldrainListDto, requestedId: String): LinkContent {
        if (!dto.success) throw failure(PixeldrainResponse.Failure(200, "not_found", null), "list=$requestedId")
        val supported = dto.files.filter { it.hasValidId() && it.isSupported() }.distinctBy { it.id }
        if (supported.isEmpty()) {
            throw FdvException(ErrorCode.NO_MEDIA_IN_LIST, "pixeldrain list=$requestedId files=${dto.files.size}")
        }
        if (supported.none { it.isDownloadable() }) {
            throw FdvException(
                ErrorCode.RATE_LIMITED,
                "pixeldrain list=$requestedId " + supported.first().limitDetail(),
            )
        }
        val items = supported.filter { it.isDownloadable() || it.archiveType() != null }.map { it.toMediaInfo() }
        if (items.size == 1) return LinkContent.Single(items.single())
        val listId = dto.id.takeIf { VALID_ID.matches(it) } ?: requestedId
        return LinkContent.FileList(
            MediaList(
                id = listId,
                title = dto.title.ifBlank { listId },
                platform = Platform.PIXELDRAIN,
                items = items,
            ),
        )
    }

    /** Refusal of an info or list request. Nothing is queued yet, so a locked file counts as a limit. */
    fun failure(response: PixeldrainResponse.Failure, what: String): FdvException {
        val code = errorCodeFor(response)
        return FdvException(if (code == ErrorCode.FILE_LOCKED) ErrorCode.RATE_LIMITED else code, response.logDetail(what))
    }

    /** Transport / parsing failures of the API call. */
    fun exception(e: Exception, what: String): FdvException = when (e) {
        is FdvException -> e
        is ResponseTooLargeException -> FdvException(ErrorCode.UNKNOWN, "pixeldrain $what ${e.message}", e)
        is InterruptedIOException -> FdvException(ErrorCode.TIMEOUT, "pixeldrain $what ${e.javaClass.simpleName}: ${e.message}", e)
        is IOException -> FdvException(ErrorCode.NETWORK, "pixeldrain $what ${e.javaClass.simpleName}: ${e.message}", e)
        is SerializationException -> FdvException(ErrorCode.UNKNOWN, "pixeldrain $what bad body: ${e.message}", e)
        else -> FdvException(ErrorCode.UNKNOWN, "pixeldrain $what ${e.javaClass.simpleName}: ${e.message}", e)
    }

    private fun PixeldrainFileDto.toMediaInfo(): MediaInfo {
        val archiveType = archiveType()
        if (archiveType != null) return toArchiveInfo(archiveType)
        val nameExt = name.substringAfterLast('.', "").lowercase()
        val isMediaExt = nameExt in MediaExtensions.VIDEO || nameExt in MediaExtensions.AUDIO
        val title = (if (isMediaExt) name.dropLast(nameExt.length + 1) else name).trim().ifBlank { id }
        val ext = if (isMediaExt) nameExt else MIME_EXTENSIONS[mimeType.lowercase().substringBefore(';').trim()].orEmpty()
        val isVideo = mimeType.lowercase().startsWith("video/")
        val size = size.takeIf { it > 0 }
        return MediaInfo(
            id = id,
            extractorKey = EXTRACTOR_KEY,
            webpageUrl = canonicalUrl(id),
            platform = Platform.PIXELDRAIN,
            title = title,
            uploader = null,
            thumbnailUrl = thumbnailUrl(thumbnailHref),
            durationSeconds = null,
            formats = listOf(
                MediaFormat(
                    formatId = "original",
                    ext = ext,
                    height = null,
                    videoCodec = if (isVideo) "unknown" else null,
                    audioCodec = "unknown",
                    fileSizeBytes = size,
                    bitrateKbps = null,
                ),
            ),
            directFile = true,
            fileSizeBytes = size,
            canonicalUrl = canonicalUrl(id),
            engineUrl = engineUrl(id),
        )
    }

    /** Keeps the full name: the parts of a set are only recognized by it. */
    private fun PixeldrainFileDto.toArchiveInfo(type: String) = MediaInfo(
        id = id,
        extractorKey = EXTRACTOR_KEY,
        webpageUrl = canonicalUrl(id),
        platform = Platform.PIXELDRAIN,
        title = name.ifBlank { id },
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = null,
        formats = emptyList(),
        directFile = true,
        fileSizeBytes = size.takeIf { it > 0 },
        canonicalUrl = canonicalUrl(id),
        engineUrl = engineUrl(id),
        archiveType = type,
        available = isDownloadable(),
    )

    /**
     * `thumbnail_href` is relative to the API root ("/file/<id>/thumbnail" -> "https://pixeldrain.com/api/file/<id>/thumbnail").
     * Absolute values are kept only when they point to https://pixeldrain.com; anything else is dropped.
     */
    internal fun thumbnailUrl(href: String): String? = when {
        href.isBlank() -> null
        href.startsWith(TRUSTED_PREFIX) -> href
        href.startsWith("/") && !href.startsWith("//") -> API_ROOT + href
        else -> null
    }
}
