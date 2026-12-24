package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.MediaList

interface MediaInfoRepository {
    /**
     * Engine targets: `yt-dlp -J`, 30 s once the engine is READY. Pixeldrain targets: public API, 30 s.
     * @throws com.fdv.videodownloader.core.model.FdvException
     */
    suspend fun fetch(target: LinkTarget): LinkContent

    /** The list returned by the latest successful [fetch] of a list, if it has [listId]. In memory only. */
    fun cachedList(listId: String): MediaList?
}
