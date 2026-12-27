package com.fdv.videodownloader.feature.home.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.fdv.videodownloader.core.common.ui.Formatters
import com.fdv.videodownloader.core.designsystem.component.FdvGroupTitle
import com.fdv.videodownloader.core.designsystem.component.FdvPrimaryButton
import com.fdv.videodownloader.core.designsystem.component.FdvRadioOptionRow
import com.fdv.videodownloader.core.designsystem.component.FdvSheet
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews
import com.fdv.videodownloader.core.designsystem.util.currentLocale
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.FormatOption
import com.fdv.videodownloader.feature.home.R
import com.fdv.videodownloader.core.common.R as CommonR

/** Format bottom sheet. No title, no video name, no codec details. */
@Composable
internal fun FormatSheet(
    state: FormatSheetState,
    onEvent: (HomeEvent) -> Unit,
) {
    FdvSheet(
        onDismissRequest = { onEvent(HomeEvent.DismissSheet) },
        modifier = Modifier.testTag(HomeTestTags.FORMAT_SHEET),
    ) {
        FormatSheetContent(state = state, onEvent = onEvent)
    }
}

@Composable
internal fun FormatSheetContent(
    state: FormatSheetState,
    onEvent: (HomeEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = currentLocale()
    Column(modifier = modifier.fillMaxWidth()) {
        // Long lists scroll inside the sheet; the button always stays at the bottom.
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            state.fileOption?.let { option ->
                OptionRow(option, state, onEvent, locale)
            }
            if (state.videoOptions.isNotEmpty()) {
                FdvGroupTitle(text = stringResource(R.string.home_format_group_video))
                state.videoOptions.forEach { option ->
                    OptionRow(option, state, onEvent, locale)
                }
            }
            if (state.audioOptions.isNotEmpty()) {
                FdvGroupTitle(text = stringResource(R.string.home_format_group_audio))
                state.audioOptions.forEach { option ->
                    OptionRow(option, state, onEvent, locale)
                }
            }
        }
        Spacer(Modifier.height(FdvSpacing.space2))
        if (state.notEnoughSpace) {
            Text(
                text = stringResource(CommonR.string.error_no_space),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(horizontal = FdvSpacing.space4)
                    .testTag(HomeTestTags.FORMAT_NO_SPACE),
            )
            Spacer(Modifier.height(FdvSpacing.space2))
        }
        FdvPrimaryButton(
            text = stringResource(R.string.home_action_start_download),
            onClick = { onEvent(HomeEvent.ConfirmDownload) },
            enabled = !state.submitting,
            modifier = Modifier
                .padding(horizontal = FdvSpacing.space4)
                .testTag(HomeTestTags.FORMAT_CONFIRM),
        )
        Spacer(Modifier.height(FdvSpacing.space4))
    }
}

@Composable
private fun OptionRow(
    option: FormatOption,
    state: FormatSheetState,
    onEvent: (HomeEvent) -> Unit,
    locale: java.util.Locale,
) {
    FdvRadioOptionRow(
        label = option.choice.label(),
        selected = option.choice == state.selected,
        onClick = { onEvent(HomeEvent.SelectFormat(option.choice)) },
        // Unknown size: leave the right side empty, no "Unknown".
        value = option.estimatedBytes?.let { Formatters.formatBytes(it, locale) },
        modifier = Modifier.testTag(HomeTestTags.formatOption(option.choice)),
    )
}

// --- Previews ------------------------------------------------------------------------------------

@FdvPreviews
@Composable
private fun FormatSheetPreview() = FdvPreviewSurface {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        FormatSheetContent(state = sampleSheet, onEvent = {})
    }
}

@FdvPreviews
@Composable
private fun FormatSheetNoSpacePreview() = FdvPreviewSurface {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        FormatSheetContent(state = sampleSheet.copy(notEnoughSpace = true), onEvent = {})
    }
}

/** Direct video with a known size: "Original" alone in the video group, audio rows without size. */
private val sampleOriginalVideoSheet = FormatSheetState(
    videoOptions = listOf(FormatOption(FormatChoice.Original, 163_000_000)),
    audioOptions = listOf(
        FormatOption(FormatChoice.Audio(AudioContainer.M4A), null),
        FormatOption(FormatChoice.Audio(AudioContainer.MP3), null),
    ),
    selected = FormatChoice.Original,
)

/** Direct audio file: no video group at all. */
private val sampleOriginalAudioSheet = FormatSheetState(
    videoOptions = emptyList(),
    audioOptions = listOf(FormatOption(FormatChoice.Original, 8_200_000)),
    selected = FormatChoice.Original,
)

/** Archive: one row, no group title. */
private val sampleArchiveSheet = FormatSheetState(
    videoOptions = emptyList(),
    audioOptions = emptyList(),
    selected = FormatChoice.Original,
    fileOption = FormatOption(FormatChoice.Original, 1_800_000_000),
)

@FdvPreviews
@Composable
private fun FormatSheetArchivePreview() = FdvPreviewSurface {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        FormatSheetContent(state = sampleArchiveSheet, onEvent = {})
    }
}

@FdvPreviews
@Composable
private fun FormatSheetOriginalVideoPreview() = FdvPreviewSurface {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        FormatSheetContent(state = sampleOriginalVideoSheet, onEvent = {})
    }
}

@FdvPreviews
@Composable
private fun FormatSheetOriginalAudioPreview() = FdvPreviewSurface {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        FormatSheetContent(state = sampleOriginalAudioSheet, onEvent = {})
    }
}
