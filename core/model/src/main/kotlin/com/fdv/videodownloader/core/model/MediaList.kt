package com.fdv.videodownloader.core.model

/** A file-host list (for example a Pixeldrain list) reduced to its supported files. */
data class MediaList(
    val id: String,
    /** List title; the list id when the source title is blank. */
    val title: String,
    val platform: Platform,
    /**
     * Downloadable video/audio files and every archive, in source order. Always >= 2 items.
     * Archives that cannot be downloaded are kept with [MediaInfo.available] = false.
     */
    val items: List<MediaInfo>,
) {
    /** Number of files that can be downloaded. */
    val fileCount: Int get() = items.count { it.available }

    /** Known sizes of the files that can be downloaded. */
    val totalBytes: Long get() = items.sumOf { if (it.available) it.fileSizeBytes ?: 0L else 0L }

    /** First thumbnail in the list. */
    val thumbnailUrl: String? get() = items.firstNotNullOfOrNull { it.thumbnailUrl }
}
