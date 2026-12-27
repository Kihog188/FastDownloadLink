package com.fdv.videodownloader.core.engine

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.VideoContainer

/** One yt-dlp command-line option, with an optional argument. */
data class YtDlpOption(val name: String, val value: String? = null)

/** Positional URLs plus options of one yt-dlp run. */
data class YtDlpCommand(val urls: List<String>, val options: List<YtDlpOption>)

/**
 * Builds yt-dlp options. Pure Kotlin so the produced lists are unit-tested.
 *
 * Not added here on purpose, because youtubedl-android 0.18.1 `execute()` always appends them itself
 * (checked in YoutubeDL.kt source): `--no-cache-dir`, `--ffmpeg-location <libffmpeg.so>`,
 * `--js-runtimes quickjs:<libqjs.so>`.
 */
object YtDlpArgs {

    const val OUTPUT_TEMPLATE = "%(id)s.%(ext)s"

    /** [extra]: options of the current attempt, see [ExtractionAttempts]. */
    fun infoOptions(extra: List<YtDlpOption> = emptyList()): List<YtDlpOption> = listOf(
        YtDlpOption("-J"),
        YtDlpOption("--no-playlist"),
        YtDlpOption("--flat-playlist"),
        YtDlpOption("--no-warnings"),
        YtDlpOption("--socket-timeout", "15"),
    ) + extra

    /**
     * One download run. With [infoJsonPath] (saved `-J` output) yt-dlp skips the extraction and takes the media
     * from that file; [url] is then left out, otherwise it would be extracted and downloaded as well.
     *
     * [extra]: options of the current attempt, see [ExtractionAttempts]. They matter with [infoJsonPath] too: when the
     * saved media is refused, yt-dlp extracts the page again within the same run.
     */
    fun downloadCommand(
        url: String,
        choice: FormatChoice,
        outputDir: String,
        directFile: Boolean = false,
        infoJsonPath: String? = null,
        container: VideoContainer = VideoContainer.MP4,
        extra: List<YtDlpOption> = emptyList(),
    ): YtDlpCommand {
        val options = downloadOptions(choice, outputDir, directFile, container) + extra
        return if (infoJsonPath == null) {
            YtDlpCommand(listOf(url), options)
        } else {
            YtDlpCommand(emptyList(), options + YtDlpOption("--load-info-json", infoJsonPath))
        }
    }

    /** [directFile]: the URL is known to be one plain file (no HLS/DASH), see [formatOptions]. */
    fun downloadOptions(
        choice: FormatChoice,
        outputDir: String,
        directFile: Boolean = false,
        container: VideoContainer = VideoContainer.MP4,
    ): List<YtDlpOption> = commonDownloadOptions(outputDir) + formatOptions(choice, directFile, container)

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
     *
     * [container] only changes the wrapper of a video, never the streams that are picked. MKV needs two options:
     * the merge option covers separate video and audio streams, the remux option covers a source that is one file.
     * Both copy the streams. After a merge to MKV yt-dlp skips the remux.
     *
     * Original: one format as delivered. `/` is only a fallback order, never a merge (`+`). No sorting, no merge,
     * no extraction.
     * - [directFile] (a plain file URL): format `b`, else `bv*`, else `ba`, with `--fixup never` so the bytes stay
     *   untouched.
     * - Otherwise the stream may be HLS/DASH: `-f b/ba` never picks a video-only stream (which would have no
     *   sound), and the default fixup stays on so an HLS MPEG-TS download is remuxed into the container its
     *   extension claims.
     *
     * M4A ends with `/b` so a direct video file without an audio-only format can still be extracted;
     * sources with audio-only formats always match an earlier `ba` alternative.
     */
    internal fun formatOptions(
        choice: FormatChoice,
        directFile: Boolean = false,
        container: VideoContainer = VideoContainer.MP4,
    ): List<YtDlpOption> = when (choice) {
        is FormatChoice.Video -> {
            val height = choice.height.coerceAtMost(FormatChoice.MAX_VIDEO_HEIGHT)
            val streams = listOf(
                YtDlpOption("-f", "bv*+ba/b"),
                YtDlpOption("-S", "res:$height,vcodec:h264,acodec:aac,ext:mp4:m4a"),
            )
            streams + when (container) {
                VideoContainer.MP4 -> listOf(YtDlpOption("--merge-output-format", "mp4"))
                VideoContainer.MKV -> listOf(
                    YtDlpOption("--merge-output-format", "mkv"),
                    YtDlpOption("--remux-video", "mkv"),
                )
            }
        }
        is FormatChoice.Audio -> when (choice.container) {
            AudioContainer.M4A -> listOf(
                YtDlpOption("-f", "ba[ext=m4a]/ba[acodec^=mp4a]/ba/b"),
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
        FormatChoice.Original -> if (directFile) {
            listOf(
                YtDlpOption("-f", "b/bv*/ba"),
                YtDlpOption("--fixup", "never"),
            )
        } else {
            listOf(YtDlpOption("-f", "b/ba"))
        }
    }

    /** Flattens options to argv tokens (tests, logging). */
    fun toTokens(options: List<YtDlpOption>): List<String> =
        options.flatMap { listOfNotNull(it.name, it.value) }
}
