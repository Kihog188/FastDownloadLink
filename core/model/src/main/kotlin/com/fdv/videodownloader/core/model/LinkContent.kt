package com.fdv.videodownloader.core.model

/** Result of fetching a link. */
sealed interface LinkContent {
    data class Single(val info: MediaInfo) : LinkContent
    data class FileList(val list: MediaList) : LinkContent
}
