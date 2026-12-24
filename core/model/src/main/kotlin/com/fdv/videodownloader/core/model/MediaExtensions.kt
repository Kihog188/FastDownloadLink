package com.fdv.videodownloader.core.model

/** Lower-case file extensions used to classify direct files. */
object MediaExtensions {
    val VIDEO: Set<String> = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi", "flv", "ts")
    val AUDIO: Set<String> = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")

    /** Responses that mean "not the file" (captcha / error page). */
    val NON_MEDIA: Set<String> = setOf("html", "htm", "json", "txt", "php")
}
