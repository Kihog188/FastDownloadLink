package com.fdv.videodownloader.feature.home.ui.picker

import androidx.compose.runtime.Immutable
import com.fdv.videodownloader.core.model.ErrorCode

// Presentation contract for the file picker of a Pixeldrain list, shared by FilePickerViewModel and FilePickerScreen.

enum class SelectAllState { OFF, INDETERMINATE, ON }

@Immutable
data class PickerFileUi(
    val id: String,
    /** File name without extension. */
    val title: String,
    val sizeBytes: Long?,
    /** A COMPLETED row with the same file id exists and its file was not found missing. */
    val downloaded: Boolean,
    val selected: Boolean,
)

@Immutable
data class FilePickerUiState(
    val listTitle: String = "",
    /** Source order. */
    val files: List<PickerFileUi> = emptyList(),
    /** "Not enough storage" line above the button. Cleared on any selection change. */
    val notEnoughSpace: Boolean = false,
    /** Insert in progress: the button ignores taps, no spinner. */
    val adding: Boolean = false,
) {
    val totalCount: Int get() = files.size
    val selectedCount: Int get() = files.count { it.selected }
    val selectAll: SelectAllState
        get() = when (selectedCount) {
            0 -> SelectAllState.OFF
            totalCount -> SelectAllState.ON
            else -> SelectAllState.INDETERMINATE
        }
    val canDownload: Boolean get() = selectedCount > 0 && !adding
}

sealed interface FilePickerEvent {
    data class ToggleFile(val id: String) : FilePickerEvent

    /** OFF / INDETERMINATE -> select all; ON -> clear all. */
    data object ToggleAll : FilePickerEvent
    data object Download : FilePickerEvent
    data class StoragePermissionResult(val granted: Boolean) : FilePickerEvent
}

sealed interface FilePickerEffect {
    /** Rows inserted: pop back to Home, which then receives HomeEvent.ListEnqueued. */
    data object Added : FilePickerEffect

    /** The list is no longer in memory (process death): pop back; Home fetches the preview again. */
    data object Close : FilePickerEffect

    /** API 26-28 only. */
    data object RequestStoragePermission : FilePickerEffect

    /** Insert failed unexpectedly; reuse the HomeMessage.Error wording. */
    data class ShowError(val code: ErrorCode) : FilePickerEffect
}
