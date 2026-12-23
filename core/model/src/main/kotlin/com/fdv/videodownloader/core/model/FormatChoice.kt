package com.fdv.videodownloader.core.model

/** What the user chose in the format sheet. Video is capped at 1080p. */
sealed interface FormatChoice {
    data class Video(val height: Int) : FormatChoice
    data class Audio(val container: AudioContainer) : FormatChoice

    companion object {
        const val MAX_VIDEO_HEIGHT = 1080
        const val MP3_BITRATE_KBPS = 192
    }
}

enum class AudioContainer { M4A, MP3 }

data class FormatOption(
    val choice: FormatChoice,
    val estimatedBytes: Long?,
)

data class FormatOptions(
    /** Distinct heights, descending, all <= [FormatChoice.MAX_VIDEO_HEIGHT]. */
    val video: List<FormatOption>,
    val audio: List<FormatOption>,
    val preselected: FormatChoice,
)
