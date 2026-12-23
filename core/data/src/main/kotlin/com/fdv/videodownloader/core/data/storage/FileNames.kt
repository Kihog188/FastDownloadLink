package com.fdv.videodownloader.core.data.storage

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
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
    private val spaces = Regex("""\s+""")

    fun qualityLabel(choice: FormatChoice): String = when (choice) {
        is FormatChoice.Video -> "${choice.height}p"
        is FormatChoice.Audio -> when (choice.container) {
            AudioContainer.M4A -> "M4A"
            AudioContainer.MP3 -> "MP3"
        }
    }

    /**
     * `<sanitized title> [<quality>]` without extension, at most [MAX_BASE_LENGTH] code points and
     * [MAX_BASE_BYTES] UTF-8 bytes. Never splits a surrogate pair.
     */
    fun baseName(title: String, choice: FormatChoice): String {
        val suffix = " [${qualityLabel(choice)}]"
        val cleaned = title
            .replace(spaces, " ") // newlines / tabs become plain spaces first
            .replace(illegal, "_")
            .trim()
            .trimStart('.')
            .ifBlank { "video" }
        val title = truncate(cleaned, MAX_BASE_LENGTH - suffix.length, MAX_BASE_BYTES - utf8Length(suffix))
        return title.trimEnd().ifEmpty { "video" } + suffix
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
