package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import com.fdv.videodownloader.core.engine.DownloadEngine
import javax.inject.Inject

/** Deletes what the preview of a link saved for its download, once no row can use it any more. */
class SavedInfoCleaner @Inject constructor(
    private val dao: DownloadItemDao,
    private val engine: DownloadEngine,
) {
    /** [id]: the row that is finished, canceled or removed. Does nothing while another row still needs [url]. */
    suspend fun discard(url: String, id: Long) {
        if (!dao.hasOtherUnfinished(url, id)) engine.discardInfo(url)
    }
}
