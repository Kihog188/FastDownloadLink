package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.data.mapper.asModel
import com.fdv.videodownloader.core.data.mapper.columns
import com.fdv.videodownloader.core.data.mapper.newEntity
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.data.storage.MediaDeleteResult
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import com.fdv.videodownloader.core.model.ActiveDownload
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class DownloadRepositoryImpl @Inject constructor(
    private val dao: DownloadItemDao,
    private val scheduler: DownloadScheduler,
    private val saver: MediaStoreSaver,
    private val tempFiles: TempFileStore,
    private val savedInfo: SavedInfoCleaner,
    private val clock: Clock,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : DownloadRepository {

    override fun observeActive(): Flow<List<ActiveDownload>> =
        combine(dao.observeActive(), scheduler.progress) { rows, progress ->
            rows.map { row ->
                val item = row.asModel()
                ActiveDownload(item, progress[item.id]?.takeIf { item.status.isRunning })
            }
        }

    override fun observeCompleted(): Flow<List<DownloadItem>> =
        dao.observeCompleted().map { rows -> rows.map { it.asModel() } }

    override fun observeHasRunning(): Flow<Boolean> = dao.observeHasRunning().distinctUntilChanged()

    override suspend fun get(id: Long): DownloadItem? = dao.get(id)?.asModel()

    override suspend fun enqueue(
        info: MediaInfo,
        sourceUrl: String,
        normalizedUrl: String,
        choice: FormatChoice,
        initialError: ErrorCode?,
        videoContainer: VideoContainer,
    ): Long = dao.insert(
        newEntity(
            info = info,
            platform = info.platform,
            sourceUrl = sourceUrl,
            normalizedUrl = normalizedUrl,
            choice = choice,
            initialError = initialError,
            now = clock.millis(),
            videoContainer = videoContainer,
        ),
    )

    override suspend fun enqueueAll(downloads: List<NewDownload>): List<Long> {
        if (downloads.isEmpty()) return emptyList()
        val now = clock.millis()
        return dao.insertAll(
            downloads.map {
                newEntity(
                    info = it.info,
                    platform = it.info.platform,
                    sourceUrl = it.sourceUrl,
                    normalizedUrl = it.normalizedUrl,
                    choice = it.choice,
                    initialError = it.initialError,
                    now = now,
                )
            },
        )
    }

    override fun observeCompletedMediaIds(extractorKey: String): Flow<Set<String>> =
        dao.observeCompletedMediaIds(extractorKey).map { it.toSet() }.distinctUntilChanged()

    override suspend fun findCompletedDuplicate(info: MediaInfo, choice: FormatChoice): DownloadItem? {
        val c = choice.columns()
        val row = dao.findCompleted(info.extractorKey, info.id, c.type, c.height, c.audio) ?: return null
        val uri = row.contentUri
        if (uri == null || !saver.exists(uri)) {
            dao.setFileMissing(row.id, true)
            return null
        }
        return row.asModel()
    }

    override suspend fun requeue(id: Long) {
        val item = dao.get(id)?.asModel()
        if (item != null && item.isRateLimitBarrier()) {
            dao.requeueRateLimited()
            return
        }
        // FAILED / CANCELED / INTERRUPTED; or a COMPLETED item whose file is gone ("Download again").
        if (dao.requeue(id) == 0) dao.requeueCompleted(id)
    }

    override suspend fun removeFromList(id: Long) {
        val row = dao.get(id) ?: return
        val item = row.asModel()
        if (item.status.isPending) scheduler.cancel(id)
        dao.delete(id)
        savedInfo.discard(row.normalizedUrl, id)
        withContext(ioDispatcher) { tempFiles.delete(id) }
        if (item.isRateLimitBarrier()) scheduler.resumeIfQueued()
    }

    override suspend fun deleteHistory(id: Long, alsoDeleteFile: Boolean): DeleteResult {
        val row = dao.get(id) ?: return DeleteResult.Done
        val item = row.asModel()
        val uri = item.contentUri
        if (alsoDeleteFile && uri != null && !item.fileMissing) {
            when (val result = saver.delete(uri)) {
                MediaDeleteResult.Deleted -> Unit
                is MediaDeleteResult.NeedsConsent -> return DeleteResult.NeedsUserConsent(result.intentSender)
                MediaDeleteResult.Failed -> return DeleteResult.Failed
            }
        }
        dao.delete(id)
        savedInfo.discard(row.normalizedUrl, id)
        if (item.status != DownloadStatus.COMPLETED) withContext(ioDispatcher) { tempFiles.delete(id) }
        if (item.isRateLimitBarrier()) scheduler.resumeIfQueued()
        return DeleteResult.Done
    }

    override suspend fun refreshFileAvailability() {
        for (ref in dao.getCompletedFileRefs()) {
            val uri = ref.contentUri
            val missing = uri == null || !saver.exists(uri)
            if (missing != ref.fileMissing) dao.setFileMissing(ref.id, missing)
        }
    }

    override suspend fun fileExists(id: Long): Boolean {
        val uri = dao.get(id)?.contentUri ?: return false
        val exists = saver.exists(uri)
        if (!exists) dao.setFileMissing(id, true)
        return exists
    }
}

/** A rate-limited Pixeldrain row holds back the other queued Pixeldrain rows. */
private fun DownloadItem.isRateLimitBarrier(): Boolean =
    platform == Platform.PIXELDRAIN && status == DownloadStatus.FAILED && errorCode == ErrorCode.RATE_LIMITED
