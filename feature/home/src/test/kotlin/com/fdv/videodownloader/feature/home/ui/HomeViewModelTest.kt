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
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.LinkTarget
import com.fdv.videodownloader.core.model.MediaFormat
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.MediaList
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer
import com.fdv.videodownloader.feature.home.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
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

class HomeViewModelTest {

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

    private val mediaRepo = mockk<MediaInfoRepository>()
    private val enqueue = mockk<EnqueueDownloadUseCase>()
    private val updateEngine = mockk<UpdateEngineUseCase>()
    private val updateState = MutableStateFlow<EngineUpdateState>(EngineUpdateState.Idle)
    private val engineRepo = mockk<EngineRepository> { every { updateState } returns this@HomeViewModelTest.updateState }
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
        override suspend fun setStoragePermissionAsked() = Unit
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

    private suspend fun HomeViewModel.loadPreview(text: String = "https://youtu.be/k3Xb9Qm2LwE?si=abc") {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(info)
        onEvent(HomeEvent.InputChanged(text))
        onEvent(HomeEvent.Submit)
    }

    @Test
    fun `typed text that is not a link shows the input error and does not call the engine`() = runTest {
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("video nấu ăn"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(ErrorCode.INVALID_URL, vm.state.inputError)
        assertEquals(HomeResult.Idle, vm.state.result)
        coVerify(exactly = 0) { mediaRepo.fetch(any()) }

        vm.onEvent(HomeEvent.InputChanged("video nấu ăn hôm qua"))
        assertNull(vm.state.inputError)
    }

    @Test
    fun `playlist link shows the playlist error`() = runTest {
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://www.youtube.com/playlist?list=PL1"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(ErrorCode.PLAYLIST_NOT_SUPPORTED, vm.state.inputError)
    }

    @Test
    fun `valid link shows platform while loading then the preview`() = runTest {
        val gate = CompletableDeferred<MediaInfo>()
        coEvery { mediaRepo.fetch(LinkTarget.Engine("https://youtu.be/k3Xb9Qm2LwE")) } coAnswers { LinkContent.Single(gate.await()) }
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://youtu.be/k3Xb9Qm2LwE?si=abc"))
        vm.onEvent(HomeEvent.Submit)

        assertEquals(HomeResult.Loading, vm.state.result)
        assertEquals(Platform.YOUTUBE, vm.state.platform)

        gate.complete(info)
        assertEquals(HomeResult.Preview(MediaPreview("Title", "Channel", "https://i/t.jpg", 768)), vm.state.result)
    }

    @Test
    fun `clearing the field cancels the fetch and returns to idle`() = runTest {
        coEvery { mediaRepo.fetch(any()) } coAnswers { LinkContent.Single(CompletableDeferred<MediaInfo>().await()) }
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://youtu.be/abc"))
        vm.onEvent(HomeEvent.Submit)
        vm.onEvent(HomeEvent.ClearInput)
        assertEquals(HomeUiState(), vm.state)
    }

    @Test
    fun `editing the field to another link drops the old preview`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        assertTrue(vm.state.result is HomeResult.Preview)

        // Same link with extra spaces keeps the preview.
        vm.onEvent(HomeEvent.InputChanged(" https://youtu.be/k3Xb9Qm2LwE?si=abc "))
        assertTrue(vm.state.result is HomeResult.Preview)

        vm.onEvent(HomeEvent.InputChanged("https://youtu.be/other"))
        assertEquals(HomeResult.Idle, vm.state.result)
        assertNull(vm.state.platform)
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertNull(vm.state.formatSheet)
    }

    @Test
    fun `extractor error offers update and retry, then only retry after an update`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.EXTRACTOR_ERROR, "nsig")
        coEvery { updateEngine() } coAnswers {
            updateState.value = EngineUpdateState.Updated("2026.12.20")
            EngineUpdateOutcome.Done(EngineUpdateState.Updated("2026.12.20"))
        }
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://youtu.be/abc"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(
            HomeResult.Error(ErrorCode.EXTRACTOR_ERROR, ErrorActions(showUpdateEngine = true, showRetry = true)),
            vm.state.result,
        )

        updateState.value = EngineUpdateState.InProgress
        assertTrue((vm.state.result as HomeResult.Error).actions.updatingEngine)
        updateState.value = EngineUpdateState.Idle

        vm.onEvent(HomeEvent.UpdateEngine)
        assertEquals(ErrorActions(showUpdateEngine = false, showRetry = true), (vm.state.result as HomeResult.Error).actions)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.EngineUpdated("2026.12.20")), effects.last())
    }

    @Test
    fun `update while downloading reports busy`() = runTest {
        coEvery { updateEngine() } returns EngineUpdateOutcome.Busy
        val vm = viewModel()
        vm.onEvent(HomeEvent.UpdateEngine)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.EngineBusy), effects.last())
    }

    @Test
    fun `shared text replaces the field with the extracted link and fetches`() = runTest {
        coEvery { mediaRepo.fetch(LinkTarget.Engine("https://vt.tiktok.com/ZSabc/")) } returns LinkContent.Single(info.copy(platform = Platform.TIKTOK))
        val vm = viewModel()
        inbox.offer("Xem video này https://vt.tiktok.com/ZSabc/ #fyp")

        assertEquals("https://vt.tiktok.com/ZSabc/", vm.state.input)
        assertEquals(Platform.TIKTOK, vm.state.platform)
        assertTrue(vm.state.result is HomeResult.Preview)
        assertNull(inbox.pending.value)
    }

    @Test
    fun `shared text without a link empties the field and says no link found`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        inbox.offer("chỉ có chữ")
        assertEquals("", vm.state.input)
        assertEquals(HomeResult.Idle, vm.state.result)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.NoLinkFound), effects.last())
    }

    @Test
    fun `paste without a link keeps the field`() = runTest {
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("abc"))
        vm.onEvent(HomeEvent.Pasted("no link here"))
        assertEquals("abc", vm.state.input)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.NoLinkFound), effects.last())
    }

    @Test
    fun `format sheet preselects the highest video up to 1080p`() = runTest {
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        val sheet = vm.state.formatSheet!!
        assertEquals(FormatChoice.Video(1080), sheet.selected)
        assertEquals(listOf(1050L, 550L), sheet.videoOptions.map { it.estimatedBytes })
    }

    @Test
    fun `successful download clears the field and preview, says added and asks notification permission once`() = runTest {
        permissions.notificationMissing = true
        coEvery { enqueue.precheck(any(), any(), any(), any()) } returns null
        coEvery { enqueue(any(), any(), any(), any(), any(), any()) } returns EnqueueResult.Enqueued(1)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.SelectFormat(FormatChoice.Video(720)))
        vm.onEvent(HomeEvent.ConfirmDownload)

        // Back to the empty state after adding.
        assertEquals(HomeUiState(), vm.state)
        assertEquals(
            listOf(HomeEffect.ShowMessage(HomeMessage.Added), HomeEffect.RequestNotificationPermission),
            effects,
        )
        coVerify { enqueue(info, any(), FormatChoice.Video(720), 550L, false, null) }

        // Second download: permission not asked again.
        effects.clear()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(listOf<HomeEffect>(HomeEffect.ShowMessage(HomeMessage.Added)), effects)
    }

    @Test
    fun `already downloaded shows the dialog and redownload forces the enqueue`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns EnqueueResult.AlreadyDownloaded(5)
        coEvery { enqueue(any(), any(), any(), any(), true, null) } returns EnqueueResult.Enqueued(6)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)

        assertNull(vm.state.formatSheet)
        assertEquals(HomeDialog.AlreadyDownloaded(5), vm.state.dialog)

        vm.onEvent(HomeEvent.ConfirmRedownload)
        assertNull(vm.state.dialog)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.Added), effects.last())
    }

    @Test
    fun `open existing file from the dialog`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns EnqueueResult.AlreadyDownloaded(5)
        coEvery { downloadRepo.get(5) } returns mockk {
            every { id } returns 5
            every { contentUri } returns "content://media/5"
            every { mimeType } returns "video/mp4"
            every { fileMissing } returns false
        }
        coEvery { downloadRepo.fileExists(5) } returns true
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        vm.onEvent(HomeEvent.OpenExisting)
        assertEquals(HomeEffect.OpenFile("content://media/5", "video/mp4"), effects.last())
    }

    @Test
    fun `open existing whose file was deleted says file not found`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns EnqueueResult.AlreadyDownloaded(5)
        coEvery { downloadRepo.get(5) } returns mockk {
            every { id } returns 5
            every { contentUri } returns "content://media/5"
            every { mimeType } returns "video/mp4"
            every { fileMissing } returns false
        }
        coEvery { downloadRepo.fileExists(5) } returns false
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        vm.onEvent(HomeEvent.OpenExisting)
        assertNull(vm.state.dialog)
        assertTrue(vm.state.result is HomeResult.Preview)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.FileMissing), effects.last())
    }

    @Test
    fun `unexpected enqueue failure shows one error sentence and keeps the sheet usable`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), any()) } returns null
        coEvery { enqueue(any(), any(), any(), any(), any(), any()) } throws FdvException(ErrorCode.UNKNOWN, "db")
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(false, vm.state.formatSheet?.submitting)
        assertEquals(HomeEffect.ShowMessage(HomeMessage.Error(ErrorCode.UNKNOWN)), effects.last())
    }

    @Test
    fun `not enough space keeps the sheet open with the flag, cleared on new selection`() = runTest {
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns EnqueueResult.NotEnoughSpace
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(true, vm.state.formatSheet?.notEnoughSpace)
        assertEquals(false, vm.state.formatSheet?.submitting)

        vm.onEvent(HomeEvent.SelectFormat(FormatChoice.Video(720)))
        assertEquals(false, vm.state.formatSheet?.notEnoughSpace)
    }

    @Test
    fun `android 8-9 asks storage permission and a denial adds a failed item`() = runTest {
        permissions.storageMissing = true
        coEvery { enqueue.precheck(any(), any(), any(), false) } returns null
        coEvery { enqueue(any(), any(), any(), any(), true, ErrorCode.STORAGE_PERMISSION_DENIED) } returns EnqueueResult.Enqueued(3)
        val vm = viewModel()
        vm.loadPreview()
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertNull(vm.state.formatSheet)
        assertEquals(HomeEffect.RequestStoragePermission, effects.last())

        vm.onEvent(HomeEvent.StoragePermissionResult(granted = false))
        coVerify { enqueue(info, any(), FormatChoice.Video(1080), any(), true, ErrorCode.STORAGE_PERMISSION_DENIED) }
        assertEquals(HomeEffect.ShowMessage(HomeMessage.Added), effects.last())
    }

    @Test
    fun `input is restored after process death and the preview is fetched again`() = runTest {
        coEvery { mediaRepo.fetch(LinkTarget.Engine("https://youtu.be/abc")) } returns LinkContent.Single(info)
        val vm = viewModel(SavedStateHandle(mapOf("home_input" to "https://youtu.be/abc")))
        assertEquals("https://youtu.be/abc", vm.state.input)
        assertTrue(vm.state.result is HomeResult.Preview)
    }

    // --- Pixeldrain / Original ------------------------------------------------------------

    private fun pixeldrainFile(id: String, size: Long? = 170_000_000) = MediaInfo(
        id = id, extractorKey = "Pixeldrain", webpageUrl = "https://pixeldrain.com/u/$id", platform = Platform.PIXELDRAIN,
        title = "01.01 Sample clip (A)", uploader = null, thumbnailUrl = "https://pixeldrain.com/api/file/$id/thumbnail",
        durationSeconds = null, formats = listOf(MediaFormat("original", "mp4", null, "unknown", "unknown", size, null)),
        directFile = true, fileSizeBytes = size,
        canonicalUrl = "https://pixeldrain.com/u/$id", engineUrl = "https://pixeldrain.com/api/file/$id",
    )

    private val pixeldrainList = MediaList(
        id = "ListId01", title = "Trailer", platform = Platform.PIXELDRAIN,
        items = listOf(pixeldrainFile("a", 100), pixeldrainFile("b", 200), pixeldrainFile("c", null)),
    )

    @Test
    fun `pixeldrain label shows while loading and the file preview carries its size`() = runTest {
        val gate = CompletableDeferred<LinkContent>()
        coEvery { mediaRepo.fetch(LinkTarget.PixeldrainFile("AbCd1234")) } coAnswers { gate.await() }
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/u/AbCd1234"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(Platform.PIXELDRAIN, vm.state.platform)
        assertEquals(HomeResult.Loading, vm.state.result)

        gate.complete(LinkContent.Single(pixeldrainFile("AbCd1234")))
        val preview = (vm.state.result as HomeResult.Preview).media
        assertEquals("01.01 Sample clip (A)", preview.title)
        assertNull(preview.uploader)
        assertNull(preview.durationSeconds)
        assertEquals(170_000_000L, preview.sizeBytes)
    }

    @Test
    fun `pixeldrain file sheet has one Original row preselected, then M4A and MP3`() = runTest {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(pixeldrainFile("AbCd1234"))
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/u/AbCd1234"))
        vm.onEvent(HomeEvent.Submit)
        vm.onEvent(HomeEvent.OpenFormatSheet)
        val sheet = vm.state.formatSheet!!
        assertEquals(listOf(FormatChoice.Original), sheet.videoOptions.map { it.choice })
        assertEquals(170_000_000L, sheet.videoOptions.single().estimatedBytes)
        assertEquals(2, sheet.audioOptions.size)
        assertEquals(FormatChoice.Original, sheet.selected)
    }

    @Test
    fun `original already downloaded shows the dialog`() = runTest {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(pixeldrainFile("AbCd1234"))
        coEvery { enqueue.precheck(any(), FormatChoice.Original, 170_000_000L, false) } returns EnqueueResult.AlreadyDownloaded(9)
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/u/AbCd1234"))
        vm.onEvent(HomeEvent.Submit)
        vm.onEvent(HomeEvent.OpenFormatSheet)
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(HomeDialog.AlreadyDownloaded(9), vm.state.dialog)
    }

    @Test
    fun `list shows a list preview and Download opens the file picker`() = runTest {
        coEvery { mediaRepo.fetch(LinkTarget.PixeldrainList("ListId01")) } returns LinkContent.FileList(pixeldrainList)
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/l/ListId01"))
        vm.onEvent(HomeEvent.Submit)

        assertEquals(
            HomeResult.ListPreview(ListPreviewUi("Trailer", "https://pixeldrain.com/api/file/a/thumbnail", 3, 300)),
            vm.state.result,
        )
        vm.onEvent(HomeEvent.OpenFormatSheet)
        assertNull(vm.state.formatSheet)
        assertEquals(HomeEffect.OpenFilePicker("ListId01"), effects.last())
    }

    @Test
    fun `rows added from the file picker clear Home and say added`() = runTest {
        permissions.notificationMissing = true
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.FileList(pixeldrainList)
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/l/ListId01"))
        vm.onEvent(HomeEvent.Submit)
        effects.clear()

        vm.onEvent(HomeEvent.ListEnqueued)

        assertEquals(HomeUiState(), vm.state)
        assertEquals(
            listOf(HomeEffect.ShowMessage(HomeMessage.Added), HomeEffect.RequestNotificationPermission),
            effects,
        )
    }

    @Test
    fun `unsupported pixeldrain page shows UNSUPPORTED_URL without calling the repository`() = runTest {
        val vm = viewModel()
        vm.onEvent(HomeEvent.Pasted("https://pixeldrain.com/d/abc123"))
        assertEquals("https://pixeldrain.com/d/abc123", vm.state.input)
        assertEquals(Platform.PIXELDRAIN, vm.state.platform)
        assertEquals(
            HomeResult.Error(ErrorCode.UNSUPPORTED_URL, ErrorActions(showUpdateEngine = false, showRetry = false)),
            vm.state.result,
        )
        assertNull(vm.state.inputError)
        coVerify(exactly = 0) { mediaRepo.fetch(any()) }
    }

    @Test
    fun `pixeldrain link without id is an input error`() = runTest {
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/u/"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(ErrorCode.INVALID_URL, vm.state.inputError)
    }

    @Test
    fun `pixeldrain errors never offer an engine update`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.UNKNOWN, "pixeldrain bad body")
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/u/AbCd1234"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(
            HomeResult.Error(ErrorCode.UNKNOWN, ErrorActions(showUpdateEngine = false, showRetry = true)),
            vm.state.result,
        )
        updateState.value = EngineUpdateState.InProgress
        assertEquals(ErrorActions(showUpdateEngine = false, showRetry = true), (vm.state.result as HomeResult.Error).actions)
    }

    @Test
    fun `rate limited and no media errors`() = runTest {
        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.RATE_LIMITED)
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/u/AbCd1234"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(ErrorActions(showUpdateEngine = false, showRetry = true), (vm.state.result as HomeResult.Error).actions)

        coEvery { mediaRepo.fetch(any()) } throws FdvException(ErrorCode.NO_MEDIA_IN_LIST)
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/l/NoMed1a0"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(
            HomeResult.Error(ErrorCode.NO_MEDIA_IN_LIST, ErrorActions(showUpdateEngine = false, showRetry = false)),
            vm.state.result,
        )
    }

    private fun archive(id: String, size: Long, thumbnail: String? = null, available: Boolean = true) = MediaInfo(
        id = id, extractorKey = "Pixeldrain", webpageUrl = "https://pixeldrain.com/u/$id", platform = Platform.PIXELDRAIN,
        title = "Sample set.part1.rar", uploader = null, thumbnailUrl = thumbnail, durationSeconds = null,
        formats = emptyList(), directFile = true, fileSizeBytes = size,
        canonicalUrl = "https://pixeldrain.com/u/$id", engineUrl = "https://pixeldrain.com/api/file/$id",
        archiveType = "RAR", available = available,
    )

    @Test
    fun `archive has one file row and its duplicate dialog uses the file wording`() = runTest {
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.Single(archive("Arch0001", 5_000))
        coEvery { enqueue.precheck(any(), FormatChoice.Original, 5_000L, false) } returns EnqueueResult.AlreadyDownloaded(9)
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/u/Arch0001"))
        vm.onEvent(HomeEvent.Submit)
        val preview = (vm.state.result as HomeResult.Preview).media
        assertEquals("RAR", preview.archiveType)
        assertEquals("Sample set.part1.rar", preview.title)

        vm.onEvent(HomeEvent.OpenFormatSheet)
        val sheet = vm.state.formatSheet!!
        assertTrue(sheet.videoOptions.isEmpty() && sheet.audioOptions.isEmpty())
        assertEquals(FormatChoice.Original, sheet.fileOption?.choice)
        assertEquals(5_000L, sheet.fileOption?.estimatedBytes)

        // The size of the file row reaches the space check (see the stub above).
        vm.onEvent(HomeEvent.ConfirmDownload)
        assertEquals(HomeDialog.AlreadyDownloaded(9, isArchive = true), vm.state.dialog)
    }

    @Test
    fun `list of archives shows the type and counts only files that can be downloaded`() = runTest {
        val list = MediaList(
            "ListId02", "Set", Platform.PIXELDRAIN,
            listOf(archive("a", 100), archive("b", 200, available = false), archive("c", 300)),
        )
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.FileList(list)
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/l/ListId02"))
        vm.onEvent(HomeEvent.Submit)
        assertEquals(HomeResult.ListPreview(ListPreviewUi("Set", null, 2, 400, "RAR")), vm.state.result)
    }

    @Test
    fun `mixed list with a media thumbnail shows no archive type`() = runTest {
        val list = MediaList("ListId03", "Mix", Platform.PIXELDRAIN, listOf(archive("a", 100), pixeldrainFile("b", 200)))
        coEvery { mediaRepo.fetch(any()) } returns LinkContent.FileList(list)
        val vm = viewModel()
        vm.onEvent(HomeEvent.InputChanged("https://pixeldrain.com/l/ListId03"))
        vm.onEvent(HomeEvent.Submit)
        val preview = (vm.state.result as HomeResult.ListPreview).list
        assertNull(preview.archiveType)
        assertEquals("https://pixeldrain.com/api/file/b/thumbnail", preview.thumbnailUrl)
    }
}
