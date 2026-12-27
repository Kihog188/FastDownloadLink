package com.fdv.videodownloader.feature.home.ui.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.tooling.preview.Preview
import com.fdv.videodownloader.core.common.ui.Formatters
import com.fdv.videodownloader.core.designsystem.component.FdvCheckAllRow
import com.fdv.videodownloader.core.designsystem.component.FdvCheckRow
import com.fdv.videodownloader.core.designsystem.component.FdvPrimaryButton
import com.fdv.videodownloader.core.designsystem.component.FdvTopBar
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews
import com.fdv.videodownloader.core.designsystem.util.currentLocale
import com.fdv.videodownloader.feature.home.R
import com.fdv.videodownloader.core.common.R as CommonR

/**
 * File picker of a multi-file list: top bar with the list title, fixed "Select all" row with the counter,
 * scrolling file rows, fixed primary "Download" at the bottom. Pure: state in, events out.
 * Back is handled by navigation, so it is a callback rather than an event.
 */
@Composable
fun FilePickerScreen(
    uiState: FilePickerUiState,
    onEvent: (FilePickerEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = currentLocale()
    val downloadedLabel = stringResource(R.string.home_picker_downloaded)
    val unavailableLabel = stringResource(R.string.home_picker_unavailable)
    val listState = rememberLazyListState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .testTag(FilePickerTestTags.SCREEN),
    ) {
        FdvTopBar(
            title = uiState.listTitle,
            onBack = onBack,
            backContentDescription = stringResource(R.string.home_cd_back),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            // Nothing to count before the rows are built (first frame only).
            if (uiState.totalCount > 0) {
                FdvCheckAllRow(
                    label = stringResource(R.string.home_picker_select_all),
                    state = uiState.selectAll.toToggleableState(),
                    onClick = { onEvent(FilePickerEvent.ToggleAll) },
                    value = stringResource(
                        R.string.home_picker_selected_count,
                        uiState.selectedCount,
                        uiState.totalCount,
                    ),
                    contentDescription = stringResource(
                        R.string.home_picker_cd_selected_count,
                        uiState.selectedCount,
                        uiState.totalCount,
                    ),
                    modifier = Modifier.testTag(FilePickerTestTags.SELECT_ALL),
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag(FilePickerTestTags.LIST),
            ) {
                items(items = uiState.files, key = { it.id }) { item ->
                    // "163 MB", "97.4 MB · Downloaded", "2.1 GB · Unavailable".
                    val valueParts = listOfNotNull(
                        item.sizeBytes?.let { Formatters.formatBytes(it, locale) },
                        when {
                            !item.available -> unavailableLabel
                            item.downloaded -> downloadedLabel
                            else -> null
                        },
                    )
                    FdvCheckRow(
                        title = item.title,
                        checked = item.selected && item.available,
                        onCheckedChange = { onEvent(FilePickerEvent.ToggleFile(item.id)) },
                        value = valueParts.joinToString(VALUE_SEPARATOR).ifEmpty { null },
                        contentDescription = (listOf(item.title) + valueParts).joinToString(CD_SEPARATOR),
                        enabled = item.available,
                        // Parts of one archive differ only at the end of the name, so it is never cut.
                        titleMaxLines = if (item.isArchive) Int.MAX_VALUE else VIDEO_TITLE_MAX_LINES,
                        modifier = Modifier.testTag(FilePickerTestTags.file(item.id)),
                    )
                }
            }
            BottomArea(
                notEnoughSpace = uiState.notEnoughSpace,
                enabled = uiState.selectedCount > 0,
                // Keep the enabled look while adding (no flash, no spinner); repeated taps are dropped.
                onDownload = { if (uiState.canDownload) onEvent(FilePickerEvent.Download) },
            )
        }
    }
}

@Composable
private fun BottomArea(
    notEnoughSpace: Boolean,
    enabled: Boolean,
    onDownload: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = FdvSpacing.space4, end = FdvSpacing.space4, top = FdvSpacing.space2),
    ) {
        if (notEnoughSpace) {
            Text(
                text = stringResource(CommonR.string.error_no_space),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(FilePickerTestTags.NO_SPACE),
            )
            Spacer(Modifier.height(FdvSpacing.space2))
        }
        FdvPrimaryButton(
            text = stringResource(R.string.home_action_start_download),
            onClick = onDownload,
            enabled = enabled,
            modifier = Modifier.testTag(FilePickerTestTags.DOWNLOAD),
        )
        Spacer(Modifier.height(FdvSpacing.space4))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

private fun SelectAllState.toToggleableState(): ToggleableState = when (this) {
    SelectAllState.OFF -> ToggleableState.Off
    SelectAllState.INDETERMINATE -> ToggleableState.Indeterminate
    SelectAllState.ON -> ToggleableState.On
}

private const val VIDEO_TITLE_MAX_LINES = 2
private const val VALUE_SEPARATOR = " · "
private const val CD_SEPARATOR = ", "

/** Test tags for Compose UI tests. The back arrow is FdvTopBar's "top_bar_back". */
object FilePickerTestTags {
    const val SCREEN = "picker_screen"
    const val SELECT_ALL = "picker_select_all"
    const val LIST = "picker_list"
    const val FILE_PREFIX = "picker_file_"
    const val NO_SPACE = "picker_no_space"
    const val DOWNLOAD = "picker_download"

    fun file(id: String): String = FILE_PREFIX + id
}

// --- Previews ------------------------------------------------------------------------------------

private val sampleFiles = listOf(
    PickerFileUi("a1", "01.01 Sample clip (A)", 163_000_000, downloaded = false, selected = false),
    PickerFileUi("a2", "01.02 Sample clip (B)", 142_000_000, downloaded = false, selected = false),
    PickerFileUi("a3", "01.03 Sample clip (C)", 97_400_000, downloaded = true, selected = false),
    PickerFileUi(
        "a4",
        "01.04 Sample clip (D) – Full version with alternate ending and extra scenes",
        171_000_000,
        downloaded = false,
        selected = false,
    ),
    PickerFileUi("a5", "Very_Long_Name_Without_Spaces_Episode_01_1080p_Final_Release", 88_100_000, false, false),
    PickerFileUi("a6", "01.05 Sample clip (E)", 120_000_000, downloaded = false, selected = false),
    PickerFileUi("a7", "01.06 Sample clip (F)", 133_000_000, downloaded = false, selected = false),
    PickerFileUi("a8", "01.07 Sample clip (G)", 151_000_000, downloaded = true, selected = false),
)

private val sampleState = FilePickerUiState(
    listTitle = "Sample list 2024",
    files = sampleFiles,
)

@FdvPreviews
@Composable
private fun FilePickerOpenedPreview() = FdvPreviewSurface {
    FilePickerScreen(uiState = sampleState, onEvent = {}, onBack = {})
}

@FdvPreviews
@Composable
private fun FilePickerPartialPreview() = FdvPreviewSurface {
    FilePickerScreen(
        uiState = sampleState.copy(
            files = sampleFiles.mapIndexed { i, f -> f.copy(selected = i % 3 == 0) },
        ),
        onEvent = {},
        onBack = {},
    )
}

@FdvPreviews
@Composable
private fun FilePickerAllSelectedPreview() = FdvPreviewSurface {
    FilePickerScreen(
        uiState = sampleState.copy(files = sampleFiles.map { it.copy(selected = true) }),
        onEvent = {},
        onBack = {},
    )
}

@FdvPreviews
@Composable
private fun FilePickerNoSpacePreview() = FdvPreviewSurface {
    FilePickerScreen(
        uiState = sampleState.copy(
            files = sampleFiles.map { it.copy(selected = true) },
            notEnoughSpace = true,
        ),
        onEvent = {},
        onBack = {},
    )
}

/** Videos and archives together; one archive part cannot be downloaded. */
private val sampleMixedState = FilePickerUiState(
    listTitle = "Sample collection",
    files = listOf(
        PickerFileUi("b1", "Sample clip 01", 163_000_000, downloaded = false, selected = true),
        PickerFileUi("b2", "Sample archive.zip", 1_800_000_000, downloaded = false, selected = true, isArchive = true),
        PickerFileUi("b3", "Sample files.part1.rar", 2_100_000_000, downloaded = true, selected = false, isArchive = true),
        PickerFileUi(
            "b4", "Sample files.part2.rar", 2_100_000_000,
            downloaded = false, selected = false, isArchive = true, available = false,
        ),
        PickerFileUi(
            "b5",
            "Sample files with a long descriptive name that needs more than two lines on a small phone.part03.rar",
            640_000_000,
            downloaded = false, selected = true, isArchive = true,
        ),
    ),
)

@FdvPreviews
@Composable
private fun FilePickerMixedPreview() = FdvPreviewSurface {
    FilePickerScreen(uiState = sampleMixedState, onEvent = {}, onBack = {})
}

@Preview(name = "Mixed, font 200%", showBackground = true, widthDp = 360, heightDp = 640, fontScale = 2f)
@Composable
private fun FilePickerMixedLargeFontPreview() = FdvPreviewSurface {
    FilePickerScreen(uiState = sampleMixedState, onEvent = {}, onBack = {})
}

/** Before the rows are built: title only, disabled button. */
@FdvPreviews
@Composable
private fun FilePickerLoadingPreview() = FdvPreviewSurface {
    FilePickerScreen(uiState = FilePickerUiState(listTitle = sampleState.listTitle), onEvent = {}, onBack = {})
}

@Preview(name = "Font 200%", showBackground = true, widthDp = 360, heightDp = 640, fontScale = 2f)
@Composable
private fun FilePickerLargeFontPreview() = FdvPreviewSurface {
    FilePickerScreen(
        uiState = sampleState.copy(files = sampleFiles.mapIndexed { i, f -> f.copy(selected = i < 2) }),
        onEvent = {},
        onBack = {},
    )
}
