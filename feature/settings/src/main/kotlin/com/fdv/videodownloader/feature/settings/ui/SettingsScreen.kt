package com.fdv.videodownloader.feature.settings.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.fdv.videodownloader.core.designsystem.component.FdvRadioOptionRow
import com.fdv.videodownloader.core.designsystem.component.FdvSettingItem
import com.fdv.videodownloader.core.designsystem.component.FdvSheet
import com.fdv.videodownloader.core.designsystem.component.FdvSheetState
import com.fdv.videodownloader.core.designsystem.component.FdvSpinner
import com.fdv.videodownloader.core.designsystem.component.FdvSwitchItem
import com.fdv.videodownloader.core.designsystem.component.FdvTextButton
import com.fdv.videodownloader.core.designsystem.component.FdvTopBar
import com.fdv.videodownloader.core.designsystem.component.rememberFdvSheetState
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews
import com.fdv.videodownloader.core.model.AppLanguage
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.VideoContainer
import com.fdv.videodownloader.feature.settings.R

/**
 * Settings: rows the user can change first, then information. Label + current value or switch only.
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
            // Values not read yet: an empty value keeps the row height, and taps do nothing.
            FdvSettingItem(
                label = stringResource(R.string.settings_language),
                value = uiState.language?.label().orEmpty(),
                onClick = uiState.language?.let { { onEvent(SettingsEvent.OpenPicker(SettingsPicker.LANGUAGE)) } },
                modifier = Modifier.testTag(SettingsTestTags.LANGUAGE),
            )
            FdvSettingItem(
                label = stringResource(R.string.settings_video_format),
                value = uiState.videoContainer?.label().orEmpty(),
                onClick = uiState.videoContainer?.let { { onEvent(SettingsEvent.OpenPicker(SettingsPicker.VIDEO_FORMAT)) } },
                modifier = Modifier.testTag(SettingsTestTags.VIDEO_FORMAT),
            )
            FdvSwitchItem(
                label = stringResource(R.string.settings_auto_convert),
                checked = uiState.autoConvert,
                onCheckedChange = { onEvent(SettingsEvent.SetAutoConvert(it)) },
                modifier = Modifier.testTag(SettingsTestTags.AUTO_CONVERT),
            )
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

    SettingsPickerSheet(uiState = uiState, onEvent = onEvent)
}

/** The sheet named by [SettingsUiState.openPicker]. It slides out by itself when that becomes null. */
@Composable
private fun SettingsPickerSheet(
    uiState: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
) {
    val sheetState = rememberFdvSheetState()
    val currentOnEvent by rememberUpdatedState(onEvent)
    // Follows openPicker, but keeps its last value until the sheet is out of sight.
    var shown by remember { mutableStateOf<SettingsPicker?>(null) }
    // Saved: a rotation while the sheet slides out must not lose the choice.
    var pendingLanguage by rememberSaveable { mutableStateOf<AppLanguage?>(null) }
    LaunchedEffect(pendingLanguage) {
        val language = pendingLanguage ?: return@LaunchedEffect
        // Changing the language redraws the whole app, so the sheet has to be gone first.
        sheetState.hide()
        currentOnEvent(SettingsEvent.SelectLanguage(language))
        pendingLanguage = null
    }
    LaunchedEffect(uiState.openPicker) {
        if (uiState.openPicker == null) sheetState.hide()
        shown = uiState.openPicker
    }

    when (shown) {
        SettingsPicker.LANGUAGE -> OptionSheet(
            title = stringResource(R.string.settings_language),
            options = AppLanguage.entries,
            current = uiState.language,
            optionLabel = { it.label() },
            optionTag = SettingsTestTags::languageOption,
            sheetState = sheetState,
            onDismiss = { onEvent(SettingsEvent.DismissPicker) },
            onSelect = { pendingLanguage = it },
            modifier = Modifier.testTag(SettingsTestTags.LANGUAGE_SHEET),
        )
        SettingsPicker.VIDEO_FORMAT -> OptionSheet(
            title = stringResource(R.string.settings_video_format),
            options = VideoContainer.entries,
            current = uiState.videoContainer,
            optionLabel = { it.label() },
            optionTag = SettingsTestTags::videoFormatOption,
            sheetState = sheetState,
            onDismiss = { onEvent(SettingsEvent.DismissPicker) },
            onSelect = { onEvent(SettingsEvent.SelectVideoContainer(it)) },
            modifier = Modifier.testTag(SettingsTestTags.VIDEO_FORMAT_SHEET),
        )
        null -> Unit
    }
}

/** Radio sheet where one tap picks and closes. [title] is only announced, not shown. */
@Composable
private fun <T : Any> OptionSheet(
    title: String,
    options: List<T>,
    current: T?,
    optionLabel: @Composable (T) -> String,
    optionTag: (T) -> String,
    sheetState: FdvSheetState,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Moves the radio at once, before the stored value changes.
    var picked by remember { mutableStateOf<T?>(null) }
    FdvSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        state = sheetState,
        paneTitle = title,
    ) {
        OptionList(
            options = options,
            selected = picked ?: current,
            optionLabel = optionLabel,
            optionTag = optionTag,
            onClick = { option ->
                // Further taps while the sheet is closing are dropped.
                if (picked == null && !sheetState.isHiddenOrHiding) {
                    picked = option
                    onSelect(option)
                }
            },
        )
    }
}

@Composable
private fun <T : Any> OptionList(
    options: List<T>,
    selected: T?,
    optionLabel: @Composable (T) -> String,
    optionTag: (T) -> String,
    onClick: (T) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .selectableGroup(),
    ) {
        options.forEach { option ->
            FdvRadioOptionRow(
                label = optionLabel(option),
                selected = option == selected,
                onClick = { onClick(option) },
                modifier = Modifier.testTag(optionTag(option)),
            )
        }
        Spacer(Modifier.height(FdvSpacing.space4))
    }
}

@Composable
private fun AppLanguage.label(): String = stringResource(
    when (this) {
        AppLanguage.SYSTEM -> R.string.settings_language_system
        AppLanguage.VIETNAMESE -> R.string.settings_language_vi
        AppLanguage.ENGLISH -> R.string.settings_language_en
    },
)

@Composable
private fun VideoContainer.label(): String = stringResource(
    when (this) {
        VideoContainer.MP4 -> R.string.settings_video_format_mp4
        VideoContainer.MKV -> R.string.settings_video_format_mkv
    },
)

object SettingsTestTags {
    const val SCREEN = "settings_screen"
    const val LANGUAGE = "settings_language"
    const val LANGUAGE_SHEET = "settings_language_sheet"
    const val VIDEO_FORMAT = "settings_video_format"
    const val VIDEO_FORMAT_SHEET = "settings_video_format_sheet"
    const val AUTO_CONVERT = "settings_auto_convert"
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

    /** e.g. "settings_language_option_vietnamese". */
    fun languageOption(language: AppLanguage) = "settings_language_option_${language.name.lowercase()}"

    /** e.g. "settings_video_format_option_mkv". */
    fun videoFormatOption(container: VideoContainer) = "settings_video_format_option_${container.name.lowercase()}"
}

// --- Previews ------------------------------------------------------------------------------------

private val sampleState = SettingsUiState(
    engineVersion = "2026.12.10",
    appVersion = "1.2.0",
    language = AppLanguage.SYSTEM,
    videoContainer = VideoContainer.MP4,
    autoConvert = true,
)

@FdvPreviews
@Composable
private fun SettingsLoadingPreview() = FdvPreviewSurface {
    SettingsScreen(uiState = SettingsUiState(appVersion = "1.2.0"), onEvent = {})
}

@FdvPreviews
@Composable
private fun SettingsContentPreview() = FdvPreviewSurface {
    SettingsScreen(uiState = sampleState, onEvent = {})
}

@Preview(name = "Font 200%", showBackground = true, widthDp = 360, heightDp = 640, fontScale = 2f, locale = "vi")
@Composable
private fun SettingsLargeFontPreview() = FdvPreviewSurface {
    SettingsScreen(uiState = sampleState.copy(videoContainer = VideoContainer.MKV, autoConvert = false), onEvent = {})
}

@FdvPreviews
@Composable
private fun SettingsLanguageOptionsPreview() = FdvPreviewSurface {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        OptionList(
            options = AppLanguage.entries,
            selected = AppLanguage.SYSTEM,
            optionLabel = { it.label() },
            optionTag = SettingsTestTags::languageOption,
            onClick = {},
        )
    }
}

@FdvPreviews
@Composable
private fun SettingsUpdatingPreview() = FdvPreviewSurface {
    SettingsScreen(
        uiState = sampleState.copy(engineUpdate = EngineUpdateState.InProgress),
        onEvent = {},
    )
}
