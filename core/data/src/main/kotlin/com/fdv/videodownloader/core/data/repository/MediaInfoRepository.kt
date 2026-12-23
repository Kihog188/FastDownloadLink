package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.model.MediaInfo

interface MediaInfoRepository {
    /**
     * Fetches metadata through the engine. Times out after 30 s.
     * @throws com.fdv.videodownloader.core.model.FdvException
     */
    suspend fun fetch(url: String): MediaInfo
}
