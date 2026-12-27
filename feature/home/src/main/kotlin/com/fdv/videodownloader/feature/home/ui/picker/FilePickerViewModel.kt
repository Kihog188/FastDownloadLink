package com.fdv.videodownloader.feature.home.ui.picker

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.MediaInfoRepository
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.domain.EnqueueListResult
import com.fdv.videodownloader.core.domain.EnqueueListUseCase
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.feature.home.navigation.FilePickerDestination
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * File picker of a multi-file list. The list comes from the in-memory cache filled by the Home preview; when
 * it is gone (process death) the screen closes and Home fetches the preview again.
 *
 * Nothing is selected when the screen opens. Selected files are added as separate Original rows, in list
 * order, without a duplicate check. The selection is not saved across process death.
 */
@HiltViewModel
class FilePickerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    mediaInfoRepository: MediaInfoRepository,
    private val downloadRepository: DownloadRepository,
    private val enqueueList: EnqueueListUseCase,
    private val preferencesRepository: UserPreferencesRepository,
    private val permissionChecker: PermissionChecker,
    @Dispatcher(FdvDispatchers.DEFAULT) private val defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val state = MutableStateFlow(FilePickerUiState())
    val uiState: StateFlow<FilePickerUiState> = state.asStateFlow()

    private val _effects = Channel<FilePickerEffect>(Channel.BUFFERED)
    val effects: Flow<FilePickerEffect> = _effects.receiveAsFlow()

    /** Source order. */
    private val items: List<MediaInfo>

    /** Selection waiting for the storage permission result (API 26-28). */
    private var pendingItems: List<MediaInfo>? = null

    init {
        val listId = readListId(savedStateHandle)
        val list = listId?.let(mediaInfoRepository::cachedList)
        items = list?.items.orEmpty()
        if (list == null) {
            _effects.trySend(FilePickerEffect.Close)
        } else {
            viewModelScope.launch {
                val files = withContext(defaultDispatcher) {
                    items.map {
                        PickerFileUi(
                            id = it.id,
                            title = it.title,
                            sizeBytes = it.fileSizeBytes,
                            downloaded = false,
                            selected = false,
                            isArchive = it.archiveType != null,
                            available = it.available,
                        )
                    }
                }
                state.update { it.copy(listTitle = list.title, files = files) }
                val extractorKey = items.firstOrNull()?.extractorKey ?: return@launch
                downloadRepository.observeCompletedMediaIds(extractorKey).collect { ids ->
                    // Applied to the latest state so a selection change made meanwhile is kept.
                    state.update { s ->
                        s.copy(
                            files = s.files.map { f ->
                                val downloaded = f.id in ids
                                if (f.downloaded == downloaded) f else f.copy(downloaded = downloaded)
                            },
                        )
                    }
                }
            }
            // Files deleted outside the app must lose their "Downloaded" flag.
            viewModelScope.launch {
                try {
                    downloadRepository.refreshFileAvailability()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Best effort: the flags keep their last known value.
                }
            }
        }
    }

    fun onEvent(event: FilePickerEvent) {
        when (event) {
            is FilePickerEvent.ToggleFile -> state.update { s ->
                s.copy(
                    files = s.files.map { if (it.id == event.id && it.available) it.copy(selected = !it.selected) else it },
                    notEnoughSpace = false,
                )
            }
            FilePickerEvent.ToggleAll -> state.update { s ->
                val select = s.selectAll != SelectAllState.ON
                s.copy(
                    files = s.files.map { if (!it.available || it.selected == select) it else it.copy(selected = select) },
                    notEnoughSpace = false,
                )
            }
            FilePickerEvent.Download -> download()
            is FilePickerEvent.StoragePermissionResult -> onStoragePermissionResult(event.granted)
        }
    }

    private fun selectedItems(): List<MediaInfo> {
        val selectedIds = state.value.files.asSequence().filter { it.available && it.selected }.map { it.id }.toHashSet()
        return items.filter { it.id in selectedIds }
    }

    private fun download() {
        if (!state.value.canDownload) return
        state.update { it.copy(adding = true) }
        val selected = selectedItems()
        viewModelScope.launch {
            if (enqueueList.precheck(selected) == EnqueueListResult.NotEnoughSpace) {
                state.update { it.copy(notEnoughSpace = true, adding = false) }
                return@launch
            }
            if (permissionChecker.isStoragePermissionMissing()) {
                pendingItems = selected
                state.update { it.copy(adding = false) }
                _effects.send(FilePickerEffect.RequestStoragePermission)
                return@launch
            }
            enqueue(selected, initialError = null)
        }
    }

    private fun onStoragePermissionResult(granted: Boolean) {
        val selected = pendingItems ?: selectedItems()
        pendingItems = null
        if (selected.isEmpty()) return
        state.update { it.copy(adding = true) }
        viewModelScope.launch {
            preferencesRepository.setStoragePermissionAsked()
            // Space was checked before asking. Denied: the rows still go to the list, as failed.
            enqueue(selected, initialError = if (granted) null else ErrorCode.STORAGE_PERMISSION_DENIED)
        }
    }

    private suspend fun enqueue(selected: List<MediaInfo>, initialError: ErrorCode?) {
        val failure = try {
            enqueueList(selected, initialError)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: FdvException) {
            e.code // already logged by EnqueueListUseCase
        } catch (e: Exception) {
            ErrorCode.UNKNOWN
        }
        if (failure == null) {
            _effects.send(FilePickerEffect.Added)
        } else {
            state.update { it.copy(adding = false) }
            _effects.send(FilePickerEffect.ShowError(failure))
        }
    }

    private companion object {
        /**
         * Route argument without `toRoute()` (needs Android Bundle internals, not available in JVM unit tests).
         * Type-safe navigation stores each property under its name.
         */
        fun readListId(handle: SavedStateHandle): String? =
            handle.get<String>(FilePickerDestination::listId.name)
    }
}
