package com.fdv.videodownloader.core.engine.convert

import java.util.Locale

data class VideoSize(val width: Int, val height: Int) {
    override fun toString(): String = "${width}x$height"
}

enum class ChromaFormat { YUV420, YUV422, YUV444, MONOCHROME, UNKNOWN }

data class SourceVideo(
    /** Absolute ffprobe stream index, used in `-map 0:<index>`. */
    val streamIndex: Int,
    /** ffprobe codec_name: h264, hevc, vp9, av1, vp8, mpeg4, ... */
    val codec: String,
    /** ffprobe profile: "High", "Main 10", "Profile 2", ... */
    val profile: String?,
    val pixFmt: String?,
    val bitDepth: Int,
    val chroma: ChromaFormat,
    val codedSize: VideoSize,
    /** 0 / 90 / 180 / 270. */
    val rotationDegrees: Int,
    /** null when unknown. */
    val fps: Double?,
) {
    /** Size as shown on screen: width and height swapped for a 90 / 270 degree rotation. */
    val displaySize: VideoSize
        get() = if (rotationDegrees % 180 != 0) VideoSize(codedSize.height, codedSize.width) else codedSize

    fun summary(): String = listOfNotNull(
        codec,
        profile,
        pixFmt,
        displaySize.toString(),
        fps?.let { formatFps(it) + "fps" },
    ).joinToString(" ")

    private fun formatFps(value: Double): String =
        String.format(Locale.ROOT, "%.3f", value).trimEnd('0').trimEnd('.')
}

data class SourceAudio(val streamIndex: Int, val codec: String)

data class SourceMedia(val video: SourceVideo?, val audio: SourceAudio?, val durationSeconds: Double?)
