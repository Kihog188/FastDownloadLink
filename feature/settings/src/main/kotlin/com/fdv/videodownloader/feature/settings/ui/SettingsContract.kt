package com.fdv.videodownloader.feature.settings.ui

import androidx.compose.runtime.Immutable
import com.fdv.videodownloader.core.model.AppLanguage
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.VideoContainer

// Presentation contract for Settings, Licenses and License detail.
// Rows show label + value only. No copyright notice, no description lines.

/** Bottom sheets of the Settings screen; at most one is open. */
enum class SettingsPicker { LANGUAGE, VIDEO_FORMAT }

@Immutable
data class SettingsUiState(
    /** null = still reading. */
    val engineVersion: String? = null,
    /** InProgress -> value line "Checking…" + 20dp spinner in place of the button. */
    val engineUpdate: EngineUpdateState = EngineUpdateState.Idle,
    val appVersion: String = "",
    /** null = not read yet: keep the row height, ignore taps. Same for the two values below. */
    val language: AppLanguage? = null,
    val videoContainer: VideoContainer? = null,
    /** Re-encode videos the device cannot play. */
    val autoConvert: Boolean? = null,
    /** null = no sheet. */
    val openPicker: SettingsPicker? = null,
)

sealed interface SettingsEvent {
    data object UpdateEngine : SettingsEvent
    data object OpenSourceCode : SettingsEvent
    data object OpenLicenses : SettingsEvent
    data class OpenPicker(val picker: SettingsPicker) : SettingsEvent
    data object DismissPicker : SettingsEvent
    /** Closes the sheet; the current value changes nothing else. Sent after the sheet has finished hiding. */
    data class SelectLanguage(val language: AppLanguage) : SettingsEvent
    /** Closes the sheet; the current value changes nothing else. */
    data class SelectVideoContainer(val container: VideoContainer) : SettingsEvent
    data class SetAutoConvert(val enabled: Boolean) : SettingsEvent
}

sealed interface SettingsEffect {
    data class OpenUrl(val url: String) : SettingsEffect
    data object NavigateToLicenses : SettingsEffect
    data class ShowMessage(val message: SettingsMessage) : SettingsEffect
}

sealed interface SettingsMessage {
    data class EngineUpdated(val version: String) : SettingsMessage
    data object EngineUpToDate : SettingsMessage
    data object EngineUpdateFailed : SettingsMessage
    /** An update was requested while a download is running. */
    data object EngineBusy : SettingsMessage
}

@Immutable
data class LicensesUiState(
    val entries: List<LicenseEntry> = emptyList(),
)

data class LicenseEntry(
    /** Stable id used by LicenseDetailDestination, e.g. "yt-dlp". */
    val id: String,
    val component: String,
    val licenseName: String,
    /** Path inside src/main/assets, e.g. "licenses/yt-dlp.txt". */
    val assetPath: String,
)

sealed interface LicensesEvent {
    data class Open(val id: String) : LicensesEvent
}

@Immutable
data class LicenseDetailUiState(
    val component: String = "",
    /** null = loading from assets. */
    val text: String? = null,
)
