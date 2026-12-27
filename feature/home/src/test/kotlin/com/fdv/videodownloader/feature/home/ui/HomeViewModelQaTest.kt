package com.fdv.videodownloader.feature.home.ui

import androidx.lifecycle.SavedStateHandle
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.common.SharedTextInbox
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.repository.MediaInfoRepository
import com.fdv.videodownloader.core.data.repository.UserPreferences
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.domain.BuildFormatOptionsUseCase
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.EnqueueDownloadUseCase
import com.fdv.videodownloader.core.domain.EnqueueResult
import com.fdv.videodownloader.core.domain.ParseLinkUseCase
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.MediaFormat
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer
import com.fdv.videodownloader.feature.home.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Additional behaviour tests for HomeViewModel.
 * Same fakes as HomeViewModelTest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelQaTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val info = MediaInfo(
        id = "k3Xb9Qm2LwE", extractorKey = "Youtube", webpageUrl = "https://www.youtube.com/watch?v=k3Xb9Qm2LwE",
        platform = Platform.YOUTUBE, title = "Title", uploader = "Channel", thumbnailUrl = "https://i/t.jpg",
        durationSeconds = 768,
        formats = listOf(
            MediaFormat("137", "mp4", 1080, "avc1", null, 1_000, 4000.0),
            MediaFormat("136", "mp4", 720, "avc1", null, 500, 2000.0),
            MediaFormat("140", "m4a", null, null, "mp4a.40.2", 50, 128.0),
        ),
    )
    private val infoB = info.copy(id = "B", title = "Video B", platform = Platform.TIKTOK)

    private val mediaRepo = mockk<MediaInfoRepository>()
    private val enqueue = mockk<EnqueueDownloadUseCase>()
    private val updateEngine = mockk<UpdateEngineUseCase>()
    private val updateState = MutableStateFlow<EngineUpdateState>(EngineUpdateState.Idle)
    private val engineRepo = mockk<EngineRepository> { every { updateState } returns this@HomeViewModelQaTest.updateState }
    private val downloadRepo = mockk<DownloadRepository>()
    private val inbox = SharedTextInbox()
    private val prefsFlow = MutableStateFlow(UserPreferences(null, false, false, 2))
    private val prefs = object : UserPreferencesRepository {
        override val preferences = prefsFlow
        override suspend fun setVideoContainer(container: VideoContainer) = Unit
        override suspend fun setAutoConvert(enabled: Boolean) = Unit
        override suspend fun setLastChoice(choice: FormatChoice) = Unit
        override suspend fun setNotificationPermissionAsked() {
            prefsFlow.value = prefsFlow.value.copy(notificationPermissionAsked = true)
        }
        override suspend fun setStoragePermissionAsked() {
            prefsFlow.value = prefsFlow.value.copy(storagePermissionAsked = true)
        }
    }
    private val permissions = object : PermissionChecker {
        var storageMissing = false
        var notificationMissing = false
        override fun isStoragePermissionMissing() = storageMissing
        override fun isNotificationPermissionMissing() = notificationMissing
    }

    private val effects = mutableListOf<HomeEffect>()

    private fun TestScope.viewModel(handle: SavedStateHandle = SavedStateHandle()): HomeViewModel {
        val vm = HomeViewModel(
            savedStateHandle = handle,
            parseLink = ParseLinkUseCase(),
            mediaInfoRepository = mediaRepo,
            buildFormatOptions = BuildFormatOptionsUseCase(),
            enqueueDownload = enqueue,
            updateEngine = updateEngine,
            engineRepository = engineRepo,
            preferencesRepository = prefs,
            downloadRepository = downloadRepo,
            sharedTextInbox = inbox,
            permissionChecker = permissions,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects += it } }
        return vm
    }

    private val HomeViewModel.state get() = uiState.value

    private fun HomeViewModel.submit(text: String) {
        onEvent(HomeEvent.InputChanged(text))
        onEvent(HomeEvent.Submit)
    }

    private fun HomeViewModel.loadPreview(text: String = "https://youtu.be/k3Xb9Qm2LwE") {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(info)
        submit(text)
    }

    // --- Input ----------------------------------------------------------------------------------

    @Test
    fun `paste with a link fills the extracted url and fetches the preview`() = runTest {
        coEvery { mediaRepo.fetch(LinkTarget.Engine("https://vt.tiktok.com/ZSabc/")) } returns LinkContent.Single(infoB)
        val vm = viewModel()
        vm.onEvent(HomeEvent.Pasted("Xem video này https://vt.tiktok.com/ZSabc/ #fyp"))

        assertEquals("https://vt.tiktok.com/ZSabc/", vm.state.input)
        assertEquals(Platform.TIKTOK, vm.state.platform)
        assertEquals("Video B", (vm.state.result as HomeResult.Preview).media.title)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `paste with an empty clipboard says no link found`() = runTest {
        val vm = viewModel()
        vm.onEvent(HomeEvent.Pasted(null))
        assertEquals("", vm.state.input)
        assertEquals(HomeResult.Idle, vm.state.result)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.NoLinkFound), effects.single())
        coVerify(exactly = 0) { mediaRepo.fetch(any()) }
    }

    @Test
    fun `clear removes the field and the shown preview`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        assertTrue(vm.state.result is HomeResult.Preview)
        vm.onEvent(HomeEvent.ClearInput)
        assertEquals(HomeUiState(), vm.state)
    }

    @Test
    fun `deleting all text by keyboard behaves like clear`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.InputChanged(""))
        assertEquals(HomeUiState(), vm.state)
    }

    @Test
    fun `sharing link B replaces preview A and closes the open sheet`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertNotNull(vm.state.formatSheet)

        coEvery { mediaRepo.fetch(LinkTarget.Engine("https://vt.tiktok.com/ZSabc/")) } returns LinkContent.Single(infoB)
        inbox.offer("https://vt.tiktok.com/ZSabc/")

        assertNull(vm.state.formatSheet)
        assertNull(vm.state.dialog)
        assertEquals("https://vt.tiktok.com/ZSabc/", vm.state.input)
        assertEquals(Platform.TIKTOK, vm.state.platform)
        assertEquals("Video B", (vm.state.result as HomeResult.Preview).media.title)
    }

    @Test
    fun `sharing link B closes the already-downloaded dialog`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns EnqueueResult.AlreadyDownloaded(5)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(HomeDialog.AlreadyDownloaded(5), vm.state.dialog)

        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(infoB)
        inbox.offer("https://vt.tiktok.com/ZSabc/")
        assertNull(vm.state.dialog)
        assertEquals("Video B", (vm.state.result as HomeResult.Preview).media.title)
    }

    // --- Platform detection / validation --------------------------------------------------------

    @Test
    fun `tracking parameters are stripped before calling the engine`() = runTest {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(info)
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE?si=XyZ123&utm_source=share")
        assertEquals(Platform.YOUTUBE, vm.state.platform)
        coVerify { mediaRepo.fetch(LinkTarget.Engine("https://youtu.be/k3Xb9Qm2LwE")) }
    }

    @Test
    fun `other site is tried with the engine and labelled Other`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.UNSUPPORTED_URL)
        val vm = viewModel()
        vm.submit("https://example.org/video/1")
        assertEquals(Platform.OTHER, vm.state.platform)
        assertEquals(
            HomeResult.Error(ErrorCode.UNSUPPORTED_URL, ErrorActions(showUpdateEngine = false, showRetry = false)),
            vm.state.result,
        )
        coVerify(exactly = 1) { mediaRepo.fetch(any()) }
    }

    @Test
    fun `a video inside a playlist is fetched as a single video`() = runTest {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(info)
        val vm = viewModel()
        vm.submit("https://www.youtube.com/watch?v=k3Xb9Qm2LwE&list=PL123")
        assertNull(vm.state.inputError)
        assertTrue(vm.state.result is HomeResult.Preview)
    }

    // --- Preview --------------------------------------------------------------------------------

    @Test
    fun `typing another link while loading cancels the running fetch`() = runTest {
        val gate = CompletableDeferred<MediaInfo>()
        coEvery { mediaRepo.fetch(any()) } coAnswers { LinkContent.Single(gate.await()) }
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        assertEquals(HomeResult.Loading, vm.state.result)

        vm.onEvent(HomeEvent.InputChanged("https://vt.tiktok.com/ZSabc/"))
        assertEquals(HomeResult.Idle, vm.state.result)
        assertNull(vm.state.platform)

        // The cancelled request must not overwrite the screen when it would have returned.
        gate.complete(info)
        assertEquals(HomeResult.Idle, vm.state.result)
    }

    @Test
    fun `missing thumbnail and duration are passed as null`() = runTest {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(info.copy(thumbnailUrl = null, durationSeconds = null, uploader = null))
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        assertEquals(HomeResult.Preview(MediaPreview("Title", null, null, null)), vm.state.result)
    }

    @Test
    fun `network error offers retry only and retry fetches again`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.NETWORK, "Unable to resolve host")
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        assertEquals(
            HomeResult.Error(ErrorCode.NETWORK, ErrorActions(showUpdateEngine = false, showRetry = true)),
            vm.state.result,
        )

        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(info)
        vm.onEvent(HomeEvent.Retry)
        assertTrue(vm.state.result is HomeResult.Preview)
        coVerify(exactly = 2) { mediaRepo.fetch(LinkTarget.Engine("https://youtu.be/k3Xb9Qm2LwE")) }
    }

    @Test
    fun `timeout error offers retry`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.TIMEOUT)
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        assertEquals(
            HomeResult.Error(ErrorCode.TIMEOUT, ErrorActions(showUpdateEngine = false, showRetry = true)),
            vm.state.result,
        )
    }

    @Test
    fun `live and login errors have no action buttons`() = runTest {
        val vm = viewModel()
        for (code in listOf(ErrorCode.LIVE_NOT_SUPPORTED, ErrorCode.LOGIN_REQUIRED, ErrorCode.PRIVATE_OR_REMOVED)) {
            coEvery { mediaRepo.fetch(any()) } throws FdvException(code)
            vm.submit("https://www.instagram.com/reel/Cx1AbCdEfGh/")
            assertEquals(HomeResult.Error(code, ErrorActions(showUpdateEngine = false, showRetry = false)), vm.state.result)
        }
    }

    @Test
    fun `an unexpected exception becomes UNKNOWN with retry and update`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws IllegalStateException("Traceback (most recent call last)")
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        assertEquals(
            HomeResult.Error(ErrorCode.UNKNOWN, ErrorActions(showUpdateEngine = true, showRetry = true)),
            vm.state.result,
        )
    }

    // --- In-place engine update ------------------------------------------------------------------

    @Test
    fun `failed update keeps both buttons and reports the failure`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.EXTRACTOR_ERROR)
        coEvery { updateEngine() } coAnswers {
            updateState.value = EngineUpdateState.Failed
            EngineUpdateOutcome.Done(EngineUpdateState.Failed)
        }
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        vm.onEvent(HomeEvent.UpdateEngine)
        assertEquals(ErrorActions(showUpdateEngine = true, showRetry = true), (vm.state.result as HomeResult.Error).actions)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.EngineUpdateFailed), effects.last())
    }

    @Test
    fun `already latest engine leaves only retry`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.EXTRACTOR_ERROR)
        coEvery { updateEngine() } coAnswers {
            updateState.value = EngineUpdateState.UpToDate
            EngineUpdateOutcome.Done(EngineUpdateState.UpToDate)
        }
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        vm.onEvent(HomeEvent.UpdateEngine)
        assertEquals(ErrorActions(showUpdateEngine = false, showRetry = true), (vm.state.result as HomeResult.Error).actions)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.EngineUpToDate), effects.last())
    }

    @Test
    fun `update started on another screen shows the updating row on Home`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.UNKNOWN)
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        updateState.value = EngineUpdateState.InProgress
        assertTrue((vm.state.result as HomeResult.Error).actions.updatingEngine)
    }

    @Test
    fun `network error never shows the updating row`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.NETWORK)
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        updateState.value = EngineUpdateState.InProgress
        assertFalse((vm.state.result as HomeResult.Error).actions.updatingEngine)
    }

    // --- Format sheet -----------------------------------------------------------------------------

    @Test
    fun `the sheet only opens once a preview exists`() = runTest {
        val vm = viewModel()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertNull(vm.state.formatSheet)
    }

    @Test
    fun `audio group is M4A then MP3`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertEquals(
            listOf(FormatChoice.Audio(AudioContainer.M4A), FormatChoice.Audio(AudioContainer.MP3)),
            vm.state.formatSheet!!.audioOptions.map { it.choice },
        )
    }

    @Test
    fun `the sheet preselects the last choice from preferences`() = runTest {
        prefsFlow.value = prefsFlow.value.copy(lastChoice = FormatChoice.Audio(AudioContainer.MP3))
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertEquals(FormatChoice.Audio(AudioContainer.MP3), vm.state.formatSheet!!.selected)
    }

    @Test
    fun `last choice below every available height preselects the lowest height`() = runTest {
        prefsFlow.value = prefsFlow.value.copy(lastChoice = FormatChoice.Video(480))
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertEquals(FormatChoice.Video(720), vm.state.formatSheet!!.selected)
    }

    @Test
    fun `dismissing the sheet keeps the preview`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.DismissSheet)
        assertNull(vm.state.formatSheet)
        assertTrue(vm.state.result is HomeResult.Preview)
    }

    @Test
    fun `double tap on Download only enqueues once`() = runTest {
        val gate = CompletableDeferred<EnqueueResult?>()
        coEvery { enqueue.precheck(any(), any(), any(), any()) } coAnswers { gate.await() }
        coEvery { enqueue(any(), any(), any(), any(), any(), any()) } returns EnqueueResult.Enqueued(1)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(true, vm.state.formatSheet?.submitting)
        vm.onEvent(HomeEvent.ConfirmDownload)
        gate.complete(null)
        coVerify(exactly = 1) { enqueue.precheck(any(), any(), any(), any()) }
        coVerify(exactly = 1) { enqueue(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `enqueue failure keeps the sheet usable`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), any()) } returns null
        coEvery { enqueue(any(), any(), any(), any(), any(), any()) } throws IllegalStateException("db")
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(false, vm.state.formatSheet?.submitting)
        assertTrue(vm.state.result is HomeResult.Preview)
        assertFalse(effects.contains(HomeEffect.ShowMessage(HomeMessage.Added)))
    }

    @Test
    fun `dismissing the already-downloaded dialog enqueues nothing`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns EnqueueResult.AlreadyDownloaded(5)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        vm.onEvent(HomeEvent.DismissDialog)
        assertNull(vm.state.dialog)
        assertTrue(vm.state.result is HomeResult.Preview)
        coVerify(exactly = 0) { enqueue(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `open existing when the row vanished reports no app instead of crashing`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns EnqueueResult.AlreadyDownloaded(5)
        coEvery { downloadRepo.get(5) } returns null
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        vm.onEvent(HomeEvent.OpenExisting)
        assertNull(vm.state.dialog)
        // A vanished row is reported as "File not found", not "No app to open".
        assertEquals(HomeEffect.ShowMessage(HomeMessage.FileMissing), effects.last())
    }

    // --- Permissions ---------------------------------------------------------------------------

    @Test
    fun `granted storage permission enqueues a normal download`() = runTest {
        permissions.storageMissing = true
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns null
        coEvery { enqueue(any(), any(), any(), any(), true, null) } returns EnqueueResult.Enqueued(3)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        vm.onEvent(HomeEvent.StoragePermissionResult(granted = true))

        coVerify { enqueue(info, any(), FormatChoice.Video(1080), any(), true, null) }
        assertTrue(prefsFlow.value.storagePermissionAsked)
        assertEquals(HomeUiState(), vm.state)
    }

    @Test
    fun `granted notification permission is never requested`() = runTest {
        permissions.notificationMissing = false
        coEvery { enqueue.precheck(any(), any(), any(), any()) } returns null
        coEvery { enqueue(any(), any(), any(), any(), any(), any()) } returns EnqueueResult.Enqueued(1)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(listOf<HomeEffect>(HomeEffect.ShowMessage(HomeMessage.Added)), effects)
    }

    @Test
    fun `permission asked before (previous session) is not asked again`() = runTest {
        permissions.notificationMissing = true
        prefsFlow.value = prefsFlow.value.copy(notificationPermissionAsked = true)
        coEvery { enqueue.precheck(any(), any(), any(), any()) } returns null
        coEvery { enqueue(any(), any(), any(), any(), any(), any()) } returns EnqueueResult.Enqueued(1)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertFalse(effects.contains(HomeEffect.RequestNotificationPermission))
    }

    // --- Regression: editing the field drops the old result ------------------------------

    @Test
    fun `editing the field to another link drops the old error and preview`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.NETWORK)
        val vm = viewModel()
        vm.submit("https://youtu.be/k3Xb9Qm2LwE")
        assertTrue(vm.state.result is HomeResult.Error)

        vm.onEvent(HomeEvent.InputChanged("https://vt.tiktok.com/ZSabc/"))
        assertEquals(HomeResult.Idle, vm.state.result)
        assertNull(vm.state.platform)

        // Even a stray Retry fetches the link shown in the field, never the old one.
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(infoB)
        vm.onEvent(HomeEvent.Retry)
        coVerify { mediaRepo.fetch(LinkTarget.Engine("https://vt.tiktok.com/ZSabc/")) }
        assertEquals("Video B", (vm.state.result as HomeResult.Preview).media.title)
    }

    @Test
    fun `editing the field while the preview is shown removes the Download path to the old video`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.InputChanged("https://vt.tiktok.com/ZSabc/"))
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertNull(vm.state.formatSheet)
    }
}
