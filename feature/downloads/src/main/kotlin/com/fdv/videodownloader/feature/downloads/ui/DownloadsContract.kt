package com.fdv.videodownloader.feature.downloads.ui

import android.content.IntentSender
import androidx.compose.runtime.Immutable
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.Platform

// Presentation contract for the Downloads screen.

enum class DownloadsTab { ACTIVE, COMPLETED }

@Immutable
data class DownloadsUiState(
    /** Resolved initial tab: Active if it has items, otherwise Completed, unless the destination forces one. */
    val tab: DownloadsTab = DownloadsTab.ACTIVE,
    /** True until the first Room emission; UI shows nothing (no spinner) while loading. */
    val isLoading: Boolean = true,
    /** Oldest first. Empty -> "No downloads". */
    val active: List<ActiveItemUi> = emptyList(),
    /** Newest first, grouped by day. Empty -> "No files yet". */
    val completedGroups: List<CompletedGroup> = emptyList(),
    /** "Notifications are off" row with "Turn on" (Android 13+). */
    val notificationsDisabled: Boolean = false,
    /** From a failure notification: scroll to this item once (no highlight). */
    val focusedItemId: Long? = null,
    val dialog: DownloadsDialog? = null,
)

@Immutable
data class ActiveItemUi(
    val id: Long,
    val title: String,
    val platform: Platform,
    val thumbnailUrl: String?,
    val choice: FormatChoice,
    /** Never COMPLETED. May be CONVERTING. */
    val status: DownloadStatus,
    /** 0f..1f when DOWNLOADING or CONVERTING and known; null = indeterminate. PROCESSING is always indeterminate. */
    val progress: Float?,
    /** DOWNLOADING only. */
    val bytesPerSecond: Long?,
    /** DOWNLOADING only. */
    val etaSeconds: Long?,
    /** Set when status == FAILED. */
    val errorCode: ErrorCode?,
    /** At most one inline text button. Computed by the ViewModel. */
    val inlineAction: InlineAction?,
    /** "ZIP", "RAR"...: shown in the thumbnail frame; [title] is then the full file name. null = video/audio. */
    val archiveType: String? = null,
)

/** Inline button of a stopped row. Trailing `close` = cancel (running) or remove (stopped). */
enum class InlineAction {
    RETRY,
    DOWNLOAD_AGAIN,
    UPDATE_ENGINE,
    /** Spinner + "Updating…" instead of a button. */
    UPDATING_ENGINE,
    OPEN_SETTINGS,
}

@Immutable
data class CompletedGroup(
    val day: DayLabel,
    val items: List<CompletedItemUi>,
)

sealed interface DayLabel {
    data object Today : DayLabel
    data object Yesterday : DayLabel
    /** Any other day; UI formats with the locale (adds the year if not the current year). */
    data class Date(val epochMillis: Long) : DayLabel
}

@Immutable
data class CompletedItemUi(
    val id: Long,
    val title: String,
    val platform: Platform,
    val thumbnailUrl: String?,
    val choice: FormatChoice,
    val fileSizeBytes: Long?,
    /** Dimmed row with "File not found"; its menu only has "Copy link" and "Delete". */
    val fileMissing: Boolean,
    /** "ZIP", "RAR"...: shown in the thumbnail frame; [title] is then the full file name. null = video/audio. */
    val archiveType: String? = null,
)

sealed interface DownloadsDialog {
    /** Choices "Remove from history only" (preselected) / "Also delete file". */
    data class ConfirmDelete(val itemId: Long, val alsoDeleteFile: Boolean = false) : DownloadsDialog

    /** Buttons "Remove from history" / "Download again". */
    data class FileMissing(val itemId: Long) : DownloadsDialog
}

sealed interface DownloadsEvent {
    /** ON_RESUME: re-check file availability and notification / storage permission. */
    data object ScreenResumed : DownloadsEvent
    data class SelectTab(val tab: DownloadsTab) : DownloadsEvent
    data object FocusConsumed : DownloadsEvent
    /** Trailing `close` on a QUEUED / DOWNLOADING / PROCESSING / CONVERTING row. No confirmation. */
    data class Cancel(val id: Long) : DownloadsEvent
    /** Trailing `close` on a FAILED / CANCELED / INTERRUPTED row. No confirmation. */
    data class Remove(val id: Long) : DownloadsEvent
    data class InlineActionClicked(val id: Long, val action: InlineAction) : DownloadsEvent
    data class OpenItem(val id: Long) : DownloadsEvent
    data class Share(val id: Long) : DownloadsEvent
    data class CopyLink(val id: Long) : DownloadsEvent
    data class RequestDelete(val id: Long) : DownloadsEvent
    data class SetDeleteFile(val alsoDeleteFile: Boolean) : DownloadsEvent
    data object ConfirmDelete : DownloadsEvent
    /** "Download again" in the File-missing dialog. */
    data class Redownload(val id: Long) : DownloadsEvent
    /** "Remove from history" in the File-missing dialog: closes the dialog and deletes the row (file is gone). */
    data class RemoveFromHistory(val id: Long) : DownloadsEvent
    data object DismissDialog : DownloadsEvent
    data object EnableNotifications : DownloadsEvent
    data class DeleteConsentResult(val granted: Boolean) : DownloadsEvent
}

sealed interface DownloadsEffect {
    data class OpenFile(val contentUri: String, val mimeType: String) : DownloadsEffect
    data class ShareFile(val contentUri: String, val mimeType: String) : DownloadsEffect
    /** UI copies the text to the clipboard, then shows "Copied". */
    data class CopyToClipboard(val text: String) : DownloadsEffect
    /** Android 10+: system confirmation to delete a media file the app no longer owns. */
    data class RequestDeleteConsent(val intentSender: IntentSender) : DownloadsEffect
    data object OpenNotificationSettings : DownloadsEffect
    /** App info page in system settings (STORAGE_PERMISSION_DENIED). */
    data object OpenAppSettings : DownloadsEffect
    data class ShowMessage(val message: DownloadsMessage) : DownloadsEffect
}

sealed interface DownloadsMessage {
    data object Added : DownloadsMessage
    data object Copied : DownloadsMessage
    data object NoAppToOpen : DownloadsMessage
    data class EngineUpdated(val version: String) : DownloadsMessage
    data object EngineUpToDate : DownloadsMessage
    data object EngineUpdateFailed : DownloadsMessage
    data object EngineBusy : DownloadsMessage
}
