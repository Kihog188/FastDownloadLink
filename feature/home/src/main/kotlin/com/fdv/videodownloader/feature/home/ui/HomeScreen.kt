package com.fdv.videodownloader.feature.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import com.fdv.videodownloader.core.common.ui.Formatters
import com.fdv.videodownloader.core.common.ui.labelRes
import com.fdv.videodownloader.core.common.ui.messageRes
import com.fdv.videodownloader.core.designsystem.component.FdvDialog
import com.fdv.videodownloader.core.designsystem.component.FdvDialogText
import com.fdv.videodownloader.core.designsystem.component.FdvFileType
import com.fdv.videodownloader.core.designsystem.component.FdvLinkField
import com.fdv.videodownloader.core.designsystem.component.FdvPrimaryButton
import com.fdv.videodownloader.core.designsystem.component.FdvSkeletonBlock
import com.fdv.videodownloader.core.designsystem.component.FdvSpinner
import com.fdv.videodownloader.core.designsystem.component.FdvTextButton
import com.fdv.videodownloader.core.designsystem.component.FdvThumbnail
import com.fdv.videodownloader.core.designsystem.component.FdvTopBar
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.theme.tabular
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews
import com.fdv.videodownloader.core.designsystem.util.currentLocale
import com.fdv.videodownloader.core.designsystem.util.readClipboardText
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.FormatOption
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.feature.home.R
import com.fdv.videodownloader.core.common.R as CommonR

private const val THUMBNAIL_RATIO = 16f / 9f

/**
 * Home: link field, support line, result area, primary "Download".
 * Nothing else on this screen. Pure: state in, events out.
 */
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onEvent: (HomeEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(HomeTestTags.SCREEN),
    ) {
        FdvTopBar(title = stringResource(R.string.home_title))
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FdvSpacing.space4),
        ) {
            Spacer(Modifier.height(FdvSpacing.space4))
            FdvLinkField(
                value = uiState.input,
                onValueChange = { onEvent(HomeEvent.InputChanged(it)) },
                placeholder = stringResource(R.string.home_link_placeholder),
                pasteLabel = stringResource(R.string.home_action_paste),
                clearContentDescription = stringResource(R.string.home_cd_clear_link),
                onPaste = { onEvent(HomeEvent.Pasted(context.readClipboardText())) },
                onClear = {
                    focusManager.clearFocus()
                    onEvent(HomeEvent.ClearInput)
                },
                onGo = {
                    keyboard?.hide()
                    onEvent(HomeEvent.Submit)
                },
                supportText = uiState.inputError?.let { stringResource(it.messageRes()) }
                    ?: uiState.platform?.let { stringResource(it.labelRes()) },
                supportIsError = uiState.inputError != null,
                fieldTestTag = HomeTestTags.LINK_FIELD,
                pasteTestTag = HomeTestTags.PASTE,
                clearTestTag = HomeTestTags.CLEAR,
                supportTestTag = HomeTestTags.SUPPORT_LINE,
            )
            Spacer(Modifier.height(FdvSpacing.space4))
            when (val result = uiState.result) {
                HomeResult.Idle -> Unit
                HomeResult.Loading -> PreviewSkeleton()
                is HomeResult.Preview -> PreviewContent(
                    media = result.media,
                    onDownload = { onEvent(HomeEvent.OpenFormatSheet) },
                )
                // Same event: the ViewModel opens the file picker instead of the format sheet.
                is HomeResult.ListPreview -> ListPreviewContent(
                    list = result.list,
                    onDownload = { onEvent(HomeEvent.OpenFormatSheet) },
                )
                is HomeResult.Error -> ErrorContent(
                    code = result.code,
                    actions = result.actions,
                    onRetry = { onEvent(HomeEvent.Retry) },
                    onUpdateEngine = { onEvent(HomeEvent.UpdateEngine) },
                )
            }
            Spacer(Modifier.height(FdvSpacing.space6))
        }
    }

    uiState.formatSheet?.let { sheet ->
        FormatSheet(state = sheet, onEvent = onEvent)
    }

    when (val dialog = uiState.dialog) {
        is HomeDialog.AlreadyDownloaded -> FdvDialog(
            onDismissRequest = { onEvent(HomeEvent.DismissDialog) },
            confirmText = stringResource(R.string.home_action_download_again),
            onConfirm = { onEvent(HomeEvent.ConfirmRedownload) },
            dismissText = stringResource(R.string.home_action_open),
            onDismiss = { onEvent(HomeEvent.OpenExisting) },
            modifier = Modifier.testTag(HomeTestTags.ALREADY_DOWNLOADED_DIALOG),
            confirmTestTag = HomeTestTags.DIALOG_DOWNLOAD_AGAIN,
            dismissTestTag = HomeTestTags.DIALOG_OPEN,
        ) {
            FdvDialogText(
                stringResource(
                    if (dialog.isArchive) {
                        R.string.home_dialog_already_downloaded_file
                    } else {
                        R.string.home_dialog_already_downloaded
                    },
                ),
            )
        }
        null -> Unit
    }
}

@Composable
private fun PreviewSkeleton() {
    Column(modifier = Modifier.testTag(HomeTestTags.SKELETON)) {
        FdvSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(THUMBNAIL_RATIO),
            shape = MaterialTheme.shapes.medium,
        )
        Spacer(Modifier.height(FdvSpacing.space4))
        FdvSkeletonBlock(
            Modifier
                .fillMaxWidth(0.9f)
                .height(FdvSpacing.space4),
        )
        Spacer(Modifier.height(FdvSpacing.space2))
        FdvSkeletonBlock(
            Modifier
                .fillMaxWidth(0.6f)
                .height(FdvSpacing.space4),
        )
        Spacer(Modifier.height(FdvSpacing.space2))
        FdvSkeletonBlock(
            Modifier
                .fillMaxWidth(0.35f)
                .height(FdvSpacing.space3),
        )
    }
}

@Composable
private fun PreviewContent(
    media: MediaPreview,
    onDownload: () -> Unit,
) {
    val locale = currentLocale()
    // Each part only when present: platform pages show uploader · duration, Pixeldrain files only the size.
    val meta = listOfNotNull(
        media.uploader?.takeIf { it.isNotBlank() },
        media.durationSeconds?.let(Formatters::formatDuration),
        media.sizeBytes?.let { Formatters.formatBytes(it, locale) },
    ).joinToString(META_SEPARATOR)
    PreviewBlock(
        thumbnailUrl = media.thumbnailUrl,
        archiveType = media.archiveType,
        title = media.title,
        meta = meta,
        onDownload = onDownload,
        modifier = Modifier.testTag(HomeTestTags.PREVIEW),
    )
}

@Composable
private fun ListPreviewContent(
    list: ListPreviewUi,
    onDownload: () -> Unit,
) {
    val locale = currentLocale()
    val meta = listOf(
        pluralStringResource(R.plurals.home_list_file_count, list.fileCount, list.fileCount),
        Formatters.formatBytes(list.totalBytes, locale),
    ).joinToString(META_SEPARATOR)
    PreviewBlock(
        thumbnailUrl = list.thumbnailUrl,
        archiveType = list.archiveType,
        title = list.title,
        meta = meta,
        onDownload = onDownload,
        modifier = Modifier.testTag(HomeTestTags.LIST_PREVIEW),
    )
}

/** Thumbnail 16:9 (or the type of an archive), title (max 2 lines), optional meta line, primary "Download". */
@Composable
private fun PreviewBlock(
    thumbnailUrl: String?,
    archiveType: String?,
    title: String,
    meta: String,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier) {
        FdvThumbnail(
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(THUMBNAIL_RATIO),
        ) {
            if (archiveType != null) {
                FdvFileType(text = archiveType, style = MaterialTheme.typography.titleLarge)
            } else if (thumbnailUrl != null) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null, // the title right below says what it is
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(FdvSpacing.space4))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(HomeTestTags.PREVIEW_TITLE),
        )
        if (meta.isNotEmpty()) {
            Spacer(Modifier.height(FdvSpacing.space1))
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(HomeTestTags.PREVIEW_META),
            )
        }
        Spacer(Modifier.height(FdvSpacing.space6))
        FdvPrimaryButton(
            text = stringResource(R.string.home_action_download),
            onClick = onDownload,
            modifier = Modifier.testTag(HomeTestTags.DOWNLOAD_BUTTON),
        )
    }
}

@Composable
private fun ErrorContent(
    code: ErrorCode,
    actions: ErrorActions,
    onRetry: () -> Unit,
    onUpdateEngine: () -> Unit,
) {
    Column(modifier = Modifier.testTag(HomeTestTags.ERROR)) {
        // Fetch errors are not the user's fault: onSurface, no red, no icon.
        Text(
            text = stringResource(code.messageRes()),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(HomeTestTags.ERROR_MESSAGE),
        )
        when {
            actions.updatingEngine -> {
                Spacer(Modifier.height(FdvSpacing.space1))
                UpdatingRow(Modifier.testTag(HomeTestTags.ERROR_UPDATING))
            }
            actions.showRetry || actions.showUpdateEngine -> {
                Spacer(Modifier.height(FdvSpacing.space1))
                // Shift left so the first button's label lines up with the message.
                Row(
                    modifier = Modifier.offset(x = -FdvSpacing.space3),
                    horizontalArrangement = Arrangement.spacedBy(FdvSpacing.space2),
                ) {
                    val update: @Composable () -> Unit = {
                        FdvTextButton(
                            text = stringResource(CommonR.string.action_update_engine),
                            onClick = onUpdateEngine,
                            modifier = Modifier.testTag(HomeTestTags.ERROR_UPDATE),
                        )
                    }
                    val retry: @Composable () -> Unit = {
                        FdvTextButton(
                            text = stringResource(CommonR.string.action_retry),
                            onClick = onRetry,
                            modifier = Modifier.testTag(HomeTestTags.ERROR_RETRY),
                        )
                    }
                    // Button order: EXTRACTOR_ERROR = "Update, Retry"; UNKNOWN = "Retry, Update".
                    if (code == ErrorCode.UNKNOWN) {
                        if (actions.showRetry) retry()
                        if (actions.showUpdateEngine) update()
                    } else {
                        if (actions.showUpdateEngine) update()
                        if (actions.showRetry) retry()
                    }
                }
            }
        }
    }
}

/** Spinner + "Updating…" in place of the button row. */
@Composable
private fun UpdatingRow(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.heightIn(min = FdvSize.primaryButtonHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FdvSpinner()
        Spacer(Modifier.width(FdvSpacing.space3))
        Text(
            text = stringResource(R.string.home_status_updating),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal const val META_SEPARATOR = " · "

/** "1080p", "M4A", "MP3", "Original". */
@Composable
internal fun FormatChoice.label(): String = when (this) {
    FormatChoice.Original -> stringResource(CommonR.string.quality_original)
    is FormatChoice.Video -> stringResource(R.string.home_quality_video, height)
    is FormatChoice.Audio -> when (container) {
        AudioContainer.M4A -> stringResource(R.string.home_format_m4a)
        AudioContainer.MP3 -> stringResource(R.string.home_format_mp3)
    }
}

/** Test tags for Compose UI tests. */
object HomeTestTags {
    const val SCREEN = "home_screen"
    const val LINK_FIELD = "home_link_field"
    const val PASTE = "home_paste"
    const val CLEAR = "home_clear"
    const val SUPPORT_LINE = "home_support_line"
    const val SKELETON = "home_skeleton"
    const val PREVIEW = "home_preview"
    const val LIST_PREVIEW = "home_list_preview"
    const val PREVIEW_TITLE = "home_preview_title"
    const val PREVIEW_META = "home_preview_meta"
    const val DOWNLOAD_BUTTON = "home_download"
    const val ERROR = "home_error"
    const val ERROR_MESSAGE = "home_error_message"
    const val ERROR_RETRY = "home_error_retry"
    const val ERROR_UPDATE = "home_error_update"
    const val ERROR_UPDATING = "home_error_updating"
    const val FORMAT_SHEET = "format_sheet"
    const val FORMAT_OPTION_PREFIX = "format_option_"
    const val FORMAT_NO_SPACE = "format_no_space"
    const val FORMAT_CONFIRM = "format_confirm"
    const val ALREADY_DOWNLOADED_DIALOG = "home_dialog_already_downloaded"
    const val DIALOG_OPEN = "home_dialog_open"
    const val DIALOG_DOWNLOAD_AGAIN = "home_dialog_download_again"

    /** e.g. "format_option_video_1080", "format_option_audio_mp3", "format_option_original". */
    fun formatOption(choice: FormatChoice): String = FORMAT_OPTION_PREFIX + when (choice) {
        FormatChoice.Original -> "original"
        is FormatChoice.Video -> "video_${choice.height}"
        is FormatChoice.Audio -> "audio_${choice.container.name.lowercase()}"
    }
}

// --- Previews ------------------------------------------------------------------------------------

private val sampleMedia = MediaPreview(
    title = "Cách pha cà phê phin tại nhà cho người mới bắt đầu",
    uploader = "Nhật ký nấu ăn",
    thumbnailUrl = null,
    durationSeconds = 768,
)

private val samplePixeldrainFile = MediaPreview(
    title = "01.01 Sample clip (A)",
    uploader = null,
    thumbnailUrl = null,
    durationSeconds = null,
    sizeBytes = 163_000_000,
)

private val sampleArchive = MediaPreview(
    title = "Sample archive.zip",
    uploader = null,
    thumbnailUrl = null,
    durationSeconds = null,
    sizeBytes = 1_800_000_000,
    archiveType = "ZIP",
)

private val sampleList = ListPreviewUi(
    title = "Sample list 2024",
    thumbnailUrl = null,
    fileCount = 116,
    totalBytes = 8_400_000_000,
)

internal val sampleSheet = FormatSheetState(
    videoOptions = listOf(
        FormatOption(FormatChoice.Video(1080), 142_000_000),
        FormatOption(FormatChoice.Video(720), 78_400_000),
        FormatOption(FormatChoice.Video(480), 41_200_000),
        FormatOption(FormatChoice.Video(360), null),
    ),
    audioOptions = listOf(
        FormatOption(FormatChoice.Audio(AudioContainer.M4A), 12_300_000),
        FormatOption(FormatChoice.Audio(AudioContainer.MP3), 18_400_000),
    ),
    selected = FormatChoice.Video(1080),
)

@FdvPreviews
@Composable
private fun HomeEmptyPreview() = FdvPreviewSurface {
    HomeScreen(uiState = HomeUiState(), onEvent = {})
}

@FdvPreviews
@Composable
private fun HomeInvalidLinkPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(input = "video nấu ăn hôm qua", inputError = ErrorCode.INVALID_URL),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeLoadingPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://youtu.be/k3Xb9Qm2LwE",
            platform = Platform.YOUTUBE,
            result = HomeResult.Loading,
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeContentPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://youtu.be/k3Xb9Qm2LwE",
            platform = Platform.YOUTUBE,
            result = HomeResult.Preview(sampleMedia),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeErrorPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://youtu.be/k3Xb9Qm2LwE",
            platform = Platform.YOUTUBE,
            result = HomeResult.Error(
                code = ErrorCode.EXTRACTOR_ERROR,
                actions = ErrorActions(showUpdateEngine = true, showRetry = true),
            ),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeErrorUpdatingPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://youtu.be/k3Xb9Qm2LwE",
            platform = Platform.YOUTUBE,
            result = HomeResult.Error(
                code = ErrorCode.EXTRACTOR_ERROR,
                actions = ErrorActions(showUpdateEngine = true, showRetry = true, updatingEngine = true),
            ),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeAlreadyDownloadedPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://youtu.be/k3Xb9Qm2LwE",
            platform = Platform.YOUTUBE,
            result = HomeResult.Preview(sampleMedia),
            dialog = HomeDialog.AlreadyDownloaded(itemId = 1),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomePixeldrainFilePreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://pixeldrain.com/u/AbCd1234",
            platform = Platform.PIXELDRAIN,
            result = HomeResult.Preview(samplePixeldrainFile),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeArchivePreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://pixeldrain.com/u/AbCd1234",
            platform = Platform.PIXELDRAIN,
            result = HomeResult.Preview(sampleArchive),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeArchiveAlreadyDownloadedPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://pixeldrain.com/u/AbCd1234",
            platform = Platform.PIXELDRAIN,
            result = HomeResult.Preview(sampleArchive),
            dialog = HomeDialog.AlreadyDownloaded(itemId = 1, isArchive = true),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeListPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://pixeldrain.com/l/ListId01",
            platform = Platform.PIXELDRAIN,
            result = HomeResult.ListPreview(sampleList),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeDirectFilePreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://example.com/media/clip_0412.mp4",
            platform = Platform.OTHER,
            result = HomeResult.Preview(
                MediaPreview(title = "clip_0412", uploader = null, thumbnailUrl = null, durationSeconds = null),
            ),
        ),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun HomeRateLimitedPreview() = FdvPreviewSurface {
    HomeScreen(
        uiState = HomeUiState(
            input = "https://pixeldrain.com/u/AbCd1234",
            platform = Platform.PIXELDRAIN,
            result = HomeResult.Error(
                code = ErrorCode.RATE_LIMITED,
                actions = ErrorActions(showUpdateEngine = false, showRetry = true),
            ),
        ),
        onEvent = {},
    )
}
