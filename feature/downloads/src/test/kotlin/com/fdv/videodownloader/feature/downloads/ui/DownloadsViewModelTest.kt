package com.fdv.videodownloader.feature.downloads.ui

import android.content.IntentSender
import androidx.lifecycle.SavedStateHandle
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.data.repository.DeleteResult
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.ActiveDownload
import com.fdv.videodownloader.core.model.AudioContainer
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
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DownloadsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-23T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val day = 86_400_000L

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
        every { updateState } returns this@DownloadsViewModelTest.updateState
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

    // --- Initial tab: always Active unless explicit / restored -------------------------------

    @Test
    fun `opens on the active tab even when it is empty and history exists`() = runTest {
        completed.value = listOf(item(1, DownloadStatus.COMPLETED, completedAt = now.toEpochMilli()))
        val vm = viewModel()
        assertEquals(DownloadsTab.ACTIVE, vm.state.tab)
        assertFalse(vm.state.isLoading)
        assertTrue(vm.state.active.isEmpty())
    }

    @Test
    fun `auto start tab also resolves to active`() = runTest {
        completed.value = listOf(item(1, DownloadStatus.COMPLETED, completedAt = now.toEpochMilli()))
        val vm = viewModel(SavedStateHandle(mapOf("startTab" to DownloadsStartTab.AUTO)))
        assertEquals(DownloadsTab.ACTIVE, vm.state.tab)
    }

    @Test
    fun `explicit completed start tab opens completed`() = runTest {
        val vm = viewModel(SavedStateHandle(mapOf("startTab" to DownloadsStartTab.COMPLETED)))
        assertEquals(DownloadsTab.COMPLETED, vm.state.tab)
        val fromString = viewModel(SavedStateHandle(mapOf("startTab" to "COMPLETED")))
        assertEquals(DownloadsTab.COMPLETED, fromString.state.tab)
    }

    @Test
    fun `selected tab survives process death`() = runTest {
        val handle = SavedStateHandle()
        viewModel(handle).onEvent(DownloadsEvent.SelectTab(DownloadsTab.COMPLETED))
        assertEquals(DownloadsTab.COMPLETED, viewModel(handle).state.tab)
    }

    @Test
    fun `loading until the first room emission`() = runTest {
        val vm = DownloadsViewModel(SavedStateHandle(), repository, scheduler, updateEngine, engineRepository, permissions, clock)
        assertTrue(vm.uiState.value.isLoading)
    }

    // --- Focus ---------------------------------------------------------------------------------

    @Test
    fun `focus from a failure notification is shown once`() = runTest {
        val handle = SavedStateHandle(mapOf("focusItemId" to 7L))
        val vm = viewModel(handle)
        assertEquals(7L, vm.state.focusedItemId)
        vm.onEvent(DownloadsEvent.FocusConsumed)
        assertNull(vm.state.focusedItemId)
        assertNull(viewModel(handle).state.focusedItemId)
    }

    // --- Active rows ---------------------------------------------------------------------------

    @Test
    fun `active rows map progress only while downloading`() = runTest {
        val progress = DownloadProgress(0.5f, 1_000, 30, 50, 100)
        active.value = listOf(
            ActiveDownload(item(1, DownloadStatus.DOWNLOADING), progress),
            ActiveDownload(item(2, DownloadStatus.PROCESSING), progress),
            ActiveDownload(item(3, DownloadStatus.FAILED, errorCode = null), null),
        )
        val rows = viewModel().state.active
        assertEquals(0.5f, rows[0].progress)
        assertEquals(30L, rows[0].etaSeconds)
        assertNull(rows[1].progress)
        assertEquals(ErrorCode.UNKNOWN, rows[2].errorCode)
        assertEquals(InlineAction.RETRY, rows[2].inlineAction)
    }

    @Test
    fun `converting rows show conversion progress without speed or eta`() = runTest {
        active.value = listOf(
            ActiveDownload(item(1, DownloadStatus.CONVERTING), DownloadProgress(0.45f, null, null, 50, 100)),
            ActiveDownload(item(3, DownloadStatus.CONVERTING), DownloadProgress(null, 1_000, 30, 50, 100)),
            ActiveDownload(item(5, DownloadStatus.CONVERTING), null),
        )
        val rows = viewModel().state.active
        assertEquals(DownloadStatus.CONVERTING, rows[0].status)
        assertEquals(0.45f, rows[0].progress)
        assertNull(rows[0].bytesPerSecond)
        assertNull(rows[0].etaSeconds)
        assertNull(rows[0].inlineAction)
        // Unknown duration: indeterminate, and stale download speed is never shown.
        assertNull(rows[1].progress)
        assertNull(rows[1].bytesPerSecond)
        assertNull(rows[1].etaSeconds)
        assertNull(rows[2].progress)
        // Same choice label as before the conversion.
        assertEquals(FormatChoice.Video(720), rows[0].choice)
    }

    @Test
    fun `inline action table`() {
        fun action(status: DownloadStatus, code: ErrorCode? = null, update: EngineUpdateState = EngineUpdateState.Idle, storageMissing: Boolean = false) =
            DownloadsViewModel.inlineAction(item(1, status, errorCode = code), update, storageMissing)

        assertNull(action(DownloadStatus.QUEUED))
        assertNull(action(DownloadStatus.DOWNLOADING))
        assertNull(action(DownloadStatus.PROCESSING))
        assertNull(action(DownloadStatus.CONVERTING))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.INTERRUPTED))
        assertEquals(InlineAction.DOWNLOAD_AGAIN, action(DownloadStatus.CANCELED))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.NETWORK))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.TIMEOUT))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.POSTPROCESS_ERROR))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.UNKNOWN))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.NO_SPACE))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.FILE_LOCKED))
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, null))
        // No retry for codes that would fail the same way.
        listOf(
            ErrorCode.LOGIN_REQUIRED, ErrorCode.PRIVATE_OR_REMOVED, ErrorCode.GEO_BLOCKED, ErrorCode.DRM_PROTECTED,
            ErrorCode.LIVE_NOT_SUPPORTED, ErrorCode.UNSUPPORTED_URL,
        ).forEach { assertNull(it.name, action(DownloadStatus.FAILED, it)) }
        assertEquals(InlineAction.UPDATE_ENGINE, action(DownloadStatus.FAILED, ErrorCode.EXTRACTOR_ERROR))
        assertEquals(
            InlineAction.UPDATING_ENGINE,
            action(DownloadStatus.FAILED, ErrorCode.EXTRACTOR_ERROR, EngineUpdateState.InProgress),
        )
        assertEquals(
            InlineAction.RETRY,
            action(DownloadStatus.FAILED, ErrorCode.EXTRACTOR_ERROR, EngineUpdateState.Updated("2026.12.20")),
        )
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.EXTRACTOR_ERROR, EngineUpdateState.UpToDate))
        assertEquals(
            InlineAction.UPDATE_ENGINE,
            action(DownloadStatus.FAILED, ErrorCode.EXTRACTOR_ERROR, EngineUpdateState.Failed),
        )
        assertEquals(
            InlineAction.OPEN_SETTINGS,
            action(DownloadStatus.FAILED, ErrorCode.STORAGE_PERMISSION_DENIED, storageMissing = true),
        )
        assertEquals(InlineAction.RETRY, action(DownloadStatus.FAILED, ErrorCode.STORAGE_PERMISSION_DENIED))
    }

    @Test
    fun `storage row switches to retry after the permission is granted on resume`() = runTest {
        permissions.storageMissing = true
        active.value = listOf(ActiveDownload(item(1, DownloadStatus.FAILED, errorCode = ErrorCode.STORAGE_PERMISSION_DENIED), null))
        val vm = viewModel()
        assertEquals(InlineAction.OPEN_SETTINGS, vm.state.active.single().inlineAction)

        permissions.storageMissing = false
        vm.onEvent(DownloadsEvent.ScreenResumed)
        assertEquals(InlineAction.RETRY, vm.state.active.single().inlineAction)
        coVerify { repository.refreshFileAvailability() }
    }

    @Test
    fun `retry requeues then starts the queue`() = runTest {
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.InlineActionClicked(4, InlineAction.RETRY))
        coVerifyOrder {
            repository.requeue(4)
            scheduler.start()
        }
    }

    @Test
    fun `update action reports the outcome`() = runTest {
        coEvery { updateEngine() } returns EngineUpdateOutcome.Done(EngineUpdateState.UpToDate)
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.InlineActionClicked(4, InlineAction.UPDATE_ENGINE))
        assertEquals(DownloadsEffect.ShowMessage(DownloadsMessage.EngineUpToDate), effects.last())

        coEvery { updateEngine() } returns EngineUpdateOutcome.Busy
        vm.onEvent(DownloadsEvent.InlineActionClicked(4, InlineAction.UPDATE_ENGINE))
        assertEquals(DownloadsEffect.ShowMessage(DownloadsMessage.EngineBusy), effects.last())
    }

    @Test
    fun `open settings action opens app settings`() = runTest {
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.InlineActionClicked(4, InlineAction.OPEN_SETTINGS))
        assertEquals(DownloadsEffect.OpenAppSettings, effects.last())
    }

    @Test
    fun `cancel and remove go to scheduler and repository`() = runTest {
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.Cancel(1))
        vm.onEvent(DownloadsEvent.Remove(2))
        coVerify { scheduler.cancel(1) }
        coVerify { repository.removeFromList(2) }
    }

    // --- Completed -----------------------------------------------------------------------------

    @Test
    fun `completed items are grouped by day with a fixed clock`() = runTest {
        val today = now.toEpochMilli()
        val older = LocalDate.of(2026, 12, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 3_600_000
        completed.value = listOf(
            item(1, DownloadStatus.COMPLETED, completedAt = today),
            item(2, DownloadStatus.COMPLETED, completedAt = today - 3_600_000),
            item(3, DownloadStatus.COMPLETED, completedAt = today - day),
            item(4, DownloadStatus.COMPLETED, completedAt = older),
        )
        val groups = viewModel().state.completedGroups
        assertEquals(
            listOf(
                DayLabel.Today,
                DayLabel.Yesterday,
                DayLabel.Date(LocalDate.of(2026, 12, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()),
            ),
            groups.map { it.day },
        )
        assertEquals(listOf(1L, 2L), groups[0].items.map { it.id })
    }

    @Test
    fun `open item with an existing file opens it`() = runTest {
        coEvery { repository.get(1) } returns item(1, DownloadStatus.COMPLETED, contentUri = "content://media/1")
        coEvery { repository.fileExists(1) } returns true
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.OpenItem(1))
        assertEquals(DownloadsEffect.OpenFile("content://media/1", "video/mp4"), effects.last())
    }

    @Test
    fun `open item with a missing file shows the file missing dialog`() = runTest {
        coEvery { repository.get(1) } returns item(1, DownloadStatus.COMPLETED, contentUri = "content://media/1")
        coEvery { repository.fileExists(1) } returns false
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.OpenItem(1))
        assertEquals(DownloadsDialog.FileMissing(1), vm.state.dialog)
        assertTrue(effects.isEmpty())

        vm.onEvent(DownloadsEvent.Redownload(1))
        assertNull(vm.state.dialog)
        coVerifyOrder {
            repository.requeue(1)
            scheduler.start()
        }
        assertEquals(DownloadsEffect.ShowMessage(DownloadsMessage.Added), effects.last())
    }

    @Test
    fun `remove from history in the file missing dialog closes it and deletes only the row`() = runTest {
        coEvery { repository.get(1) } returns item(1, DownloadStatus.COMPLETED, contentUri = "content://media/1")
        coEvery { repository.fileExists(1) } returns false
        coEvery { repository.deleteHistory(1, false) } returns DeleteResult.Done
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.OpenItem(1))
        assertEquals(DownloadsDialog.FileMissing(1), vm.state.dialog)

        vm.onEvent(DownloadsEvent.RemoveFromHistory(1))
        assertNull(vm.state.dialog)
        coVerify(exactly = 1) { repository.deleteHistory(1, alsoDeleteFile = false) }
        coVerify(exactly = 0) { repository.removeFromList(any()) }
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `copy link and share`() = runTest {
        coEvery { repository.get(1) } returns item(1, DownloadStatus.COMPLETED, contentUri = "content://media/1")
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.CopyLink(1))
        assertEquals(DownloadsEffect.CopyToClipboard("https://youtu.be/1"), effects.last())
        vm.onEvent(DownloadsEvent.Share(1))
        assertEquals(DownloadsEffect.ShareFile("content://media/1", "video/mp4"), effects.last())
    }

    @Test
    fun `delete history only by default`() = runTest {
        coEvery { repository.deleteHistory(1, false) } returns DeleteResult.Done
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.RequestDelete(1))
        assertEquals(DownloadsDialog.ConfirmDelete(1, alsoDeleteFile = false), vm.state.dialog)
        vm.onEvent(DownloadsEvent.ConfirmDelete)
        assertNull(vm.state.dialog)
        coVerify { repository.deleteHistory(1, false) }
    }

    @Test
    fun `delete with file that needs consent removes the row only after consent`() = runTest {
        val sender = mockk<IntentSender>()
        coEvery { repository.deleteHistory(1, true) } returns DeleteResult.NeedsUserConsent(sender)
        coEvery { repository.deleteHistory(1, false) } returns DeleteResult.Done
        val handle = SavedStateHandle()
        val vm = viewModel(handle)
        vm.onEvent(DownloadsEvent.RequestDelete(1))
        vm.onEvent(DownloadsEvent.SetDeleteFile(true))
        vm.onEvent(DownloadsEvent.ConfirmDelete)
        assertEquals(DownloadsEffect.RequestDeleteConsent(sender), effects.last())
        coVerify(exactly = 0) { repository.deleteHistory(1, false) }

        // Pending id survives process death while the system dialog is shown.
        val restored = viewModel(handle)
        restored.onEvent(DownloadsEvent.DeleteConsentResult(granted = true))
        coVerify(exactly = 1) { repository.deleteHistory(1, false) }
    }

    @Test
    fun `denied consent keeps the row`() = runTest {
        coEvery { repository.deleteHistory(1, true) } returns DeleteResult.NeedsUserConsent(mockk())
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.RequestDelete(1))
        vm.onEvent(DownloadsEvent.SetDeleteFile(true))
        vm.onEvent(DownloadsEvent.ConfirmDelete)
        vm.onEvent(DownloadsEvent.DeleteConsentResult(granted = false))
        coVerify(exactly = 0) { repository.deleteHistory(1, false) }
    }

    @Test
    fun `notifications off row and turn on`() = runTest {
        permissions.notificationMissing = true
        val vm = viewModel()
        assertTrue(vm.state.notificationsDisabled)
        vm.onEvent(DownloadsEvent.EnableNotifications)
        assertEquals(DownloadsEffect.OpenNotificationSettings, effects.last())

        permissions.notificationMissing = false
        vm.onEvent(DownloadsEvent.ScreenResumed)
        assertFalse(vm.state.notificationsDisabled)
        verify(exactly = 0) { scheduler.start() }
    }

    private fun item(
        id: Long,
        status: DownloadStatus,
        errorCode: ErrorCode? = null,
        completedAt: Long? = null,
        contentUri: String? = null,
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
        choice = if (id % 2 == 0L) FormatChoice.Audio(AudioContainer.M4A) else FormatChoice.Video(720),
        status = status,
        downloadedBytes = null,
        totalBytes = null,
        contentUri = contentUri,
        fileName = null,
        mimeType = if (contentUri != null) "video/mp4" else null,
        fileSizeBytes = 1_000,
        fileMissing = false,
        errorCode = errorCode,
        createdAt = completedAt ?: now.toEpochMilli(),
        startedAt = null,
        completedAt = completedAt,
    )

    @Test
    fun `archive type reaches the active and completed rows`() = runTest {
        active.value = listOf(ActiveDownload(item(1, DownloadStatus.QUEUED).copy(archiveType = "7Z"), null))
        completed.value = listOf(
            item(2, DownloadStatus.COMPLETED, completedAt = now.toEpochMilli()).copy(archiveType = "ZIP"),
            item(3, DownloadStatus.COMPLETED, completedAt = now.toEpochMilli()),
        )
        val state = viewModel().state
        assertEquals("7Z", state.active.single().archiveType)
        assertEquals(listOf("ZIP", null), state.completedGroups.single().items.map { it.archiveType })
    }
}
