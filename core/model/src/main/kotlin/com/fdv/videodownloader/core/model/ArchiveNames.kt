package com.fdv.videodownloader.core.model

import java.util.Locale

/**
 * Recognizes archives and parts of multi-part archives by file name. Parts only extract together when their
 * names stay as published, so a name is changed only where the file system requires it.
 */
object ArchiveNames {

    /** Hard limit of Android file systems for a single name, in UTF-8 bytes. */
    const val MAX_NAME_BYTES = 255

    /** Group 1: archive extension. Group 2: letter of an old-style volume (`.r00`-`.r99`, `.z01`-`.z99`). */
    private val archiveSuffix = Regex(
        """(?:\.part\d{1,5}|\.tar)?\.(?:(zip|rar|7z|tar|gz|tgz|bz2|xz|zst)(?:\.\d{3})?|(r(?=\d\d)|z(?!00))\d{2})\z""",
        RegexOption.IGNORE_CASE,
    )

    /** Part number of a set whose extension is not an archive one; such files are recognized by MIME type. */
    private val partNumber = Regex("""\.\d{3}\z""")

    private val illegal = Regex("""[/\\:*?"<>|\x00-\x1F\x7F]""")

    private val mimeTypes = mapOf(
        "application/zip" to "ZIP",
        "application/x-zip" to "ZIP",
        "application/x-zip-compressed" to "ZIP",
        "application/vnd.rar" to "RAR",
        "application/rar" to "RAR",
        "application/x-rar" to "RAR",
        "application/x-rar-compressed" to "RAR",
        "application/x-7z-compressed" to "7Z",
        "application/x-tar" to "TAR",
        "application/gzip" to "GZ",
        "application/x-gzip" to "GZ",
        "application/x-compressed-tar" to "TGZ",
        "application/x-bzip2" to "BZ2",
        "application/x-xz" to "XZ",
        "application/zstd" to "ZST",
        "application/x-zstd" to "ZST",
    )

    /**
     * "ZIP", "RAR", "7Z"... or null when it is not a supported archive. A part has the type of its set:
     * `.part1.rar` and `.r00` are RAR, `.z01` and `.zip.002` are ZIP.
     *
     * The name decides. [mimeType] only counts when the name has no extension; digits after the last dot
     * ("Version 1.2") are not an extension.
     */
    fun typeOf(name: String, mimeType: String): String? {
        archiveSuffix.find(name)?.let { match ->
            val extension = match.groups[1]?.value
            if (extension != null) return extension.uppercase(Locale.ROOT)
            return if (match.groups[2]?.value.equals("r", ignoreCase = true)) "RAR" else "ZIP"
        }
        val hasExtension = !name.substringAfterLast('.', "").all { it in '0'..'9' }
        if (hasExtension) return null
        return mimeTypes[mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)]
    }

    /**
     * Separates the suffix that identifies the type and the part: "x.tar.gz" -> ("x", ".tar.gz"),
     * "x.part1.rar" -> ("x", ".part1.rar"), "x.7z.001" -> ("x", ".7z.001"). The suffix is empty when there is none.
     */
    fun split(name: String): Pair<String, String> {
        val start = (archiveSuffix.find(name) ?: partNumber.find(name))?.range?.first ?: name.length
        return name.substring(0, start) to name.substring(start)
    }

    /**
     * Name of the saved file: exactly [name], except that illegal characters become '_' and a name over
     * [MAX_NAME_BYTES] is cut in front of the suffix given by [split].
     */
    fun storageName(name: String): String {
        val legal = name.replace(illegal, "_")
        // "", "." and ".." do not name a file.
        if (legal.all { it == '.' }) return "_".repeat(legal.length.coerceIn(1, MAX_NAME_BYTES))
        val (base, suffix) = split(legal)
        return truncate(base, MAX_NAME_BYTES - suffix.length) + suffix // The suffix is always ASCII.
    }

    /** Longest prefix within [maxBytes] of UTF-8. Never splits a surrogate pair. */
    private fun truncate(text: String, maxBytes: Int): String {
        var end = 0
        var bytes = 0
        while (end < text.length) {
            val codePoint = text.codePointAt(end)
            bytes += when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            if (bytes > maxBytes) break
            end += Character.charCount(codePoint)
        }
        return text.substring(0, end)
    }
}
