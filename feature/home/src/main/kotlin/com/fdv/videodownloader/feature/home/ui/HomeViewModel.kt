package com.fdv.videodownloader.feature.home.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.common.SharedTextInbox
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.repository.MediaInfoRepository
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.domain.BuildFormatOptionsUseCase
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.EnqueueDownloadUseCase
import com.fdv.videodownloader.core.domain.EnqueueResult
import com.fdv.videodownloader.core.domain.LinkParseResult
import com.fdv.videodownloader.core.domain.ParseLinkUseCase
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.FormatOptions
import com.fdv.videodownloader.core.model.LinkContent
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.Platform
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Home + format sheet.
 *
 * After a download is
 * added successfully the input and the preview are cleared and Home returns to Idle; "Added" is still shown.
 * The same happens when the file picker of a list reports added rows ([HomeEvent.ListEnqueued]).
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val parseLink: ParseLinkUseCase,
    private val mediaInfoRepository: MediaInfoRepository,
    private val buildFormatOptions: BuildFormatOptionsUseCase,
    private val enqueueDownload: EnqueueDownloadUseCase,
    private val updateEngine: UpdateEngineUseCase,
    engineRepository: EngineRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val downloadRepository: DownloadRepository,
    private val sharedTextInbox: SharedTextInbox,
    private val permissionChecker: PermissionChecker,
) : ViewModel() {

    private val state = MutableStateFlow(HomeUiState(input = savedStateHandle[KEY_INPUT] ?: ""))

    /** Error actions depend on the shared engine update state (any screen may be updating). */
    val uiState: StateFlow<HomeUiState> = combine(state, engineRepository.updateState) { s, update ->
        val result = s.result
        if (result is HomeResult.Error) {
            s.copy(result = result.copy(actions = actionsFor(result.code, update, s.platform)))
        } else {
            s
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), state.value)

    private val _effects = Channel<HomeEffect>(Channel.BUFFERED)
    val effects: Flow<HomeEffect> = _effects.receiveAsFlow()

    private var fetchJob: Job? = null
    private var link: LinkParseResult.Valid? = null
    private var content: LinkContent? = null
    private var options: FormatOptions? = null

    /** The single media item of the current preview; null for a list preview. */
    private val media: MediaInfo? get() = (content as? LinkContent.Single)?.info

    /** Choice waiting for the storage permission result or the "Download again" confirmation. */
    private var pendingChoice: FormatChoice? = null

    init {
        // Process death: restore the field and fetch the preview again. Sheet / dialog are not restored.
        val restored = state.value.input
        if (restored.isNotBlank()) submit(restored, fromShare = false, replaceInput = false)

        viewModelScope.launch {
            sharedTextInbox.pending.filterNotNull().collect { shared ->
                sharedTextInbox.consume(shared.id)
                onShared(shared.text)
            }
        }
    }

    fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.InputChanged -> onInputChanged(event.text)
            HomeEvent.Submit -> submit(state.value.input, fromShare = false, replaceInput = false)
            is HomeEvent.Pasted -> onPasted(event.clipboardText)
            HomeEvent.ClearInput -> clear()
            HomeEvent.Retry -> link?.let(::fetch) ?: submit(state.value.input, fromShare = false, replaceInput = false)
            HomeEvent.UpdateEngine -> onUpdateEngine()
            HomeEvent.OpenFormatSheet -> openSheet()
            is HomeEvent.SelectFormat -> state.update { s ->
                s.copy(formatSheet = s.formatSheet?.copy(selected = event.choice, notEnoughSpace = false))
            }
            HomeEvent.ConfirmDownload -> confirmDownload()
            HomeEvent.DismissSheet -> state.update { it.copy(formatSheet = null) }
            HomeEvent.ConfirmRedownload -> {
                state.update { it.copy(dialog = null) }
                pendingChoice?.let { proceedAfterChecks(it, force = true) }
            }
            HomeEvent.OpenExisting -> openExisting()
            HomeEvent.DismissDialog -> {
                pendingChoice = null
                state.update { it.copy(dialog = null) }
            }
            is HomeEvent.StoragePermissionResult -> onStoragePermissionResult(event.granted)
            is HomeEvent.NotificationPermissionResult -> Unit // Downloads re-reads the permission on resume.
            // Rows added from the file picker: same ending as adding a single download.
            HomeEvent.ListEnqueued -> viewModelScope.launch { onEnqueued() }
        }
    }

    // --- Input -------------------------------------------------------------------------------

    private fun onInputChanged(text: String) {
        setInput(text)
        if (text.isBlank()) {
            clear()
            return
        }
        // A different link: stop the running fetch and drop the old preview / error, so "Download"
        // can never fetch the previous video while the field shows another link.
        val current = link
        if (current == null || text.trim() != current.sourceUrl) {
            fetchJob?.cancel()
            link = null
            content = null
            options = null
            pendingChoice = null
            state.update {
                it.copy(result = HomeResult.Idle, platform = null, formatSheet = null, dialog = null)
            }
        }
        state.update { it.copy(inputError = null) }
    }

    private fun onPasted(clipboardText: String?) {
        val text = clipboardText.orEmpty()
        when (val parsed = parseLink(text, fromShare = true)) {
            // "Paste" without a link keeps the field as it is.
            LinkParseResult.NoUrlFound, LinkParseResult.Invalid -> sendEffect(HomeEffect.ShowMessage(HomeMessage.NoLinkFound))
            else -> handleParsed(parsed, replaceInput = true)
        }
    }

    private fun onShared(text: String) {
        when (val parsed = parseLink(text, fromShare = true)) {
            // Share without a link: back to Idle with an empty field.
            LinkParseResult.NoUrlFound, LinkParseResult.Invalid -> {
                clear()
                sendEffect(HomeEffect.ShowMessage(HomeMessage.NoLinkFound))
            }
            else -> {
                // Overrides whatever is on screen, including an open sheet or dialog.
                state.update { it.copy(formatSheet = null, dialog = null) }
                handleParsed(parsed, replaceInput = true)
            }
        }
    }

    private fun submit(text: String, fromShare: Boolean, replaceInput: Boolean) {
        handleParsed(parseLink(text, fromShare), replaceInput)
    }

    private fun handleParsed(parsed: LinkParseResult, replaceInput: Boolean) {
        when (parsed) {
            is LinkParseResult.Valid -> {
                if (replaceInput) setInput(parsed.sourceUrl)
                fetch(parsed)
            }
            is LinkParseResult.PlaylistNotSupported -> {
                if (replaceInput) setInput(parsed.sourceUrl)
                showInputError(ErrorCode.PLAYLIST_NOT_SUPPORTED)
            }
            is LinkParseResult.Unsupported -> {
                // Known host, unsupported page: shown in the result area and never sent to the engine.
                if (replaceInput) setInput(parsed.sourceUrl)
                fetchJob?.cancel()
                link = null
                content = null
                options = null
                state.update {
                    it.copy(
                        inputError = null,
                        platform = parsed.platform,
                        result = errorResult(ErrorCode.UNSUPPORTED_URL, parsed.platform),
                        formatSheet = null,
                    )
                }
            }
            LinkParseResult.Invalid, LinkParseResult.NoUrlFound -> showInputError(ErrorCode.INVALID_URL)
        }
    }

    private fun showInputError(code: ErrorCode) {
        fetchJob?.cancel()
        link = null
        content = null
        state.update { it.copy(inputError = code, platform = null, result = HomeResult.Idle, formatSheet = null) }
    }

    private fun setInput(text: String) {
        savedStateHandle[KEY_INPUT] = text
        state.update { it.copy(input = text) }
    }

    private fun clear() {
        fetchJob?.cancel()
        link = null
        content = null
        options = null
        pendingChoice = null
        savedStateHandle[KEY_INPUT] = ""
        state.update {
            it.copy(input = "", inputError = null, platform = null, result = HomeResult.Idle, formatSheet = null)
        }
    }

    // --- Preview -----------------------------------------------------------------------------

    private fun fetch(valid: LinkParseResult.Valid) {
        fetchJob?.cancel()
        link = valid
        content = null
        options = null
        state.update {
            it.copy(inputError = null, platform = valid.platform, result = HomeResult.Loading, formatSheet = null)
        }
        fetchJob = viewModelScope.launch {
            val result = try {
                val fetched = mediaInfoRepository.fetch(valid.target)
                content = fetched
                fetched.toResult()
            } catch (e: CancellationException) {
                throw e
            } catch (e: FdvException) {
                errorResult(e.code, valid.platform)
            } catch (e: Exception) {
                errorResult(ErrorCode.UNKNOWN, valid.platform)
            }
            state.update { it.copy(result = result) }
        }
    }

    private fun LinkContent.toResult(): HomeResult = when (this) {
        is LinkContent.Single -> HomeResult.Preview(
            MediaPreview(
                title = info.title,
                uploader = info.uploader,
                thumbnailUrl = info.thumbnailUrl,
                durationSeconds = info.durationSeconds,
                sizeBytes = info.fileSizeBytes,
                archiveType = info.archiveType,
            ),
        )
        is LinkContent.FileList -> HomeResult.ListPreview(
            ListPreviewUi(
                title = list.title,
                thumbnailUrl = list.thumbnailUrl,
                fileCount = list.fileCount,
                totalBytes = list.totalBytes,
                archiveType = if (list.thumbnailUrl == null) list.items.firstNotNullOfOrNull { it.archiveType } else null,
            ),
        )
    }

    /** Actions are recomputed in [uiState] from the shared update state; this is a placeholder. */
    private fun errorResult(code: ErrorCode, platform: Platform?) =
        HomeResult.Error(code, actionsFor(code, EngineUpdateState.Idle, platform))

    private fun actionsFor(code: ErrorCode, update: EngineUpdateState, platform: Platform?): ErrorActions {
        // Pixeldrain metadata comes from its API, not the engine: updating the engine cannot help.
        if (platform == Platform.PIXELDRAIN) {
            return ErrorActions(showUpdateEngine = false, showRetry = code.retryable, updatingEngine = false)
        }
        val justUpdated = update is EngineUpdateState.Updated || update == EngineUpdateState.UpToDate
        return if (code.suggestsEngineUpdate && justUpdated) {
            // After an update (or "already latest") only "Retry" remains.
            ErrorActions(showUpdateEngine = false, showRetry = true)
        } else {
            ErrorActions(
                showUpdateEngine = code.suggestsEngineUpdate,
                showRetry = code.retryable,
                updatingEngine = code.suggestsEngineUpdate && update == EngineUpdateState.InProgress,
            )
        }
    }

    private fun onUpdateEngine() {
        viewModelScope.launch {
            val message = when (val outcome = updateEngine()) {
                EngineUpdateOutcome.Busy -> HomeMessage.EngineBusy
                is EngineUpdateOutcome.Done -> when (val s = outcome.state) {
                    is EngineUpdateState.Updated -> HomeMessage.EngineUpdated(s.version)
                    EngineUpdateState.UpToDate -> HomeMessage.EngineUpToDate
                    else -> HomeMessage.EngineUpdateFailed
                }
            }
            sendEffect(HomeEffect.ShowMessage(message))
        }
    }

    // --- Format sheet and enqueue --------------------------------------------------------------

    private fun openSheet() {
        val current = content
        if (current is LinkContent.FileList) {
            sendEffect(HomeEffect.OpenFilePicker(current.list.id))
            return
        }
        val info = media ?: return
        viewModelScope.launch {
            val last = preferencesRepository.preferences.first().lastChoice
            val built = buildFormatOptions(info, last)
            options = built
            state.update {
                it.copy(
                    formatSheet = FormatSheetState(
                        videoOptions = built.video,
                        audioOptions = built.audio,
                        selected = built.preselected,
                        fileOption = built.file,
                    ),
                )
            }
        }
    }

    private fun estimateFor(choice: FormatChoice): Long? =
        options?.let { (it.video + it.audio + listOfNotNull(it.file)).firstOrNull { o -> o.choice == choice }?.estimatedBytes }

    private fun confirmDownload() {
        val sheet = state.value.formatSheet ?: return
        val info = media ?: return
        if (sheet.submitting) return
        val choice = sheet.selected
        state.update { it.copy(formatSheet = sheet.copy(submitting = true)) }
        viewModelScope.launch {
            when (val blocked = enqueueDownload.precheck(info, choice, estimateFor(choice), force = false)) {
                is EnqueueResult.AlreadyDownloaded -> {
                    pendingChoice = choice
                    val dialog = HomeDialog.AlreadyDownloaded(blocked.itemId, isArchive = info.archiveType != null)
                    state.update { it.copy(formatSheet = null, dialog = dialog) }
                }
                EnqueueResult.NotEnoughSpace -> state.update {
                    it.copy(formatSheet = it.formatSheet?.copy(notEnoughSpace = true, submitting = false))
                }
                else -> proceedAfterChecks(choice, force = false)
            }
        }
    }

    /** Last steps of adding a download: storage permission (API 26-28), then enqueue. */
    private fun proceedAfterChecks(choice: FormatChoice, force: Boolean) {
        if (permissionChecker.isStoragePermissionMissing()) {
            pendingChoice = choice
            state.update { it.copy(formatSheet = null) }
            sendEffect(HomeEffect.RequestStoragePermission)
            return
        }
        enqueue(choice, force = force, initialError = null)
    }

    private fun onStoragePermissionResult(granted: Boolean) {
        val choice = pendingChoice ?: return
        viewModelScope.launch { preferencesRepository.setStoragePermissionAsked() }
        // Duplicate / space checks already passed before asking. Denied: the item still goes to the list,
        // as failed with "Open settings".
        enqueue(choice, force = true, initialError = if (granted) null else ErrorCode.STORAGE_PERMISSION_DENIED)
    }

    private fun enqueue(choice: FormatChoice, force: Boolean, initialError: ErrorCode?) {
        val info = media ?: return
        val valid = link ?: return
        viewModelScope.launch {
            var failure = ErrorCode.UNKNOWN
            val result = try {
                enqueueDownload(info, valid, choice, estimateFor(choice), force, initialError)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FdvException) {
                failure = e.code // already logged by EnqueueDownloadUseCase
                null
            } catch (e: Exception) {
                null
            }
            pendingChoice = null
            when (result) {
                is EnqueueResult.Enqueued -> onEnqueued()
                is EnqueueResult.AlreadyDownloaded -> {
                    pendingChoice = choice
                    val dialog = HomeDialog.AlreadyDownloaded(result.itemId, isArchive = info.archiveType != null)
                    state.update { it.copy(formatSheet = null, dialog = dialog) }
                }
                EnqueueResult.NotEnoughSpace -> state.update {
                    it.copy(formatSheet = it.formatSheet?.copy(notEnoughSpace = true, submitting = false))
                }
                null -> {
                    // The sheet stays usable and the user gets one sentence instead of silence.
                    state.update { it.copy(formatSheet = it.formatSheet?.copy(submitting = false)) }
                    sendEffect(HomeEffect.ShowMessage(HomeMessage.Error(failure)))
                }
            }
        }
    }

    private suspend fun onEnqueued() {
        // Clear the field and the preview after adding (see class doc).
        clear()
        sendEffect(HomeEffect.ShowMessage(HomeMessage.Added))
        val prefs = preferencesRepository.preferences.first()
        if (permissionChecker.isNotificationPermissionMissing() && !prefs.notificationPermissionAsked) {
            preferencesRepository.setNotificationPermissionAsked()
            sendEffect(HomeEffect.RequestNotificationPermission)
        }
    }

    private fun openExisting() {
        val dialog = state.value.dialog as? HomeDialog.AlreadyDownloaded ?: return
        state.update { it.copy(dialog = null) }
        pendingChoice = null
        viewModelScope.launch {
            val item = downloadRepository.get(dialog.itemId)
            val uri = item?.contentUri
            if (uri == null || item.fileMissing || !downloadRepository.fileExists(item.id)) {
                // Removed from history or file deleted meanwhile. The preview stays, so "Download"
                // works again: the duplicate check only matches files that still exist.
                sendEffect(HomeEffect.ShowMessage(HomeMessage.FileMissing))
            } else {
                sendEffect(HomeEffect.OpenFile(uri, item.mimeType ?: DEFAULT_MIME))
            }
        }
    }

    private fun sendEffect(effect: HomeEffect) {
        _effects.trySend(effect)
    }

    private companion object {
        const val KEY_INPUT = "home_input"
        const val DEFAULT_MIME = "video/*"
    }
}
