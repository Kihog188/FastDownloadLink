package com.fdv.videodownloader.core.engine.convert

import java.io.File
import kotlin.math.ceil

/** Pure helpers: target size, output size estimate and the ffmpeg command line. */
object ConversionArgs {

    const val MAX_SHORT_SIDE = 720

    /** 1 MiB. The 0.75 / 10 / 50 MB figures below are MiB. */
    private const val MIB = 1024L * 1024L

    /**
     * Upper bound of libx264 ultrafast crf 23 at 720p, per second of video at up to 30 fps (about 6 Mb/s).
     * The rate grows with the frame count: a 48-60 fps source produces proportionally more bytes.
     */
    private const val ESTIMATE_BYTES_PER_SECOND = 0.75 * MIB
    private const val ESTIMATE_BASE_FPS = 30.0
    private const val MIN_ESTIMATE_BYTES = 10L * MIB

    /** Free space kept on top of the estimate. */
    const val FREE_SPACE_MARGIN_BYTES = 50L * MIB

    const val PRESET = "ultrafast"
    const val CRF = "23"
    const val FALLBACK_AUDIO_BITRATE = "128k"

    /** Copied into MP4 as they are; anything else is re-encoded to AAC. */
    private val COPY_AUDIO = setOf("aac", "mp3")

    /**
     * Short side > 720: short side = 720, long side = long * 720 / short rounded to the nearest even number
     * (half up). Otherwise the size is kept, odd sides floored to even. Never upscales.
     */
    fun targetSize(display: VideoSize): VideoSize {
        val w = display.width
        val h = display.height
        val short = minOf(w, h)
        val long = maxOf(w, h)
        if (short <= MAX_SHORT_SIDE) return VideoSize(floorEven(w), floorEven(h))
        // Nearest even of long * 720 / short, half up, in integer arithmetic.
        val scaledLong = ((long.toLong() * MAX_SHORT_SIDE + short) / (2L * short) * 2L).toInt()
        return if (w >= h) VideoSize(scaledLong, MAX_SHORT_SIDE) else VideoSize(MAX_SHORT_SIDE, scaledLong)
    }

    private fun floorEven(value: Int): Int = maxOf(2, value - value % 2)

    /**
     * max(duration * 0.75 MiB * max(1, fps / 30), 10 MiB); unknown fps counts as 30; unknown duration ->
     * [sourceBytes].
     */
    fun estimateOutputBytes(durationSeconds: Double?, fps: Double?, sourceBytes: Long): Long {
        if (durationSeconds == null || durationSeconds <= 0 || !durationSeconds.isFinite()) return sourceBytes
        val fpsFactor = fps?.takeIf { it > 0 && it.isFinite() }?.let { maxOf(1.0, it / ESTIMATE_BASE_FPS) } ?: 1.0
        return maxOf(ceil(durationSeconds * ESTIMATE_BYTES_PER_SECOND * fpsFactor).toLong(), MIN_ESTIMATE_BYTES)
    }

    /**
     * Arguments after the program name, in a fixed order:
     * - `-hide_banner -nostdin -loglevel error`: no TTY, never read stdin, keep only error lines for the log tail.
     * - `-y`: never stop at an overwrite prompt.
     * - `-skip_loop_filter all` before `-i`: skips the decoder's deblocking, the slow part of software decoding.
     * - Only the checked video stream and the first audio stream (`-map`): no cover art, subtitles or data.
     * - `scale` only when the size changes; ffmpeg rotates frames before the filter, so it gets the display size.
     * - `-max_muxing_queue_size`: copied audio may queue up while the video encoder starts on a slow 4K decode.
     * - `-progress pipe:1 -nostats`: machine-readable progress on stdout.
     * No `-r` (source frame rate kept), no tone mapping, no hardware encoder.
     */
    fun ffmpegArgs(plan: ConversionPlan.Convert, output: File): List<String> = buildList {
        addAll(listOf("-hide_banner", "-nostdin", "-loglevel", "error", "-y"))
        addAll(listOf("-skip_loop_filter", "all"))
        addAll(listOf("-i", plan.source.absolutePath))
        addAll(listOf("-map", "0:${plan.video.streamIndex}"))
        plan.audio?.let { addAll(listOf("-map", "0:${it.streamIndex}")) }
        addAll(listOf("-c:v", "libx264", "-preset", PRESET, "-crf", CRF, "-pix_fmt", "yuv420p"))
        if (plan.target != plan.video.displaySize) {
            addAll(listOf("-vf", "scale=${plan.target.width}:${plan.target.height}:flags=fast_bilinear"))
        }
        when {
            plan.audio == null -> add("-an")
            plan.audio.codec.lowercase() in COPY_AUDIO -> addAll(listOf("-c:a", "copy"))
            else -> addAll(listOf("-c:a", "aac", "-b:a", FALLBACK_AUDIO_BITRATE))
        }
        addAll(listOf("-max_muxing_queue_size", "1024"))
        addAll(listOf("-movflags", "+faststart"))
        addAll(listOf("-progress", "pipe:1", "-nostats"))
        addAll(listOf("-f", "mp4", output.absolutePath))
    }
}
