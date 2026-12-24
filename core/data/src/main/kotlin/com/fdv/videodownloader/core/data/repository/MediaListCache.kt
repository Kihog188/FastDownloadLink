package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.model.MediaList
import javax.inject.Inject
import javax.inject.Singleton

/** Holds the most recently fetched list for the file picker. Lives as long as the process. */
@Singleton
class MediaListCache @Inject constructor() {
    @Volatile
    private var latest: MediaList? = null

    fun put(list: MediaList) {
        latest = list
    }

    fun get(listId: String): MediaList? = latest?.takeIf { it.id == listId }
}
