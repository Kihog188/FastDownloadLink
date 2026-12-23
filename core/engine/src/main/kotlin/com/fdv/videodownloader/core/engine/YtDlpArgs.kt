package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice

/** One yt-dlp command-line option, with an optional argument. */
data class YtDlpOption(val name: String, val value: String? = null)

/**
 * Builds yt-dlp options. Pure Kotlin so the produced lists are unit-tested.
 *
 * Not added here on purpose, because youtubedl-android 0.18.1 `execute()` always appends them itself
 * (checked in YoutubeDL.kt source): `--no-cache-dir`, `--ffmpeg-location <libffmpeg.so>`,
 * `--js-runtimes quickjs:<libqjs.so>`.
 */
object YtDlpArgs {

    const val OUTPUT_TEMPLATE = "%(id)s.%(ext)s"

    fun infoOptions(): List<YtDlpOption> = listOf(
        YtDlpOption("-J"),
        YtDlpOption("--no-playlist"),
        YtDlpOption("--flat-playlist"),
        YtDlpOption("--no-warnings"),
        YtDlpOption("--socket-timeout", "15"),
    )

    fun downloadOptions(choice: FormatChoice, outputDir: String): List<YtDlpOption> =
        commonDownloadOptions(outputDir) + formatOptions(choice)

    private fun commonDownloadOptions(outputDir: String): List<YtDlpOption> = listOf(
        YtDlpOption("--no-playlist"),
        YtDlpOption("--no-mtime"),
        YtDlpOption("--newline"),
        YtDlpOption("--no-warnings"),
        YtDlpOption("--socket-timeout", "30"),
        YtDlpOption("--retries", "3"),
        YtDlpOption("--fragment-retries", "3"),
        YtDlpOption("--concurrent-fragments", "3"),
        // Reuse .part files when retrying an interrupted / failed item.
        YtDlpOption("--continue"),
        YtDlpOption("-o", "${outputDir.trimEnd('/')}/$OUTPUT_TEMPLATE"),
    )

    /**
     * Video: not `-f "bv*[height<=H]+ba/b[height<=H]/b"`, because for
     * vertical video (Shorts, TikTok, Reels) `height` is the long side (1920 for a 1080x1920 clip), so a
     * height filter would pick a lower-resolution stream or skip the real 1080p one. yt-dlp's `res` sort
     * field is the smallest dimension, and `-S res:H` means "largest resolution not above H, otherwise the
     * smallest above", which is exactly the 1080p cap for both orientations. Codec preference is unchanged.
     */
    internal fun formatOptions(choice: FormatChoice): List<YtDlpOption> = when (choice) {
        is FormatChoice.Video -> {
            val height = choice.height.coerceAtMost(FormatChoice.MAX_VIDEO_HEIGHT)
            listOf(
                YtDlpOption("-f", "bv*+ba/b"),
                YtDlpOption("-S", "res:$height,vcodec:h264,acodec:aac,ext:mp4:m4a"),
                YtDlpOption("--merge-output-format", "mp4"),
            )
        }
        is FormatChoice.Audio -> when (choice.container) {
            AudioContainer.M4A -> listOf(
                YtDlpOption("-f", "ba[ext=m4a]/ba[acodec^=mp4a]/ba"),
                YtDlpOption("-x"),
                YtDlpOption("--audio-format", "m4a"),
            )
            AudioContainer.MP3 -> listOf(
                YtDlpOption("-f", "ba/b"),
                YtDlpOption("-x"),
                YtDlpOption("--audio-format", "mp3"),
                YtDlpOption("--audio-quality", "${FormatChoice.MP3_BITRATE_KBPS}K"),
            )
        }
    }

    /** Flattens options to argv tokens (tests, logging). */
    fun toTokens(options: List<YtDlpOption>): List<String> =
        options.flatMap { listOfNotNull(it.name, it.value) }
}
