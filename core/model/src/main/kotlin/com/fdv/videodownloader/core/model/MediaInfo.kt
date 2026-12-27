package com.fdv.videodownloader.core.model

/** Metadata of a single media item, from the download engine or a file host API. */
data class MediaInfo(
    val id: String,
    val extractorKey: String,
    val webpageUrl: String,
    val platform: Platform,
    val title: String,
    val uploader: String?,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
    val formats: List<MediaFormat>,
    /** Plain file URL (engine reports `direct: true`) or a file-host item. */
    val directFile: Boolean = false,
    /** Size of the whole file when the source reports it. */
    val fileSizeBytes: Long? = null,
    /** Stored as the source URL ("Copy link", "Download again") instead of the pasted link. */
    val canonicalUrl: String? = null,
    /** Handed to the engine instead of the normalized link. */
    val engineUrl: String? = null,
    /** "ZIP", "RAR"...; null = video/audio. For an archive, [title] is the full original file name. */
    val archiveType: String? = null,
    /** false: listed but cannot be downloaded (archives only). */
    val available: Boolean = true,
)

data class MediaFormat(
    val formatId: String,
    val ext: String,
    val height: Int?,
    /** null when the format has no video stream. */
    val videoCodec: String?,
    /** null when the format has no audio stream. */
    val audioCodec: String?,
    /** Exact or approximate size reported by the engine. */
    val fileSizeBytes: Long?,
    val bitrateKbps: Double?,
) {
    val hasVideo: Boolean get() = videoCodec != null
    val hasAudio: Boolean get() = audioCodec != null
}
