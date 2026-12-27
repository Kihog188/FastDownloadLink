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

    /** One media item: platform page, direct file or one Pixeldrain file. */
    data class Preview(val media: MediaPreview) : HomeResult

    /** Pixeldrain list with >= 2 supported files, at least one of them downloadable. "Download" opens the file picker. */
    data class ListPreview(val list: ListPreviewUi) : HomeResult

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
    /** Known size of the whole file (Pixeldrain). Meta line = uploader · duration · size, each part only when present. */
    val sizeBytes: Long? = null,
    /** "ZIP", "RAR"...: shown in the thumbnail frame; [title] is then the full file name. null = video/audio. */
    val archiveType: String? = null,
)

@Immutable
data class ListPreviewUi(
    val title: String,
    /** First thumbnail in the list; null = [archiveType] or placeholder. */
    val thumbnailUrl: String?,
    /** [fileCount] and [totalBytes] leave out files that cannot be downloaded. */
    val fileCount: Int,
    val totalBytes: Long,
    /** Type of the first archive, set only when no file of the list has a thumbnail. */
    val archiveType: String? = null,
)

@Immutable
data class FormatSheetState(
    /** Either "<height>p" rows descending (<= 1080p), or exactly one Original row, or empty (hide the group header). */
    val videoOptions: List<FormatOption>,
    /** M4A then MP3, or exactly one Original row. */
    val audioOptions: List<FormatOption>,
    val selected: FormatChoice,
    /** "Not enough storage" line above the button; sheet stays open. Cleared when selection changes. */
    val notEnoughSpace: Boolean = false,
    val submitting: Boolean = false,
    /** Archive: the only row ("Original" + size), no group header. [videoOptions] and [audioOptions] are then empty. */
    val fileOption: FormatOption? = null,
)

sealed interface HomeDialog {
    /** Same media and format already downloaded; sheet already closed. Buttons "Open" / "Download again". */
    data class AlreadyDownloaded(
        val itemId: Long,
        /** Selects the "file" wording instead of the "video" one. */
        val isArchive: Boolean = false,
    ) : HomeDialog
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
    /** Primary button "Download" under any preview. For a list preview this opens the file picker instead of the sheet. */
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
    /** The file picker added rows to the queue and closed; forwarded from Home's back-stack entry. */
    data object ListEnqueued : HomeEvent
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
    /** "Download" under a list preview. */
    data class OpenFilePicker(val listId: String) : HomeEffect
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
