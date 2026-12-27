package com.fdv.videodownloader.core.model

/** What the user chose in the format sheet. Video is capped at 1080p. */
sealed interface FormatChoice {
    data class Video(val height: Int) : FormatChoice
    data class Audio(val container: AudioContainer) : FormatChoice

    /** The single source file as delivered: no merge, no re-encode, no 1080p cap. */
    data object Original : FormatChoice

    companion object {
        const val MAX_VIDEO_HEIGHT = 1080
        const val MP3_BITRATE_KBPS = 192
    }
}

enum class AudioContainer { M4A, MP3 }

/** Container of a [FormatChoice.Video] download. Audio and Original ignore it. Stored by name. */
enum class VideoContainer { MP4, MKV }

data class FormatOption(
    val choice: FormatChoice,
    val estimatedBytes: Long?,
)

data class FormatOptions(
    /** Distinct heights descending, all <= [FormatChoice.MAX_VIDEO_HEIGHT]; or a single [FormatChoice.Original]; or empty. */
    val video: List<FormatOption>,
    /** M4A then MP3, or a single [FormatChoice.Original]. */
    val audio: List<FormatOption>,
    val preselected: FormatChoice,
    /** The only row of an archive; [video] and [audio] are then empty. */
    val file: FormatOption? = null,
)
