package com.fdv.videodownloader.feature.settings.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.fdv.videodownloader.core.designsystem.component.FdvSettingItem
import com.fdv.videodownloader.core.designsystem.component.FdvSpinner
import com.fdv.videodownloader.core.designsystem.component.FdvTextButton
import com.fdv.videodownloader.core.designsystem.component.FdvTopBar
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.feature.settings.R

/**
 * Settings: four rows, label + current value only.
 * No groups, no icons, no chevrons, no copyright notice.
 */
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val updating = uiState.engineUpdate == EngineUpdateState.InProgress
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(SettingsTestTags.SCREEN),
    ) {
        FdvTopBar(title = stringResource(R.string.settings_title))
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            FdvSettingItem(
                label = stringResource(R.string.settings_engine),
                // One blocking engine call: "Checking…" for the whole update.
                value = if (updating) stringResource(R.string.settings_engine_checking) else uiState.engineVersion,
                modifier = Modifier.testTag(SettingsTestTags.ENGINE),
                trailing = {
                    if (updating) {
                        // Spinner sits where the button label was.
                        Box(
                            modifier = Modifier
                                .size(FdvSize.primaryButtonHeight)
                                .padding(end = FdvSpacing.space3)
                                .testTag(SettingsTestTags.ENGINE_SPINNER),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            FdvSpinner()
                        }
                    } else {
                        FdvTextButton(
                            text = stringResource(R.string.settings_action_update),
                            onClick = { onEvent(SettingsEvent.UpdateEngine) },
                            modifier = Modifier.testTag(SettingsTestTags.ENGINE_UPDATE),
                        )
                    }
                },
            )
            FdvSettingItem(
                label = stringResource(R.string.settings_version),
                value = uiState.appVersion,
                modifier = Modifier.testTag(SettingsTestTags.VERSION),
            )
            FdvSettingItem(
                label = stringResource(R.string.settings_source),
                onClick = { onEvent(SettingsEvent.OpenSourceCode) },
                modifier = Modifier.testTag(SettingsTestTags.SOURCE),
            )
            FdvSettingItem(
                label = stringResource(R.string.settings_licenses),
                onClick = { onEvent(SettingsEvent.OpenLicenses) },
                modifier = Modifier.testTag(SettingsTestTags.LICENSES),
            )
        }
    }
}

object SettingsTestTags {
    const val SCREEN = "settings_screen"
    const val ENGINE = "settings_engine"
    const val ENGINE_UPDATE = "settings_engine_update"
    const val ENGINE_SPINNER = "settings_engine_spinner"
    const val VERSION = "settings_version"
    const val SOURCE = "settings_source"
    const val LICENSES = "settings_licenses"
    const val LICENSES_SCREEN = "licenses_screen"
    const val LICENSES_RIGHTS_NOTICE = "licenses_rights_notice"
    const val LICENSE_DETAIL_SCREEN = "license_detail_screen"
    const val LICENSE_TEXT = "license_text"

    fun license(id: String) = "license_$id"
}

// --- Previews ------------------------------------------------------------------------------------

@FdvPreviews
@Composable
private fun SettingsLoadingPreview() = FdvPreviewSurface {
    SettingsScreen(uiState = SettingsUiState(appVersion = "0.1.0"), onEvent = {})
}

@FdvPreviews
@Composable
private fun SettingsContentPreview() = FdvPreviewSurface {
    SettingsScreen(uiState = SettingsUiState(engineVersion = "2026.12.10", appVersion = "0.1.0"), onEvent = {})
}

@FdvPreviews
@Composable
private fun SettingsUpdatingPreview() = FdvPreviewSurface {
    SettingsScreen(
        uiState = SettingsUiState(
            engineVersion = "2026.12.10",
            engineUpdate = EngineUpdateState.InProgress,
            appVersion = "0.1.0",
        ),
        onEvent = {},
    )
}
