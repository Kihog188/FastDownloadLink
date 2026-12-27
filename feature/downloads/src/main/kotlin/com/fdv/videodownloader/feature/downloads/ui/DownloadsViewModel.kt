package com.fdv.videodownloader.feature.downloads.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fdv.videodownloader.core.common.PermissionChecker
import com.fdv.videodownloader.core.data.repository.DeleteResult
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.ActiveDownload
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.feature.downloads.navigation.DownloadsDestination
import com.fdv.videodownloader.feature.downloads.navigation.DownloadsStartTab
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Downloads screen, tabs Active / Completed.
 *
 * The screen always
 * opens on the Active tab (also when it is empty). Only an explicit `DownloadsStartTab.COMPLETED` or the tab
 * restored from SavedStateHandle opens Completed.
 */
@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: DownloadRepository,
    private val scheduler: DownloadScheduler,
    private val updateEngine: UpdateEngineUseCase,
    engineRepository: EngineRepository,
    private val permissionChecker: PermissionChecker,
    private val clock: Clock,
) : ViewModel() {

    private data class Local(
        val tab: DownloadsTab,
        val notificationsDisabled: Boolean = false,
        val storagePermissionMissing: Boolean = false,
        val focusedItemId: Long? = null,
        val dialog: DownloadsDialog? = null,
    )

    private val local: MutableStateFlow<Local>

    init {
        val args = readDestination(savedStateHandle)
        val savedTab = savedStateHandle.get<String>(KEY_TAB)?.let { name -> DownloadsTab.entries.firstOrNull { it.name == name } }
        val initialTab = savedTab ?: if (args.startTab == DownloadsStartTab.COMPLETED) DownloadsTab.COMPLETED else DownloadsTab.ACTIVE
        val focus = args.focusItemId.takeIf {
            it != DownloadsDestination.NO_ITEM && savedStateHandle.get<Boolean>(KEY_FOCUS_CONSUMED) != true
        }
        local = MutableStateFlow(
            Local(
                tab = initialTab,
                notificationsDisabled = permissionChecker.isNotificationPermissionMissing(),
                storagePermissionMissing = permissionChecker.isStoragePermissionMissing(),
                focusedItemId = focus,
            ),
        )
    }

    val uiState: StateFlow<DownloadsUiState> = combine(
        repository.observeActive(),
        repository.observeCompleted(),
        engineRepository.updateState,
        local,
    ) { active, completed, update, l ->
        DownloadsUiState(
            tab = l.tab,
            isLoading = false,
            active = active.map { it.toUi(update, l.storagePermissionMissing) },
            completedGroups = group(completed),
            notificationsDisabled = l.notificationsDisabled,
            focusedItemId = l.focusedItemId,
            dialog = l.dialog,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DownloadsUiState(tab = local.value.tab, isLoading = true),
    )

    private val _effects = Channel<DownloadsEffect>(Channel.BUFFERED)
    val effects: Flow<DownloadsEffect> = _effects.receiveAsFlow()

    /** Item whose file deletion waits for the system consent dialog (Android 10+). */
    private var pendingDeleteId: Long?
        get() = savedStateHandle[KEY_PENDING_DELETE]
        set(value) {
            savedStateHandle[KEY_PENDING_DELETE] = value
        }

    fun onEvent(event: DownloadsEvent) {
        when (event) {
            DownloadsEvent.ScreenResumed -> onResumed()
            is DownloadsEvent.SelectTab -> {
                savedStateHandle[KEY_TAB] = event.tab.name
                local.update { it.copy(tab = event.tab) }
            }
            DownloadsEvent.FocusConsumed -> {
                savedStateHandle[KEY_FOCUS_CONSUMED] = true
                local.update { it.copy(focusedItemId = null) }
            }
            is DownloadsEvent.Cancel -> viewModelScope.launch { scheduler.cancel(event.id) }
            is DownloadsEvent.Remove -> viewModelScope.launch { repository.removeFromList(event.id) }
            is DownloadsEvent.InlineActionClicked -> onInlineAction(event.id, event.action)
            is DownloadsEvent.OpenItem -> openItem(event.id)
            is DownloadsEvent.Share -> withItem(event.id) { item ->
                val uri = item.contentUri ?: return@withItem
                send(DownloadsEffect.ShareFile(uri, item.mimeType ?: DEFAULT_MIME))
            }
            is DownloadsEvent.CopyLink -> withItem(event.id) { send(DownloadsEffect.CopyToClipboard(it.sourceUrl)) }
            is DownloadsEvent.RequestDelete -> local.update { it.copy(dialog = DownloadsDialog.ConfirmDelete(event.id)) }
            is DownloadsEvent.SetDeleteFile -> local.update { l ->
                val d = l.dialog as? DownloadsDialog.ConfirmDelete ?: return@update l
                l.copy(dialog = d.copy(alsoDeleteFile = event.alsoDeleteFile))
            }
            DownloadsEvent.ConfirmDelete -> confirmDelete()
            is DownloadsEvent.Redownload -> {
                local.update { it.copy(dialog = null) }
                viewModelScope.launch {
                    repository.requeue(event.id)
                    scheduler.start()
                    send(DownloadsEffect.ShowMessage(DownloadsMessage.Added))
                }
            }
            is DownloadsEvent.RemoveFromHistory -> {
                local.update { it.copy(dialog = null) }
                viewModelScope.launch { repository.deleteHistory(event.id, alsoDeleteFile = false) }
            }
            DownloadsEvent.DismissDialog -> local.update { it.copy(dialog = null) }
            DownloadsEvent.EnableNotifications -> send(DownloadsEffect.OpenNotificationSettings)
            is DownloadsEvent.DeleteConsentResult -> onDeleteConsent(event.granted)
        }
    }

    private fun onResumed() {
        local.update {
            it.copy(
                notificationsDisabled = permissionChecker.isNotificationPermissionMissing(),
                storagePermissionMissing = permissionChecker.isStoragePermissionMissing(),
            )
        }
        viewModelScope.launch { repository.refreshFileAvailability() }
    }

    private fun onInlineAction(id: Long, action: InlineAction) {
        when (action) {
            InlineAction.RETRY, InlineAction.DOWNLOAD_AGAIN -> viewModelScope.launch {
                repository.requeue(id)
                scheduler.start()
            }
            InlineAction.UPDATE_ENGINE -> viewModelScope.launch {
                val message = when (val outcome = updateEngine()) {
                    EngineUpdateOutcome.Busy -> DownloadsMessage.EngineBusy
                    is EngineUpdateOutcome.Done -> when (val s = outcome.state) {
                        is EngineUpdateState.Updated -> DownloadsMessage.EngineUpdated(s.version)
                        EngineUpdateState.UpToDate -> DownloadsMessage.EngineUpToDate
                        else -> DownloadsMessage.EngineUpdateFailed
                    }
                }
                send(DownloadsEffect.ShowMessage(message))
            }
            InlineAction.UPDATING_ENGINE -> Unit
            InlineAction.OPEN_SETTINGS -> send(DownloadsEffect.OpenAppSettings)
        }
    }

    private fun openItem(id: Long) = withItem(id) { item ->
        val uri = item.contentUri
        if (uri == null || item.fileMissing || !repository.fileExists(id)) {
            local.update { it.copy(dialog = DownloadsDialog.FileMissing(id)) }
        } else {
            send(DownloadsEffect.OpenFile(uri, item.mimeType ?: DEFAULT_MIME))
        }
    }

    private fun confirmDelete() {
        val dialog = local.value.dialog as? DownloadsDialog.ConfirmDelete ?: return
        local.update { it.copy(dialog = null) }
        viewModelScope.launch {
            when (val result = repository.deleteHistory(dialog.itemId, dialog.alsoDeleteFile)) {
                DeleteResult.Done, DeleteResult.Failed -> Unit // no snackbar on delete
                is DeleteResult.NeedsUserConsent -> {
                    pendingDeleteId = dialog.itemId
                    send(DownloadsEffect.RequestDeleteConsent(result.intentSender))
                }
            }
        }
    }

    private fun onDeleteConsent(granted: Boolean) {
        val id = pendingDeleteId ?: return
        pendingDeleteId = null
        // The system already deleted the file; only the history row is left.
        if (granted) viewModelScope.launch { repository.deleteHistory(id, alsoDeleteFile = false) }
    }

    private fun withItem(id: Long, block: suspend (DownloadItem) -> Unit) {
        viewModelScope.launch { repository.get(id)?.let { block(it) } }
    }

    private fun send(effect: DownloadsEffect) {
        _effects.trySend(effect)
    }

    // --- Mapping -------------------------------------------------------------------------------

    private fun ActiveDownload.toUi(update: EngineUpdateState, storageMissing: Boolean): ActiveItemUi {
        val downloading = item.status == DownloadStatus.DOWNLOADING
        val determinate = downloading || item.status == DownloadStatus.CONVERTING
        return ActiveItemUi(
            id = item.id,
            title = item.title,
            platform = item.platform,
            thumbnailUrl = item.thumbnailUrl,
            choice = item.choice,
            status = item.status,
            progress = if (determinate) progress?.fraction else null,
            bytesPerSecond = if (downloading) progress?.bytesPerSecond else null,
            etaSeconds = if (downloading) progress?.etaSeconds else null,
            errorCode = if (item.status == DownloadStatus.FAILED) item.errorCode ?: ErrorCode.UNKNOWN else null,
            inlineAction = inlineAction(item, update, storageMissing),
            archiveType = item.archiveType,
        )
    }

    private fun group(completed: List<DownloadItem>): List<CompletedGroup> {
        val zone = clock.zone
        val today = LocalDate.now(clock)
        return completed
            .groupBy { Instant.ofEpochMilli(it.completedAt ?: it.createdAt).atZone(zone).toLocalDate() }
            .map { (date, items) ->
                val label = when (date) {
                    today -> DayLabel.Today
                    today.minusDays(1) -> DayLabel.Yesterday
                    else -> DayLabel.Date(date.atStartOfDay(zone).toInstant().toEpochMilli())
                }
                CompletedGroup(
                    day = label,
                    items = items.map {
                        CompletedItemUi(
                            id = it.id,
                            title = it.title,
                            platform = it.platform,
                            thumbnailUrl = it.thumbnailUrl,
                            choice = it.choice,
                            fileSizeBytes = it.fileSizeBytes,
                            fileMissing = it.fileMissing,
                            archiveType = it.archiveType,
                        )
                    },
                )
            }
    }

    companion object {
        private const val KEY_TAB = "downloads_tab"
        private const val KEY_FOCUS_CONSUMED = "downloads_focus_consumed"
        private const val KEY_PENDING_DELETE = "downloads_pending_delete"
        private const val DEFAULT_MIME = "video/*"

        /**
         * One inline button per stopped row. FAILED follows the same rules as Home:
         * codes that cannot succeed on a retry (login, private, geo, DRM, live, unsupported) get no
         * button, only the trailing close. A FAILED row without a code counts as UNKNOWN (Retry).
         */
        internal fun inlineAction(item: DownloadItem, update: EngineUpdateState, storageMissing: Boolean): InlineAction? =
            when (item.status) {
                DownloadStatus.QUEUED,
                DownloadStatus.DOWNLOADING,
                DownloadStatus.PROCESSING,
                DownloadStatus.CONVERTING,
                DownloadStatus.COMPLETED,
                -> null
                DownloadStatus.INTERRUPTED -> InlineAction.RETRY
                DownloadStatus.CANCELED -> InlineAction.DOWNLOAD_AGAIN
                DownloadStatus.FAILED -> when (item.errorCode) {
                    ErrorCode.EXTRACTOR_ERROR -> when (update) {
                        EngineUpdateState.InProgress -> InlineAction.UPDATING_ENGINE
                        is EngineUpdateState.Updated, EngineUpdateState.UpToDate -> InlineAction.RETRY
                        else -> InlineAction.UPDATE_ENGINE
                    }
                    ErrorCode.STORAGE_PERMISSION_DENIED -> if (storageMissing) InlineAction.OPEN_SETTINGS else InlineAction.RETRY
                    else -> if ((item.errorCode ?: ErrorCode.UNKNOWN).retryable) InlineAction.RETRY else null
                }
            }

        /**
         * Route args without `toRoute()` (needs Android Bundle internals, not available in JVM unit tests).
         * Type-safe navigation stores each property under its name: enums as the enum value, Long as Long.
         */
        internal fun readDestination(handle: SavedStateHandle): DownloadsDestination {
            val tab = when (val raw = handle.get<Any?>("startTab")) {
                is DownloadsStartTab -> raw
                is String -> DownloadsStartTab.entries.firstOrNull { it.name == raw }
                else -> null
            } ?: DownloadsStartTab.AUTO
            val focus = (handle.get<Any?>("focusItemId") as? Number)?.toLong() ?: DownloadsDestination.NO_ITEM
            return DownloadsDestination(tab, focus)
        }
    }
}
