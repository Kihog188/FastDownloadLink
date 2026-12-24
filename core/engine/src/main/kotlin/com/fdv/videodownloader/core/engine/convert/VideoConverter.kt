package com.fdv.videodownloader.core.engine.convert

import java.io.File
import kotlinx.coroutines.flow.Flow

/**
 * Re-encodes downloaded videos the device cannot decode in hardware into an MP4 (H.264 8-bit yuv420p,
 * short side <= 720) the default player can open.
 */
interface VideoConverter {
    /**
     * Probes [file] with ffprobe and matches its main video stream against the device's hardware decoders.
     * Waits for the engine to be READY (native libs extracted). Runs on IO, ffprobe timeout 15 s.
     * Never throws except CancellationException: every failure becomes [ConversionPlan.Keep].
     */
    suspend fun plan(file: File): ConversionPlan

    /**
     * Cold flow running ffmpeg for [plan] into [output] (`.mp4`). Cancelling the collector kills ffmpeg (SIGKILL)
     * and deletes [output]. Emits [ConversionEvent.Progress] (non-decreasing, <= 0.99) then
     * [ConversionEvent.Finished] once the output was validated.
     * @throws ConversionFailedException on non-zero exit, stall, empty output or output without an H.264 stream.
     */
    fun convert(plan: ConversionPlan.Convert, output: File): Flow<ConversionEvent>
}

sealed interface ConversionPlan {
    data class Keep(val reason: KeepReason, val detail: String? = null) : ConversionPlan

    data class Convert(
        val source: File,
        val video: SourceVideo,
        val audio: SourceAudio?,
        val target: VideoSize,
        val durationSeconds: Double?,
    ) : ConversionPlan {
        /** Size the converted file is expected to need at most, for the free space check. */
        val estimatedOutputBytes: Long get() =
            ConversionArgs.estimateOutputBytes(durationSeconds, video.fps, source.length())

        /** For the local log: "hevc Main 10 yuv420p10le 3840x2160 23.976fps". */
        val summary: String get() = video.summary()
    }
}

enum class KeepReason {
    PLAYABLE,

    /** Audio only, or only a cover image. */
    NO_VIDEO,

    /** ffprobe missing / failed / timed out / no codec or size. Logged. */
    PROBE_FAILED,

    /** MediaCodecList could not be read. Logged. */
    DECODERS_UNKNOWN,

    /** Engine init failed: native libs not extracted. Logged. */
    ENGINE_NOT_READY,
}

sealed interface ConversionEvent {
    /** null = indeterminate (unknown duration). */
    data class Progress(val fraction: Float?) : ConversionEvent
    data class Finished(val file: File) : ConversionEvent
}

class ConversionFailedException(
    val exitCode: Int?,
    /** Last <= 20 lines of ffmpeg output. */
    val tail: List<String>,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
