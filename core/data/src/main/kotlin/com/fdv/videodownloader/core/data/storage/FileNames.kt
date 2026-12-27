package com.fdv.videodownloader.core.data.storage

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaExtensions
import java.util.Locale

/** Pure helpers for file naming and MIME types. */
object FileNames {

    const val MAX_BASE_LENGTH = 120

    /**
     * File systems limit one name to 255 bytes of UTF-8, not characters: a CJK / Thai character takes 3 bytes,
     * an emoji 4. The base name (title + " [quality]") stays within 200 bytes, which leaves room for
     * " (n)" from [unique] and the extension.
     */
    const val MAX_BASE_BYTES = 200

    /** Hard limit of ext4 / f2fs / FUSE for a single name. */
    const val MAX_NAME_BYTES = 255

    private val illegal = Regex("""[/\\:*?"<>|\p{Cntrl}]""")

    /** Invisible format characters (bidi overrides such as U+202E, zero-width marks) are removed. */
    private val formatChars = Regex("""\p{Cf}""")
    private val spaces = Regex("""\s+""")

    fun qualityLabel(choice: FormatChoice): String = when (choice) {
        is FormatChoice.Video -> "${choice.height}p"
        is FormatChoice.Audio -> when (choice.container) {
            AudioContainer.M4A -> "M4A"
            AudioContainer.MP3 -> "MP3"
        }
        // Log only: Original file names carry no suffix.
        FormatChoice.Original -> "Original"
    }

    /**
     * Without extension, at most [MAX_BASE_LENGTH] code points and [MAX_BASE_BYTES] UTF-8 bytes. Never splits a
     * surrogate pair.
     * - Video / Audio: `<sanitized title> [<quality>]`; [ext] is ignored.
     * - Original: `<sanitized title>`, no suffix; a trailing `.<ext>` (any case) is dropped so the extension
     *   is not repeated.
     */
    fun baseName(title: String, choice: FormatChoice, ext: String = ""): String {
        val suffix = if (choice == FormatChoice.Original) "" else " [${qualityLabel(choice)}]"
        var cleaned = title
            .replace(spaces, " ") // newlines / tabs become plain spaces first
            .replace(illegal, "_")
            .replace(formatChars, "")
            .trim()
        if (choice == FormatChoice.Original && ext.isNotBlank() && cleaned.endsWith(".$ext", ignoreCase = true)) {
            cleaned = cleaned.dropLast(ext.length + 1).trimEnd()
        }
        cleaned = cleaned.trimStart('.').ifBlank { "video" }
        val title = truncate(cleaned, MAX_BASE_LENGTH - suffix.length, MAX_BASE_BYTES - utf8Length(suffix))
        return title.trimEnd().ifEmpty { "video" } + suffix
    }

    /** Audio goes to Music, video to Movies. Original follows the extension of the downloaded file. */
    fun isAudioOutput(choice: FormatChoice, ext: String): Boolean = when (choice) {
        is FormatChoice.Audio -> true
        is FormatChoice.Video -> false
        FormatChoice.Original -> ext.lowercase(Locale.ROOT) in MediaExtensions.AUDIO
    }

    /**
     * Extension used for the saved file. yt-dlp's placeholders for a container it could not identify
     * (`unknown_video`, `unknown_audio`) become the most common container of that kind, so the file still opens.
     */
    fun savedExtension(ext: String): String = when (val lower = ext.lowercase(Locale.ROOT)) {
        "unknown_video" -> "mp4"
        "unknown_audio" -> "mp3"
        else -> lower
    }

    /** Adds " (1)", " (2)"… until [exists] returns false. */
    fun unique(base: String, ext: String, exists: (String) -> Boolean): String {
        val dotExt = if (ext.isBlank()) "" else ".$ext"
        var candidate = "$base$dotExt"
        var n = 1
        while (exists(candidate)) {
            candidate = "$base ($n)$dotExt"
            n++
        }
        return candidate
    }

    fun mimeType(ext: String, isAudio: Boolean): String = when (ext.lowercase(Locale.ROOT)) {
        "mp4" -> if (isAudio) "audio/mp4" else "video/mp4"
        "m4v" -> "video/mp4"
        "avi" -> "video/x-msvideo"
        "flv" -> "video/x-flv"
        "ts" -> "video/mp2t"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "webm" -> if (isAudio) "audio/webm" else "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "opus", "ogg" -> "audio/ogg"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        else -> if (isAudio) "audio/*" else "video/*"
    }

    /** For opening and sharing an archive of [type] ("ZIP", "RAR"...). [systemType] maps an extension or returns null. */
    fun archiveMimeType(type: String, systemType: (String) -> String?): String {
        val ext = type.lowercase(Locale.ROOT)
        return systemType(ext) ?: when (ext) {
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "bz2" -> "application/x-bzip2"
            "xz" -> "application/x-xz"
            "zst" -> "application/zstd"
            else -> BINARY_MIME
        }
    }

    /** Folders tried for a file whose name must not change, relative to the first one: "", "1", "2"… */
    val numberedFolders: List<String> = listOf("") + (1..99).map { it.toString() }

    /** Whether the system stored [requested] as "<name> (n)<ext>" because the name was taken. */
    fun isNumberedCopy(requested: String, actual: String): Boolean =
        actual != requested && COPY_NUMBER.findAll(actual).any { actual.removeRange(it.range) == requested }

    /**
     * Moves an entry that is stored as [actual] until it is called [name]: first in its own folder when the name
     * was only changed, then through every later folder of [numberedFolders] while the name is taken.
     * @param rename asks for [name] in a folder and returns the resulting name, null when that failed.
     * @return the final name.
     */
    fun restoreName(name: String, actual: String, folderIndex: Int, rename: (folder: String) -> String?): String {
        if (actual == name) return actual
        var current = actual
        val first = if (isNumberedCopy(name, actual)) folderIndex + 1 else folderIndex
        for (folder in numberedFolders.drop(first)) {
            current = rename(folder) ?: current
            if (!isNumberedCopy(name, current)) break
        }
        return current
    }

    private val COPY_NUMBER = Regex(""" \(\d+\)""")

    const val BINARY_MIME = "application/octet-stream"

    fun utf8Length(text: String): Int {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            bytes += utf8Length(cp)
            i += Character.charCount(cp)
        }
        return bytes
    }

    /** A lone surrogate is written as U+FFFD (3 bytes). */
    private fun utf8Length(codePoint: Int): Int = when {
        codePoint < 0x80 -> 1
        codePoint < 0x800 -> 2
        codePoint < 0x10000 -> 3
        else -> 4
    }

    /** Longest prefix within [maxCodePoints] and [maxBytes], cut on code point boundaries. */
    private fun truncate(text: String, maxCodePoints: Int, maxBytes: Int): String {
        var i = 0
        var count = 0
        var bytes = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val size = utf8Length(cp)
            if (count + 1 > maxCodePoints || bytes + size > maxBytes) break
            count++
            bytes += size
            i += Character.charCount(cp)
        }
        return text.substring(0, i)
    }
}
