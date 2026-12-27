package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.FormatOption
import com.fdv.videodownloader.core.model.FormatOptions
import com.fdv.videodownloader.core.model.MediaFormat
import com.fdv.videodownloader.core.model.MediaInfo
import javax.inject.Inject

/**
 * Builds the rows of the format sheet.
 *
 * - Video: real heights (short side, see YtDlpInfoJson mapping) in 1..1080, distinct, descending. Formats
 *   without a known height are not listed (the sheet needs a "<height>p" label).
 * - Estimate per height: best video at that height (H.264 preferred, like `-S vcodec:h264`) + best audio
 *   (m4a preferred) unless the video stream already has audio. Any missing size -> null (UI hides it).
 * - Audio: always M4A then MP3. M4A = best m4a audio size; MP3 = duration * 192 kbps / 8.
 * - Preselection: no previous choice -> highest video; previous video H -> highest available <= H, otherwise
 *   the lowest available; previous audio -> same container. No video rows -> M4A.
 *
 * Original (the single source file, no resolution label):
 * - Video group is exactly one Original row when the source has video but no format with a known height.
 *   Sources with known heights keep the rows above, so Original never sits next to a "<height>p" row.
 * - Audio group is exactly one Original row for a direct audio file (no video format at all).
 * - With an Original row, preselection is Original unless the last choice was M4A/MP3 and that row exists.
 *   Without one, a last choice of Original counts as no previous choice.
 *
 * Archive: one Original row with the file size, outside both groups, whatever the last choice was.
 */
class BuildFormatOptionsUseCase @Inject constructor() {

    operator fun invoke(info: MediaInfo, lastChoice: FormatChoice?): FormatOptions {
        if (info.archiveType != null) {
            return FormatOptions(
                video = emptyList(),
                audio = emptyList(),
                preselected = FormatChoice.Original,
                file = FormatOption(FormatChoice.Original, info.fileSizeBytes),
            )
        }
        val formats = info.formats
        val hasKnownHeight = formats.any { it.hasVideo && it.height != null }
        val unknownVideo = formats.filter { it.hasVideo && it.height == null }

        val heights: List<Int>
        val video: List<FormatOption>
        if (!hasKnownHeight && unknownVideo.isNotEmpty()) {
            heights = emptyList()
            video = listOf(
                FormatOption(FormatChoice.Original, info.fileSizeBytes ?: unknownVideo.singleOrNull()?.fileSizeBytes),
            )
        } else {
            val videoFormats = formats.filter { it.hasVideo && (it.height ?: 0) in 1..FormatChoice.MAX_VIDEO_HEIGHT }
            val bestAudio = bestAudio(formats)
            heights = videoFormats.mapNotNull { it.height }.distinct().sortedDescending()
            video = heights.map { height ->
                FormatOption(FormatChoice.Video(height), estimateVideo(videoFormats.filter { it.height == height }, bestAudio))
            }
        }

        val directAudioOnly = info.directFile && formats.none { it.hasVideo } && formats.any { it.hasAudio }
        val audio = if (directAudioOnly) {
            val audioFormats = formats.filter { it.hasAudio }
            listOf(FormatOption(FormatChoice.Original, info.fileSizeBytes ?: audioFormats.singleOrNull()?.fileSizeBytes))
        } else {
            listOf(
                FormatOption(FormatChoice.Audio(AudioContainer.M4A), bestM4a(formats)?.fileSizeBytes),
                FormatOption(FormatChoice.Audio(AudioContainer.MP3), info.durationSeconds?.let { it * MP3_BYTES_PER_SECOND }),
            )
        }

        val hasOriginal = (video + audio).any { it.choice == FormatChoice.Original }
        val preselected = if (hasOriginal) {
            preselectWithOriginal(audio, lastChoice)
        } else {
            preselect(heights, lastChoice.takeUnless { it == FormatChoice.Original })
        }
        return FormatOptions(video = video, audio = audio, preselected = preselected)
    }

    private fun preselectWithOriginal(audio: List<FormatOption>, lastChoice: FormatChoice?): FormatChoice =
        if (lastChoice is FormatChoice.Audio && audio.any { it.choice == lastChoice }) lastChoice else FormatChoice.Original

    private fun preselect(heights: List<Int>, lastChoice: FormatChoice?): FormatChoice {
        val fallback: FormatChoice = heights.firstOrNull()?.let { FormatChoice.Video(it) }
            ?: FormatChoice.Audio(AudioContainer.M4A)
        return when (lastChoice) {
            null, FormatChoice.Original -> fallback
            is FormatChoice.Audio -> lastChoice
            is FormatChoice.Video -> {
                if (heights.isEmpty()) {
                    fallback
                } else {
                    FormatChoice.Video(heights.firstOrNull { it <= lastChoice.height } ?: heights.last())
                }
            }
        }
    }

    private fun estimateVideo(atHeight: List<MediaFormat>, bestAudio: MediaFormat?): Long? {
        val best = atHeight.maxWithOrNull(
            compareBy<MediaFormat> { it.isH264() }
                .thenBy { it.hasAudio }
                // Same order as yt-dlp: a stream of known size wins over an HLS variant without one.
                .thenBy { it.fileSizeBytes != null }
                .thenBy { it.bitrateKbps ?: 0.0 }
                .thenBy { it.fileSizeBytes ?: 0L },
        ) ?: return null
        val videoSize = best.fileSizeBytes ?: return null
        if (best.hasAudio) return videoSize
        val audioSize = bestAudio?.fileSizeBytes ?: return null
        return videoSize + audioSize
    }

    private fun audioOnly(formats: List<MediaFormat>) = formats.filter { it.hasAudio && !it.hasVideo }

    private fun bestAudio(formats: List<MediaFormat>): MediaFormat? =
        audioOnly(formats).maxWithOrNull(compareBy<MediaFormat> { it.isM4a() }.thenBy { it.bitrateKbps ?: 0.0 })

    private fun bestM4a(formats: List<MediaFormat>): MediaFormat? =
        audioOnly(formats).filter { it.isM4a() }.maxByOrNull { it.bitrateKbps ?: 0.0 }

    private fun MediaFormat.isH264(): Boolean =
        videoCodec?.let { it.startsWith("avc", ignoreCase = true) || it.startsWith("h264", ignoreCase = true) } == true

    private fun MediaFormat.isM4a(): Boolean =
        ext.equals("m4a", ignoreCase = true) || audioCodec?.startsWith("mp4a", ignoreCase = true) == true

    companion object {
        /** 192 kbps / 8 bits. */
        const val MP3_BYTES_PER_SECOND: Long = FormatChoice.MP3_BITRATE_KBPS * 1000L / 8
    }
}
