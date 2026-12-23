package com.fdv.videodownloader.feature.home.ui

import androidx.compose.runtime.Immutable
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.FormatOption
import com.fdv.videodownloader.core.model.Platform

// Presentation contract for Home + format sheet, shared by HomeViewModel and HomeScreen.

@Immutable
data class HomeUiState(
    val input: String = "",
    /** Local validation shown on the support line under the field, in `error` color:
     *  only INVALID_URL or PLAYLIST_NOT_SUPPORTED. Cleared as soon as the input changes. */
    val inputError: ErrorCode? = null,
    /** Text label on the support line; null = not detected / empty input. */
    val platform: Platform? = null,
    val result: HomeResult = HomeResult.Idle,
    /** null = bottom sheet hidden. */
    val formatSheet: FormatSheetState? = null,
    val dialog: HomeDialog? = null,
)

sealed interface HomeResult {
    /** Empty state: only the input field, no hints. */
    data object Idle : HomeResult

    /** Skeleton; also shown while the engine is still initializing. No "Download" button. */
    data object Loading : HomeResult

    data class Preview(val media: MediaPreview) : HomeResult

    /** Fetch failure shown in the result area in `onSurface` color. */
    data class Error(
        val code: ErrorCode,
        val actions: ErrorActions,
    ) : HomeResult
}

/** Button row under a Home error. When [updatingEngine] the row is replaced by spinner + "Updating…". */
@Immutable
data class ErrorActions(
    val showUpdateEngine: Boolean,
    val showRetry: Boolean,
    val updatingEngine: Boolean = false,
)

@Immutable
data class MediaPreview(
    val title: String,
    val uploader: String?,
    val thumbnailUrl: String?,
    /** null = hide the duration. UI formats m:ss / h:mm:ss. */
    val durationSeconds: Long?,
)

@Immutable
data class FormatSheetState(
    /** Descending, <= 1080p. Label = "<height>p". */
    val videoOptions: List<FormatOption>,
    /** Always M4A then MP3. */
    val audioOptions: List<FormatOption>,
    val selected: FormatChoice,
    /** "Not enough storage" line above the button; sheet stays open. Cleared when selection changes. */
    val notEnoughSpace: Boolean = false,
    val submitting: Boolean = false,
)

sealed interface HomeDialog {
    /** Same media and format already downloaded; sheet already closed. Buttons "Open" / "Download again". */
    data class AlreadyDownloaded(val itemId: Long) : HomeDialog
}

sealed interface HomeEvent {
    data class InputChanged(val text: String) : HomeEvent
    /** IME Go. */
    data object Submit : HomeEvent
    /** UI reads the clipboard and passes the text in. */
    data class Pasted(val clipboardText: String?) : HomeEvent
    data object ClearInput : HomeEvent
    data object Retry : HomeEvent
    data object UpdateEngine : HomeEvent
    /** Primary button "Download" under the preview. */
    data object OpenFormatSheet : HomeEvent
    data class SelectFormat(val choice: FormatChoice) : HomeEvent
    /** Primary button "Download" inside the sheet. */
    data object ConfirmDownload : HomeEvent
    data object DismissSheet : HomeEvent
    data object ConfirmRedownload : HomeEvent
    data object OpenExisting : HomeEvent
    data object DismissDialog : HomeEvent
    data class StoragePermissionResult(val granted: Boolean) : HomeEvent
    data class NotificationPermissionResult(val granted: Boolean) : HomeEvent
}

sealed interface HomeEffect {
    data class ShowMessage(val message: HomeMessage) : HomeEffect
    /** API 26-28 only, before enqueueing the first download. */
    data object RequestStoragePermission : HomeEffect
    /** API 33+ only, once, after the first successful enqueue. */
    data object RequestNotificationPermission : HomeEffect
    /** Snackbar "View": Downloads, tab Active. */
    data object NavigateToDownloads : HomeEffect
    data class OpenFile(val contentUri: String, val mimeType: String) : HomeEffect
}

sealed interface HomeMessage {
    /** "Added" + action "View". */
    data object Added : HomeMessage
    data object NoLinkFound : HomeMessage
    data class EngineUpdated(val version: String) : HomeMessage
    data object EngineUpToDate : HomeMessage
    data object EngineUpdateFailed : HomeMessage
    data object EngineBusy : HomeMessage
    data object NoAppToOpen : HomeMessage
    /** "Open" in the already-downloaded dialog, but the row or its file is gone. */
    data object FileMissing : HomeMessage
    /** Adding the download failed unexpectedly; one sentence from the error table. */
    data class Error(val code: ErrorCode) : HomeMessage
}
