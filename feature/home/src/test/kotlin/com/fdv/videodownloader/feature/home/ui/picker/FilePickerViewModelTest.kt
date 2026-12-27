package com.fdv.videodownloader.feature.home.ui.picker

import androidx.lifecycle.SavedStateHandle
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.MediaInfoRepository
import com.fdv.videodownloader.core.data.repository.UserPreferences
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.domain.EnqueueListResult
import com.fdv.videodownloader.core.domain.EnqueueListUseCase
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.MediaList
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.core.model.VideoContainer
import com.fdv.videodownloader.feature.home.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FilePickerViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private fun file(id: String, size: Long?) = MediaInfo(
        id = id, extractorKey = "Pixeldrain", webpageUrl = "https://pixeldrain.com/u/$id", platform = Platform.PIXELDRAIN,
        title = "Title $id", uploader = null, thumbnailUrl = null, durationSeconds = null, formats = emptyList(),
        directFile = true, fileSizeBytes = size,
        canonicalUrl = "https://pixeldrain.com/u/$id", engineUrl = "https://pixeldrain.com/api/file/$id",
    )

    private val list = MediaList(
        id = "ListId01", title = "Trailer", platform = Platform.PIXELDRAIN,
        items = listOf(file("a", 100), file("b", 200), file("c", null)),
    )

    private val mediaRepo = mockk<MediaInfoRepository> {
        every { cachedList("ListId01") } returns list
        every { cachedList(neq("ListId01")) } returns null
    }
    private val completedIds = MutableStateFlow<Set<String>>(emptySet())
    private val downloadRepo = mockk<DownloadRepository>(relaxUnitFun = true) {
        every { observeCompletedMediaIds("Pixeldrain") } returns completedIds
    }
    private val enqueueList = mockk<EnqueueListUseCase>()
    private var storagePermissionAsked = false
    private val prefs = object : UserPreferencesRepository {
        override val preferences = MutableStateFlow(UserPreferences(null, false, false, 2))
        override suspend fun setVideoContainer(container: VideoContainer) = Unit
        override suspend fun setAutoConvert(enabled: Boolean) = Unit
        override suspend fun setLastChoice(choice: FormatChoice) = error("must not save a choice")
        override suspend fun setNotificationPermissionAsked() = Unit
        override suspend fun setStoragePermissionAsked() {
            storagePermissionAsked = true
        }
    }
    private val permissions = object : PermissionChecker {
        var storageMissing = false
        override fun isStoragePermissionMissing() = storageMissing
        override fun isNotificationPermissionMissing() = false
    }

    private val effects = mutableListOf<FilePickerEffect>()

    private fun TestScope.viewModel(listId: String = "ListId01"): FilePickerViewModel {
        val vm = FilePickerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to listId)),
            mediaInfoRepository = mediaRepo,
            downloadRepository = downloadRepo,
            enqueueList = enqueueList,
            preferencesRepository = prefs,
            permissionChecker = permissions,
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects += it } }
        return vm
    }

    private val FilePickerViewModel.state get() = uiState.value

    @Test
    fun `opens with every file unselected in list order and the download button off`() = runTest {
        val vm = viewModel()
        val s = vm.state
        assertEquals("Trailer", s.listTitle)
        assertEquals(listOf("a", "b", "c"), s.files.map { it.id })
        assertEquals(listOf("Title a", "Title b", "Title c"), s.files.map { it.title })
        assertEquals(listOf(100L, 200L, null), s.files.map { it.sizeBytes })
        assertTrue(s.files.none { it.selected })
        assertEquals(0, s.selectedCount)
        assertEquals(3, s.totalCount)
        assertEquals(SelectAllState.OFF, s.selectAll)
        assertFalse(s.canDownload)
        coVerify { downloadRepo.refreshFileAvailability() }
    }

    @Test
    fun `missing list closes the screen`() = runTest {
        viewModel(listId = "gone")
        assertEquals(listOf<FilePickerEffect>(FilePickerEffect.Close), effects)
    }

    @Test
    fun `toggling files and select all goes through the three states`() = runTest {
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.ToggleFile("b"))
        assertEquals(SelectAllState.INDETERMINATE, vm.state.selectAll)
        assertEquals(1, vm.state.selectedCount)
        assertTrue(vm.state.canDownload)

        vm.onEvent(FilePickerEvent.ToggleAll)
        assertEquals(SelectAllState.ON, vm.state.selectAll)
        assertEquals(3, vm.state.selectedCount)

        vm.onEvent(FilePickerEvent.ToggleAll)
        assertEquals(SelectAllState.OFF, vm.state.selectAll)
        assertFalse(vm.state.canDownload)

        vm.onEvent(FilePickerEvent.ToggleAll)
        vm.onEvent(FilePickerEvent.ToggleFile("a"))
        assertEquals(SelectAllState.INDETERMINATE, vm.state.selectAll)
    }

    @Test
    fun `downloaded flags follow completed media ids and keep the selection`() = runTest {
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.ToggleFile("a"))
        completedIds.value = setOf("a", "c", "other")
        assertEquals(listOf(true, false, true), vm.state.files.map { it.downloaded })
        assertTrue(vm.state.files.first().selected)
        completedIds.value = setOf("c")
        assertEquals(listOf(false, false, true), vm.state.files.map { it.downloaded })
    }

    @Test
    fun `download adds the selected files in list order and reports added`() = runTest {
        coEvery { enqueueList.precheck(any()) } returns null
        coEvery { enqueueList(any(), null) } returns EnqueueListResult.Enqueued(listOf(1, 2))
        completedIds.value = setOf("c")
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.ToggleFile("c"))
        vm.onEvent(FilePickerEvent.ToggleFile("a"))
        vm.onEvent(FilePickerEvent.Download)

        // Downloaded files can be selected again: no duplicate check.
        coVerify { enqueueList(listOf(file("a", 100), file("c", null)), null) }
        assertEquals(listOf<FilePickerEffect>(FilePickerEffect.Added), effects)
        assertTrue(vm.state.adding)
    }

    @Test
    fun `not enough space keeps the screen and a selection change clears the line`() = runTest {
        coEvery { enqueueList.precheck(any()) } returns EnqueueListResult.NotEnoughSpace
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.ToggleAll)
        vm.onEvent(FilePickerEvent.Download)
        assertTrue(vm.state.notEnoughSpace)
        assertFalse(vm.state.adding)
        coVerify(exactly = 0) { enqueueList(any(), any()) }

        vm.onEvent(FilePickerEvent.ToggleFile("a"))
        assertFalse(vm.state.notEnoughSpace)
    }

    @Test
    fun `download without a selection does nothing`() = runTest {
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.Download)
        coVerify(exactly = 0) { enqueueList.precheck(any()) }
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `android 8 and 9 ask for the storage permission first`() = runTest {
        permissions.storageMissing = true
        coEvery { enqueueList.precheck(any()) } returns null
        coEvery { enqueueList(any(), any()) } returns EnqueueListResult.Enqueued(listOf(1))
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.ToggleFile("b"))
        vm.onEvent(FilePickerEvent.Download)
        assertEquals(listOf<FilePickerEffect>(FilePickerEffect.RequestStoragePermission), effects)
        coVerify(exactly = 0) { enqueueList(any(), any()) }

        vm.onEvent(FilePickerEvent.StoragePermissionResult(granted = false))
        assertTrue(storagePermissionAsked)
        coVerify { enqueueList(listOf(file("b", 200)), ErrorCode.STORAGE_PERMISSION_DENIED) }
        assertEquals(FilePickerEffect.Added, effects.last())
    }

    @Test
    fun `granted storage permission enqueues normally`() = runTest {
        permissions.storageMissing = true
        coEvery { enqueueList.precheck(any()) } returns null
        coEvery { enqueueList(any(), any()) } returns EnqueueListResult.Enqueued(listOf(1))
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.ToggleFile("b"))
        vm.onEvent(FilePickerEvent.Download)
        vm.onEvent(FilePickerEvent.StoragePermissionResult(granted = true))
        coVerify { enqueueList(listOf(file("b", 200)), null) }
    }

    @Test
    fun `insert failure re-enables the button and shows the error`() = runTest {
        coEvery { enqueueList.precheck(any()) } returns null
        coEvery { enqueueList(any(), any()) } throws FdvException(ErrorCode.UNKNOWN, "disk")
        val vm = viewModel()
        vm.onEvent(FilePickerEvent.ToggleFile("a"))
        vm.onEvent(FilePickerEvent.Download)
        assertFalse(vm.state.adding)
        assertTrue(vm.state.canDownload)
        assertEquals(listOf<FilePickerEffect>(FilePickerEffect.ShowError(ErrorCode.UNKNOWN)), effects)
    }

    @Test
    fun `a thousand files open and toggle all`() = runTest {
        val big = MediaList("big", "Big", Platform.PIXELDRAIN, (1..1_000).map { file("f$it", 1) })
        every { mediaRepo.cachedList("big") } returns big
        val vm = viewModel(listId = "big")
        assertEquals(1_000, vm.state.totalCount)
        vm.onEvent(FilePickerEvent.ToggleAll)
        assertEquals(1_000, vm.state.selectedCount)
    }

    @Test
    fun `files that cannot be downloaded are never selected, counted or added`() = runTest {
        val locked = file("b", 200).copy(archiveType = "ZIP", available = false)
        val zip = file("c", 300).copy(archiveType = "ZIP")
        every { mediaRepo.cachedList("mixed") } returns
            MediaList("mixed", "Mixed", Platform.PIXELDRAIN, listOf(file("a", 100), locked, zip))
        coEvery { enqueueList.precheck(any()) } returns null
        coEvery { enqueueList(any(), null) } returns EnqueueListResult.Enqueued(listOf(1, 2))
        val vm = viewModel(listId = "mixed")
        assertEquals(listOf(false, true, true), vm.state.files.map { it.isArchive })
        assertEquals(listOf(true, false, true), vm.state.files.map { it.available })
        assertEquals(2, vm.state.totalCount)

        vm.onEvent(FilePickerEvent.ToggleFile("b"))
        assertTrue(vm.state.files.none { it.selected })

        vm.onEvent(FilePickerEvent.ToggleAll)
        assertEquals(SelectAllState.ON, vm.state.selectAll)
        assertEquals(listOf(true, false, true), vm.state.files.map { it.selected })

        vm.onEvent(FilePickerEvent.Download)
        coVerify { enqueueList(listOf(file("a", 100), zip), null) }
    }
}
