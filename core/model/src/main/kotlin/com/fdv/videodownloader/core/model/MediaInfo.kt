package com.fdv.videodownloader.core.model

/** Metadata of a single media item as returned by the download engine. */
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
