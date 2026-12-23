package com.fdv.videodownloader.feature.downloads.ui

import androidx.lifecycle.SavedStateHandle
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.data.repository.DeleteResult
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.ActiveDownload
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadProgress
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.feature.downloads.MainDispatcherRule
import com.fdv.videodownloader.feature.downloads.navigation.DownloadsStartTab
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Additional behaviour tests for DownloadsViewModel. */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelQaTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-23T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private val active = MutableStateFlow<List<ActiveDownload>>(emptyList())
    private val completed = MutableStateFlow<List<DownloadItem>>(emptyList())
    private val updateState = MutableStateFlow<EngineUpdateState>(EngineUpdateState.Idle)

    private val repository = mockk<DownloadRepository>(relaxUnitFun = true) {
        every { observeActive() } returns active
        every { observeCompleted() } returns completed
    }
    private val scheduler = mockk<DownloadScheduler>(relaxUnitFun = true)
    private val updateEngine = mockk<UpdateEngineUseCase>()
    private val engineRepository = mockk<EngineRepository> {
        every { updateState } returns this@DownloadsViewModelQaTest.updateState
    }
    private val permissions = object : PermissionChecker {
        var storageMissing = false
        var notificationMissing = false
        override fun isStoragePermissionMissing() = storageMissing
        override fun isNotificationPermissionMissing() = notificationMissing
    }

    private val effects = mutableListOf<DownloadsEffect>()

    private fun TestScope.viewModel(handle: SavedStateHandle = SavedStateHandle()): DownloadsViewModel {
        val vm = DownloadsViewModel(handle, repository, scheduler, updateEngine, engineRepository, permissions, clock)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects += it } }
        return vm
    }

    private val DownloadsViewModel.state get() = uiState.value

    @Test
    fun `explicit ACTIVE start tab (snackbar View, notification) opens Active`() = runTest {
        completed.value = listOf(item(1, DownloadStatus.COMPLETED, completedAt = now.toEpochMilli()))
        val vm = viewModel(SavedStateHandle(mapOf("startTab" to DownloadsStartTab.ACTIVE, "focusItemId" to 3L)))
        assertEquals(DownloadsTab.ACTIVE, vm.state.tab)
        assertEquals(3L, vm.state.focusedItemId)
    }

    @Test
    fun `rows keep the FIFO order and show queued items without progress`() = runTest {
        active.value = listOf(
            ActiveDownload(item(1, DownloadStatus.DOWNLOADING), DownloadProgress(0.3f, 2_000, 10, 30, 100)),
            ActiveDownload(item(2, DownloadStatus.DOWNLOADING), DownloadProgress(null, null, null, null, null)),
            ActiveDownload(item(3, DownloadStatus.QUEUED), null),
        )
        val rows = viewModel().state.active
        assertEquals(listOf(1L, 2L, 3L), rows.map { it.id })
        assertEquals(2_000L, rows[0].bytesPerSecond)
        assertNull(rows[1].progress)
        assertNull(rows[2].progress)
        assertNull(rows[2].bytesPerSecond)
        assertNull(rows[2].inlineAction)
        assertEquals(FormatChoice.Video(720), rows[0].choice)
        assertEquals(Platform.YOUTUBE, rows[0].platform)
    }

    @Test
    fun `download again on a canceled row requeues and starts the queue`() = runTest {
        active.value = listOf(ActiveDownload(item(6, DownloadStatus.CANCELED), null))
        val vm = viewModel()
        assertEquals(InlineAction.DOWNLOAD_AGAIN, vm.state.active.single().inlineAction)
        vm.onEvent(DownloadsEvent.InlineActionClicked(6, InlineAction.DOWNLOAD_AGAIN))
        coVerifyOrder {
            repository.requeue(6)
            scheduler.start()
        }
    }

    @Test
    fun `failed row carries its error code`() = runTest {
        active.value = listOf(ActiveDownload(item(4, DownloadStatus.FAILED, errorCode = ErrorCode.GEO_BLOCKED), null))
        val row = viewModel().state.active.single()
        assertEquals(ErrorCode.GEO_BLOCKED, row.errorCode)
    }

    @Test
    fun `interrupted rows offer retry`() = runTest {
        active.value = listOf(
            ActiveDownload(item(1, DownloadStatus.INTERRUPTED), null),
            ActiveDownload(item(2, DownloadStatus.QUEUED), null),
        )
        val rows = viewModel().state.active
        assertEquals(InlineAction.RETRY, rows[0].inlineAction)
        assertNull(rows[0].errorCode)
        assertEquals(DownloadStatus.QUEUED, rows[1].status)
    }

    @Test
    fun `a row disappears from Active and shows up in Completed when it finishes`() = runTest {
        active.value = listOf(ActiveDownload(item(1, DownloadStatus.DOWNLOADING), null))
        val vm = viewModel()
        assertEquals(1, vm.state.active.size)

        active.value = emptyList()
        completed.value = listOf(item(1, DownloadStatus.COMPLETED, completedAt = now.toEpochMilli()))
        assertTrue(vm.state.active.isEmpty())
        assertEquals(listOf(1L), vm.state.completedGroups.single().items.map { it.id })
    }

    @Test
    fun `one update turns every extractor-error row into retry`() = runTest {
        active.value = listOf(
            ActiveDownload(item(1, DownloadStatus.FAILED, errorCode = ErrorCode.EXTRACTOR_ERROR), null),
            ActiveDownload(item(2, DownloadStatus.FAILED, errorCode = ErrorCode.EXTRACTOR_ERROR), null),
        )
        val vm = viewModel()
        assertEquals(listOf(InlineAction.UPDATE_ENGINE, InlineAction.UPDATE_ENGINE), vm.state.active.map { it.inlineAction })
        updateState.value = EngineUpdateState.InProgress
        assertEquals(listOf(InlineAction.UPDATING_ENGINE, InlineAction.UPDATING_ENGINE), vm.state.active.map { it.inlineAction })
        updateState.value = EngineUpdateState.Updated("2026.12.20")
        assertEquals(listOf(InlineAction.RETRY, InlineAction.RETRY), vm.state.active.map { it.inlineAction })
    }

    @Test
    fun `update messages for updated and failed`() = runTest {
        val vm = viewModel()
        coEvery { updateEngine() } returns EngineUpdateOutcome.Done(EngineUpdateState.Updated("2026.12.20"))
        vm.onEvent(DownloadsEvent.InlineActionClicked(1, InlineAction.UPDATE_ENGINE))
        assertEquals(DownloadsEffect.ShowMessage(DownloadsMessage.EngineUpdated("2026.12.20")), effects.last())

        coEvery { updateEngine() } returns EngineUpdateOutcome.Done(EngineUpdateState.Failed)
        vm.onEvent(DownloadsEvent.InlineActionClicked(1, InlineAction.UPDATE_ENGINE))
        assertEquals(DownloadsEffect.ShowMessage(DownloadsMessage.EngineUpdateFailed), effects.last())
    }

    @Test
    fun `delete with file that needs no consent deletes once and closes the dialog`() = runTest {
        coEvery { repository.deleteHistory(1, true) } returns DeleteResult.Done
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.RequestDelete(1))
        vm.onEvent(DownloadsEvent.SetDeleteFile(true))
        assertEquals(DownloadsDialog.ConfirmDelete(1, alsoDeleteFile = true), vm.state.dialog)
        vm.onEvent(DownloadsEvent.ConfirmDelete)
        assertNull(vm.state.dialog)
        coVerify(exactly = 1) { repository.deleteHistory(1, true) }
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `cancel in the delete dialog deletes nothing`() = runTest {
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.RequestDelete(1))
        vm.onEvent(DownloadsEvent.DismissDialog)
        assertNull(vm.state.dialog)
        coVerify(exactly = 0) { repository.deleteHistory(any(), any()) }
    }

    @Test
    fun `failed file delete is silent and closes the dialog`() = runTest {
        coEvery { repository.deleteHistory(1, true) } returns DeleteResult.Failed
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.RequestDelete(1))
        vm.onEvent(DownloadsEvent.SetDeleteFile(true))
        vm.onEvent(DownloadsEvent.ConfirmDelete)
        assertNull(vm.state.dialog)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `missing file rows are flagged`() = runTest {
        completed.value = listOf(item(1, DownloadStatus.COMPLETED, completedAt = now.toEpochMilli(), fileMissing = true))
        val row = viewModel().state.completedGroups.single().items.single()
        assertTrue(row.fileMissing)
    }

    @Test
    fun `opening an item flagged missing never emits OpenFile`() = runTest {
        coEvery { repository.get(1) } returns
            item(1, DownloadStatus.COMPLETED, contentUri = "content://media/1", fileMissing = true)
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.OpenItem(1))
        assertEquals(DownloadsDialog.FileMissing(1), vm.state.dialog)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `resume re-checks file availability`() = runTest {
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.ScreenResumed)
        coVerify { repository.refreshFileAvailability() }
    }

    @Test
    fun `share of an item without file emits nothing`() = runTest {
        coEvery { repository.get(1) } returns item(1, DownloadStatus.COMPLETED, contentUri = null)
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.Share(1))
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `open of an audio file uses its mime type`() = runTest {
        coEvery { repository.get(2) } returns
            item(2, DownloadStatus.COMPLETED, contentUri = "content://media/2").copy(mimeType = "audio/mpeg")
        coEvery { repository.fileExists(2) } returns true
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.OpenItem(2))
        assertEquals(DownloadsEffect.OpenFile("content://media/2", "audio/mpeg"), effects.last())
    }

    @Test
    fun `notifications off row shows when permission is missing`() = runTest {
        permissions.notificationMissing = true
        val vm = viewModel()
        assertTrue(vm.state.notificationsDisabled)
    }

    private fun item(
        id: Long,
        status: DownloadStatus,
        errorCode: ErrorCode? = null,
        completedAt: Long? = null,
        contentUri: String? = null,
        fileMissing: Boolean = false,
    ) = DownloadItem(
        id = id,
        sourceUrl = "https://youtu.be/$id",
        platform = Platform.YOUTUBE,
        extractorKey = "Youtube",
        mediaId = "$id",
        title = "Title $id",
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = 60,
        choice = FormatChoice.Video(720),
        status = status,
        downloadedBytes = null,
        totalBytes = null,
        contentUri = contentUri,
        fileName = null,
        mimeType = if (contentUri != null) "video/mp4" else null,
        fileSizeBytes = 1_000,
        fileMissing = fileMissing,
        errorCode = errorCode,
        createdAt = completedAt ?: now.toEpochMilli(),
        startedAt = null,
        completedAt = completedAt,
    )
}
