package com.fdv.videodownloader.core.data.queue

import com.fdv.videodownloader.core.data.repository.SavedInfoCleaner
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import com.fdv.videodownloader.core.database.entity.DownloadItemEntity
import com.fdv.videodownloader.core.engine.DownloadEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RoomDownloadQueueStoreTest {

    private val dao = mockk<DownloadItemDao>()
    private val engine = mockk<DownloadEngine>(relaxUnitFun = true)
    private val saver = mockk<MediaStoreSaver>(relaxUnitFun = true)
    private val store = RoomDownloadQueueStore(dao, TempFileStore(File("unused")), SavedInfoCleaner(dao, engine), saver)

    @Test
    fun `startup removes half-written files once no row is running any more`() = runTest {
        coEvery { dao.interruptRunning() } returns 1
        coEvery { dao.getIdsAndStatuses() } returns emptyList()
        store.reconcileAfterProcessStart(0)
        coVerifyOrder {
            dao.interruptRunning()
            saver.deleteUnfinished()
        }
    }

    @Test
    fun `saved info of a finished row is discarded unless another row needs it`() = runTest {
        coEvery { dao.get(1) } returns mockk<DownloadItemEntity> { every { normalizedUrl } returns "https://example.com/a" }
        coEvery { dao.hasOtherUnfinished("https://example.com/a", 1) } returnsMany listOf(true, false)
        store.discardSavedInfo(1)
        coVerify(exactly = 0) { engine.discardInfo(any()) }
        store.discardSavedInfo(1)
        coVerify(exactly = 1) { engine.discardInfo("https://example.com/a") }
    }

    @Test
    fun `cancelling the queue discards the info of the canceled rows only`() = runTest {
        coEvery { dao.getQueuedUrls() } returns listOf("https://example.com/a", "https://example.com/b")
        coEvery { dao.cancelAllQueued() } returns 2
        coEvery { dao.hasOtherUnfinished("https://example.com/a", any()) } returns false
        coEvery { dao.hasOtherUnfinished("https://example.com/b", any()) } returns true // still running
        store.cancelAllQueued()
        coVerifyOrder {
            dao.getQueuedUrls()
            dao.cancelAllQueued()
            engine.discardInfo("https://example.com/a")
        }
        coVerify(exactly = 0) { engine.discardInfo("https://example.com/b") }
    }
}
