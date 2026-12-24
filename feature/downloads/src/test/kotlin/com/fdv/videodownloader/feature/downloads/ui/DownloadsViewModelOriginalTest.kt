package com.fdv.videodownloader.feature.downloads.ui

import androidx.lifecycle.SavedStateHandle
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.ActiveDownload
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.feature.downloads.MainDispatcherRule
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Pixeldrain rows, the Original choice and the new error codes in the Downloads lists. */
class DownloadsViewModelOriginalTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-24T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private val active = MutableStateFlow<List<ActiveDownload>>(emptyList())
    private val completed = MutableStateFlow<List<DownloadItem>>(emptyList())
    private val updateState = MutableStateFlow<EngineUpdateState>(EngineUpdateState.Idle)

    private val repository = mockk<DownloadRepository>(relaxUnitFun = true) {
        every { observeActive() } returns active
        every { observeCompleted() } returns completed
    }
    private val scheduler = mockk<DownloadScheduler>(relaxUnitFun = true)
    private val engineRepository = mockk<EngineRepository> {
        every { updateState } returns this@DownloadsViewModelOriginalTest.updateState
    }
    private val permissions = object : PermissionChecker {
        override fun isStoragePermissionMissing() = false
        override fun isNotificationPermissionMissing() = false
    }

    private fun TestScope.viewModel(): DownloadsViewModel {
        val vm = DownloadsViewModel(
            SavedStateHandle(), repository, scheduler, mockk<UpdateEngineUseCase>(), engineRepository, permissions, clock,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect {} }
        return vm
    }

    @Test
    fun `rate limited rows offer retry, unsupported file rows offer nothing`() {
        fun action(code: ErrorCode, update: EngineUpdateState = EngineUpdateState.Idle) =
            DownloadsViewModel.inlineAction(pixeldrain(1, DownloadStatus.FAILED, code), update, storageMissing = false)

        assertEquals(InlineAction.RETRY, action(ErrorCode.RATE_LIMITED))
        // Not an engine problem: never "Update", even right after an update.
        assertEquals(InlineAction.RETRY, action(ErrorCode.RATE_LIMITED, EngineUpdateState.UpToDate))
        assertEquals(InlineAction.RETRY, action(ErrorCode.RATE_LIMITED, EngineUpdateState.InProgress))
        assertNull(action(ErrorCode.UNSUPPORTED_FILE))
        assertNull(action(ErrorCode.NO_MEDIA_IN_LIST))
    }

    @Test
    fun `pixeldrain original rows keep platform and choice in both tabs`() = runTest {
        active.value = listOf(
            ActiveDownload(pixeldrain(1, DownloadStatus.FAILED, ErrorCode.RATE_LIMITED), null),
            ActiveDownload(pixeldrain(2, DownloadStatus.QUEUED), null),
        )
        completed.value = listOf(
            pixeldrain(3, DownloadStatus.COMPLETED).copy(
                completedAt = now.toEpochMilli(),
                contentUri = "content://media/external/video/media/3",
                fileSizeBytes = 5_000_000,
            ),
        )
        val state = viewModel().uiState.value

        val failed = state.active.first { it.id == 1L }
        assertEquals(Platform.PIXELDRAIN, failed.platform)
        assertEquals(FormatChoice.Original, failed.choice)
        assertEquals(ErrorCode.RATE_LIMITED, failed.errorCode)
        assertEquals(InlineAction.RETRY, failed.inlineAction)
        // The held-back row stays a plain queued row without a button.
        assertNull(state.active.first { it.id == 2L }.inlineAction)

        val done = state.completedGroups.flatMap { it.items }.single()
        assertEquals(Platform.PIXELDRAIN, done.platform)
        assertEquals(FormatChoice.Original, done.choice)
        assertEquals(5_000_000L, done.fileSizeBytes)
    }

    @Test
    fun `retry on a rate limited row requeues it and starts the queue`() = runTest {
        active.value = listOf(ActiveDownload(pixeldrain(1, DownloadStatus.FAILED, ErrorCode.RATE_LIMITED), null))
        val vm = viewModel()
        vm.onEvent(DownloadsEvent.InlineActionClicked(1, InlineAction.RETRY))
        coVerifyOrder {
            repository.requeue(1)
            scheduler.start()
        }
    }

    private fun pixeldrain(id: Long, status: DownloadStatus, errorCode: ErrorCode? = null) = DownloadItem(
        id = id,
        sourceUrl = "https://pixeldrain.com/u/file$id",
        platform = Platform.PIXELDRAIN,
        extractorKey = "Pixeldrain",
        mediaId = "file$id",
        title = "01.01 Sample clip (A) $id",
        uploader = null,
        thumbnailUrl = "https://pixeldrain.com/api/file/file$id/thumbnail",
        durationSeconds = null,
        choice = FormatChoice.Original,
        status = status,
        downloadedBytes = null,
        totalBytes = 5_000_000,
        contentUri = null,
        fileName = null,
        mimeType = null,
        fileSizeBytes = null,
        fileMissing = false,
        errorCode = errorCode,
        createdAt = now.toEpochMilli() - id,
        startedAt = null,
        completedAt = null,
    )
}
