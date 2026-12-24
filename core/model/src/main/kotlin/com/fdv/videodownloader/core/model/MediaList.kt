package com.fdv.videodownloader.core.model

/** A file-host list (for example a Pixeldrain list) reduced to its downloadable media files. */
data class MediaList(
    val id: String,
    /** List title; the list id when the source title is blank. */
    val title: String,
    val platform: Platform,
    /** Only downloadable video/audio files, in source order. Always >= 2 items. */
    val items: List<MediaInfo>,
) {
    val totalBytes: Long get() = items.sumOf { it.fileSizeBytes ?: 0L }
    val thumbnailUrl: String? get() = items.firstOrNull()?.thumbnailUrl
}
