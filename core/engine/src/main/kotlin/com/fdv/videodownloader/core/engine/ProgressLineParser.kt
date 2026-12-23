package com.fdv.videodownloader.core.engine

/**
 * Parses yt-dlp stdout lines (run with `--newline`):
 * - `[download]  45.3% of ~ 10.00MiB at  1.23MiB/s ETA 00:05 (frag 3/20)` -> [ParsedLine.Progress]
 * - `[Merger]`, `[ExtractAudio]`, `[FixupM3u8]`, `[VideoRemuxer]`, `[ffmpeg]`… -> [ParsedLine.Processing]
 * - anything else -> [ParsedLine.Other]
 */
object ProgressLineParser {

    sealed interface ParsedLine {
        data class Progress(
            val percent: Float,
            val totalBytes: Long?,
            val bytesPerSecond: Long?,
            val etaSeconds: Long?,
        ) : ParsedLine {
            val downloadedBytes: Long? get() = totalBytes?.let { (it * (percent / 100.0)).toLong() }
        }

        data object Processing : ParsedLine
        data object Other : ParsedLine
    }

    private val processingPrefixes = listOf(
        "[Merger]",
        "[ExtractAudio]",
        "[Fixup", // FixupM3u8, FixupM4a, FixupStretched, FixupDuplicateMoov…
        "[VideoRemuxer]",
        "[VideoConvertor]",
        "[ffmpeg]",
    )

    private val percentRegex = Regex("""^\[download]\s+(\d+(?:\.\d+)?)%""")
    private val totalRegex = Regex("""\bof\s+~?\s*(\d+(?:\.\d+)?)\s*([KMGTP]?i?B)\b""")
    private val speedRegex = Regex("""\bat\s+(\d+(?:\.\d+)?)\s*([KMGTP]?i?B)/s""")
    private val etaRegex = Regex("""\bETA\s+(\d+(?::\d+){0,2})\b""")

    fun parse(rawLine: String): ParsedLine {
        val line = rawLine.trim()
        if (processingPrefixes.any { line.startsWith(it) }) return ParsedLine.Processing
        val percent = percentRegex.find(line)?.groupValues?.get(1)?.toFloatOrNull() ?: return ParsedLine.Other
        val total = totalRegex.find(line)?.let { toBytes(it.groupValues[1], it.groupValues[2]) }
        val speed = speedRegex.find(line)?.let { toBytes(it.groupValues[1], it.groupValues[2]) }
        val eta = etaRegex.find(line)?.let { parseClock(it.groupValues[1]) }
        return ParsedLine.Progress(
            percent = percent.coerceIn(0f, 100f),
            totalBytes = total,
            bytesPerSecond = speed,
            etaSeconds = eta,
        )
    }

    internal fun toBytes(number: String, unit: String): Long? {
        val value = number.toDoubleOrNull() ?: return null
        val multiplier = when (unit) {
            "B" -> 1.0
            "KiB" -> 1024.0
            "MiB" -> 1024.0 * 1024
            "GiB" -> 1024.0 * 1024 * 1024
            "TiB" -> 1024.0 * 1024 * 1024 * 1024
            "PiB" -> 1024.0 * 1024 * 1024 * 1024 * 1024
            "KB" -> 1e3
            "MB" -> 1e6
            "GB" -> 1e9
            "TB" -> 1e12
            "PB" -> 1e15
            else -> return null
        }
        return (value * multiplier).toLong()
    }

    /** "05" -> 5, "01:05" -> 65, "1:02:03" -> 3723. */
    internal fun parseClock(text: String): Long? {
        val parts = text.split(':').map { it.toLongOrNull() ?: return null }
        return parts.fold(0L) { acc, part -> acc * 60 + part }
    }
}
