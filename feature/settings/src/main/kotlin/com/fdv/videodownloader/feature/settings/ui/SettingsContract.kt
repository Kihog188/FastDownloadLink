package com.fdv.videodownloader.feature.settings.ui

import androidx.compose.runtime.Immutable
import com.fdv.videodownloader.core.model.EngineUpdateState

// Presentation contract for Settings, Licenses and License detail.
// Rows show label + value only. No copyright notice, no description lines.

@Immutable
data class SettingsUiState(
    /** null = still reading. */
    val engineVersion: String? = null,
    /** InProgress -> value line "Checking…" + 20dp spinner in place of the button. */
    val engineUpdate: EngineUpdateState = EngineUpdateState.Idle,
    val appVersion: String = "",
)

sealed interface SettingsEvent {
    data object UpdateEngine : SettingsEvent
    data object OpenSourceCode : SettingsEvent
    data object OpenLicenses : SettingsEvent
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
