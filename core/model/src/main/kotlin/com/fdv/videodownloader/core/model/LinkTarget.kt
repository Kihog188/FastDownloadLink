package com.fdv.videodownloader.core.model

/** Where the metadata of a parsed link comes from. */
sealed interface LinkTarget {
    data class Engine(val url: String) : LinkTarget
    data class PixeldrainFile(val id: String) : LinkTarget
    data class PixeldrainList(val id: String) : LinkTarget
}
