package com.fdv.videodownloader.feature.downloads.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.fdv.videodownloader.core.common.ui.Formatters
import com.fdv.videodownloader.core.designsystem.component.FdvDialog
import com.fdv.videodownloader.core.designsystem.component.FdvDialogRadioRow
import com.fdv.videodownloader.core.designsystem.component.FdvDialogText
import com.fdv.videodownloader.core.designsystem.component.FdvEmpty
import com.fdv.videodownloader.core.designsystem.component.FdvNoticeRow
import com.fdv.videodownloader.core.designsystem.component.FdvTopBar
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews
import com.fdv.videodownloader.core.designsystem.util.currentLocale
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.feature.downloads.R
import kotlinx.coroutines.launch
import com.fdv.videodownloader.core.common.R as CommonR

/**
 * Downloads: tabs "Downloading" | "Downloaded" with horizontal swipe.
 * No counts on tabs, no spinner while the first Room emission is pending.
 * List / pager states are hoisted so the route can scroll to top when the bottom-bar item is tapped again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    uiState: DownloadsUiState,
    onEvent: (DownloadsEvent) -> Unit,
    modifier: Modifier = Modifier,
    pagerState: PagerState = rememberPagerState(initialPage = uiState.tab.ordinal) { DownloadsTab.entries.size },
    activeListState: LazyListState = rememberLazyListState(),
    completedListState: LazyListState = rememberLazyListState(),
) {
    val scope = rememberCoroutineScope()
    val currentOnEvent by rememberUpdatedState(onEvent)
    val currentTab by rememberUpdatedState(uiState.tab)

    // Pager -> state: report the settled page as the selected tab.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val tab = DownloadsTab.entries[page]
            if (tab != currentTab) currentOnEvent(DownloadsEvent.SelectTab(tab))
        }
    }
    // State -> pager: e.g. tab restored after process death.
    LaunchedEffect(uiState.tab) {
        if (!pagerState.isScrollInProgress && pagerState.settledPage != uiState.tab.ordinal) {
            pagerState.scrollToPage(uiState.tab.ordinal)
        }
    }
    // Failure notification: scroll once to the item in "Downloading" (no highlight), then consume.
    LaunchedEffect(uiState.focusedItemId, uiState.isLoading) {
        val id = uiState.focusedItemId ?: return@LaunchedEffect
        if (uiState.isLoading) return@LaunchedEffect
        val index = uiState.active.indexOfFirst { it.id == id }
        if (index >= 0) {
            if (pagerState.currentPage != DownloadsTab.ACTIVE.ordinal) pagerState.scrollToPage(DownloadsTab.ACTIVE.ordinal)
            activeListState.scrollToItem(index + if (uiState.notificationsDisabled) 1 else 0)
        }
        currentOnEvent(DownloadsEvent.FocusConsumed)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(DownloadsTestTags.SCREEN),
    ) {
        FdvTopBar(title = stringResource(R.string.downloads_title))
        PrimaryTabRow(
            selectedTabIndex = pagerState.currentPage,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            DownloadsTab.entries.forEach { tab ->
                Tab(
                    selected = pagerState.currentPage == tab.ordinal,
                    onClick = { scope.launch { pagerState.animateScrollToPage(tab.ordinal) } },
                    text = {
                        Text(
                            text = stringResource(
                                when (tab) {
                                    DownloadsTab.ACTIVE -> R.string.downloads_tab_active
                                    DownloadsTab.COMPLETED -> R.string.downloads_tab_done
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    },
                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(DownloadsTestTags.tab(tab)),
                )
            }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            key = { it },
        ) { page ->
            when (DownloadsTab.entries[page]) {
                DownloadsTab.ACTIVE -> ActiveTab(uiState, activeListState, onEvent)
                DownloadsTab.COMPLETED -> CompletedTab(uiState, completedListState, onEvent)
            }
        }
    }

    DownloadsDialogs(dialog = uiState.dialog, onEvent = onEvent)
}

@Composable
private fun ActiveTab(
    uiState: DownloadsUiState,
    listState: LazyListState,
    onEvent: (DownloadsEvent) -> Unit,
) {
    if (uiState.isLoading) {
        Box(Modifier.fillMaxSize())
        return
    }
    val notice: @Composable () -> Unit = {
        FdvNoticeRow(
            text = stringResource(R.string.downloads_notifications_off),
            actionLabel = stringResource(R.string.downloads_action_enable),
            onAction = { onEvent(DownloadsEvent.EnableNotifications) },
            modifier = Modifier.testTag(DownloadsTestTags.NOTIFICATIONS_OFF),
            actionTestTag = DownloadsTestTags.NOTIFICATIONS_ENABLE,
        )
    }
    if (uiState.active.isEmpty()) {
        // The notice row stays on top even when the tab is empty.
        Column(Modifier.fillMaxSize()) {
            if (uiState.notificationsDisabled) notice()
            FdvEmpty(
                text = stringResource(R.string.downloads_active_empty),
                modifier = Modifier
                    .weight(1f)
                    .testTag(DownloadsTestTags.ACTIVE_EMPTY),
            )
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(DownloadsTestTags.ACTIVE_LIST),
    ) {
        if (uiState.notificationsDisabled) {
            item(key = "notice", contentType = "notice") { notice() }
        }
        items(items = uiState.active, key = { it.id }, contentType = { "active" }) { item ->
            ActiveItemRow(item = item, onEvent = onEvent, modifier = Modifier.animateItem())
        }
    }
}

@Composable
private fun CompletedTab(
    uiState: DownloadsUiState,
    listState: LazyListState,
    onEvent: (DownloadsEvent) -> Unit,
) {
    if (uiState.isLoading) {
        Box(Modifier.fillMaxSize())
        return
    }
    if (uiState.completedGroups.isEmpty()) {
        FdvEmpty(
            text = stringResource(R.string.downloads_done_empty),
            modifier = Modifier.testTag(DownloadsTestTags.DONE_EMPTY),
        )
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(DownloadsTestTags.DONE_LIST),
    ) {
        uiState.completedGroups.forEach { group ->
            item(key = group.day.key(), contentType = "day") {
                DayHeader(day = group.day, modifier = Modifier.animateItem())
            }
            items(items = group.items, key = { it.id }, contentType = { "completed" }) { item ->
                CompletedItemRow(item = item, onEvent = onEvent, modifier = Modifier.animateItem())
            }
        }
    }
}

private fun DayLabel.key(): String = when (this) {
    DayLabel.Today -> "day-today"
    DayLabel.Yesterday -> "day-yesterday"
    is DayLabel.Date -> "day-$epochMillis"
}

/** Group title: 16dp top, 4dp bottom, not sticky. */
@Composable
private fun DayHeader(day: DayLabel, modifier: Modifier = Modifier) {
    val locale = currentLocale()
    val text = when (day) {
        DayLabel.Today -> stringResource(R.string.downloads_date_today)
        DayLabel.Yesterday -> stringResource(R.string.downloads_date_yesterday)
        is DayLabel.Date -> Formatters.formatDate(day.epochMillis, locale)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = FdvSpacing.space4,
                end = FdvSpacing.space4,
                top = FdvSpacing.space4,
                bottom = FdvSpacing.space1,
            ),
    )
}

@Composable
private fun DownloadsDialogs(
    dialog: DownloadsDialog?,
    onEvent: (DownloadsEvent) -> Unit,
) {
    when (dialog) {
        is DownloadsDialog.ConfirmDelete -> FdvDialog(
            onDismissRequest = { onEvent(DownloadsEvent.DismissDialog) },
            title = stringResource(R.string.downloads_dialog_delete_title),
            confirmText = stringResource(R.string.downloads_action_delete),
            onConfirm = { onEvent(DownloadsEvent.ConfirmDelete) },
            dismissText = stringResource(CommonR.string.action_cancel),
            modifier = Modifier.testTag(DownloadsTestTags.DELETE_DIALOG),
            confirmTestTag = DownloadsTestTags.DELETE_CONFIRM,
            dismissTestTag = DownloadsTestTags.DELETE_CANCEL,
        ) {
            Column(Modifier.selectableGroup()) {
                FdvDialogRadioRow(
                    label = stringResource(R.string.downloads_delete_history_only),
                    selected = !dialog.alsoDeleteFile,
                    onClick = { onEvent(DownloadsEvent.SetDeleteFile(false)) },
                    modifier = Modifier.testTag(DownloadsTestTags.DELETE_HISTORY_ONLY),
                )
                FdvDialogRadioRow(
                    label = stringResource(R.string.downloads_delete_with_file),
                    selected = dialog.alsoDeleteFile,
                    onClick = { onEvent(DownloadsEvent.SetDeleteFile(true)) },
                    modifier = Modifier.testTag(DownloadsTestTags.DELETE_WITH_FILE),
                )
            }
        }
        is DownloadsDialog.FileMissing -> FdvDialog(
            onDismissRequest = { onEvent(DownloadsEvent.DismissDialog) },
            confirmText = stringResource(R.string.downloads_action_download_again),
            onConfirm = { onEvent(DownloadsEvent.Redownload(dialog.itemId)) },
            dismissText = stringResource(R.string.downloads_action_remove_from_history),
            onDismiss = { onEvent(DownloadsEvent.RemoveFromHistory(dialog.itemId)) },
            modifier = Modifier.testTag(DownloadsTestTags.FILE_MISSING_DIALOG),
            confirmTestTag = DownloadsTestTags.FILE_MISSING_REDOWNLOAD,
            dismissTestTag = DownloadsTestTags.FILE_MISSING_REMOVE,
        ) {
            FdvDialogText(stringResource(R.string.downloads_file_missing))
        }
        null -> Unit
    }
}

/** Test tags for Compose UI tests. */
object DownloadsTestTags {
    const val SCREEN = "downloads_screen"
    const val ACTIVE_LIST = "downloads_active_list"
    const val DONE_LIST = "downloads_done_list"
    const val ACTIVE_EMPTY = "downloads_active_empty"
    const val DONE_EMPTY = "downloads_done_empty"
    const val NOTIFICATIONS_OFF = "downloads_notifications_off"
    const val NOTIFICATIONS_ENABLE = "downloads_notifications_enable"
    const val MENU_SHARE = "downloads_menu_share"
    const val MENU_COPY_LINK = "downloads_menu_copy_link"
    const val MENU_DELETE = "downloads_menu_delete"
    const val DELETE_DIALOG = "downloads_delete_dialog"
    const val DELETE_HISTORY_ONLY = "downloads_delete_history_only"
    const val DELETE_WITH_FILE = "downloads_delete_with_file"
    const val DELETE_CONFIRM = "downloads_delete_confirm"
    const val DELETE_CANCEL = "downloads_delete_cancel"
    const val FILE_MISSING_DIALOG = "downloads_file_missing_dialog"
    const val FILE_MISSING_REDOWNLOAD = "downloads_file_missing_redownload"
    const val FILE_MISSING_REMOVE = "downloads_file_missing_remove"

    fun tab(tab: DownloadsTab) = "downloads_tab_${tab.name.lowercase()}"
    fun activeRow(id: Long) = "active_row_$id"
    fun activeRowClose(id: Long) = "active_row_close_$id"
    fun activeRowProgress(id: Long) = "active_row_progress_$id"
    fun activeRowStatus(id: Long) = "active_row_status_$id"
    fun activeRowAction(id: Long) = "active_row_action_$id"
    fun activeRowUpdating(id: Long) = "active_row_updating_$id"
    fun completedRow(id: Long) = "completed_row_$id"
    fun completedRowMore(id: Long) = "completed_row_more_$id"
}

// --- Previews ------------------------------------------------------------------------------------

private fun active(
    id: Long,
    title: String,
    status: DownloadStatus,
    platform: Platform = Platform.YOUTUBE,
    choice: FormatChoice = FormatChoice.Video(720),
    progress: Float? = null,
    errorCode: ErrorCode? = null,
    inlineAction: InlineAction? = null,
) = ActiveItemUi(
    id = id,
    title = title,
    platform = platform,
    thumbnailUrl = null,
    choice = choice,
    status = status,
    progress = progress,
    bytesPerSecond = if (status == DownloadStatus.DOWNLOADING) 2_400_000 else null,
    etaSeconds = if (status == DownloadStatus.DOWNLOADING) 18 else null,
    errorCode = errorCode,
    inlineAction = inlineAction,
)

private val sampleActive = listOf(
    active(1, "Hướng dẫn trồng rau thủy canh trên ban công", DownloadStatus.DOWNLOADING, progress = 0.62f),
    active(2, "Dạo phố cổ buổi sáng", DownloadStatus.PROCESSING, Platform.TIKTOK, FormatChoice.Video(1080)),
    active(9, "02.01 Sample clip (D)", DownloadStatus.CONVERTING, Platform.PIXELDRAIN, FormatChoice.Original, progress = 0.45f),
    active(15, "02.02 Sample clip (E)", DownloadStatus.CONVERTING, Platform.PIXELDRAIN, FormatChoice.Original),
    active(3, "Bài giảng nhập môn xác suất – Buổi 3", DownloadStatus.QUEUED, choice = FormatChoice.Audio(AudioContainer.MP3)),
    active(
        4, "Toàn cảnh trận mưa đá chiều qua", DownloadStatus.FAILED, Platform.FACEBOOK,
        errorCode = ErrorCode.LOGIN_REQUIRED, inlineAction = InlineAction.RETRY,
    ),
    active(
        5, "Phỏng vấn đầu năm", DownloadStatus.FAILED,
        errorCode = ErrorCode.EXTRACTOR_ERROR, inlineAction = InlineAction.UPDATING_ENGINE,
    ),
    active(6, "Lễ hội đèn lồng", DownloadStatus.CANCELED, inlineAction = InlineAction.DOWNLOAD_AGAIN),
    active(
        7, "01.01 Sample clip (A)", DownloadStatus.FAILED, Platform.PIXELDRAIN, FormatChoice.Original,
        errorCode = ErrorCode.RATE_LIMITED, inlineAction = InlineAction.RETRY,
    ),
    active(8, "01.02 Sample clip (B)", DownloadStatus.QUEUED, Platform.PIXELDRAIN, FormatChoice.Original),
    active(16, "Sample archive.zip", DownloadStatus.DOWNLOADING, Platform.PIXELDRAIN, FormatChoice.Original, progress = 0.3f)
        .copy(archiveType = "ZIP"),
)

private val sampleCompleted = listOf(
    CompletedGroup(
        DayLabel.Today,
        listOf(
            CompletedItemUi(10, "Dạo phố cổ buổi sáng cuối tuần", Platform.TIKTOK, null, FormatChoice.Video(1080), 24_600_000, false),
            CompletedItemUi(11, "Cách pha cà phê phin tại nhà cho người mới bắt đầu", Platform.YOUTUBE, null, FormatChoice.Video(1080), 142_000_000, false),
            CompletedItemUi(14, "01.03 Sample clip (C)", Platform.PIXELDRAIN, null, FormatChoice.Original, 97_400_000, false),
            CompletedItemUi(
                17, "Sample files.part1.rar", Platform.PIXELDRAIN, null, FormatChoice.Original, 1_800_000_000, false,
                archiveType = "RAR",
            ),
        ),
    ),
    CompletedGroup(
        DayLabel.Yesterday,
        listOf(
            CompletedItemUi(12, "Bài giảng nhập môn xác suất – Buổi 2", Platform.YOUTUBE, null, FormatChoice.Audio(AudioContainer.MP3), 52_800_000, false),
            CompletedItemUi(13, "Mẹo gấp quần áo gọn", Platform.INSTAGRAM, null, FormatChoice.Video(720), null, true),
            CompletedItemUi(
                18, "Sample backup.7z", Platform.PIXELDRAIN, null, FormatChoice.Original, null, true,
                archiveType = "7Z",
            ),
        ),
    ),
)

@FdvPreviews
@Composable
private fun DownloadsLoadingPreview() = FdvPreviewSurface {
    DownloadsScreen(uiState = DownloadsUiState(isLoading = true), onEvent = {})
}

@FdvPreviews
@Composable
private fun DownloadsActiveEmptyPreview() = FdvPreviewSurface {
    DownloadsScreen(uiState = DownloadsUiState(isLoading = false, notificationsDisabled = true), onEvent = {})
}

@FdvPreviews
@Composable
private fun DownloadsActivePreview() = FdvPreviewSurface {
    DownloadsScreen(
        uiState = DownloadsUiState(isLoading = false, active = sampleActive, notificationsDisabled = true),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun DownloadsCompletedPreview() = FdvPreviewSurface {
    DownloadsScreen(
        uiState = DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false, completedGroups = sampleCompleted),
        onEvent = {},
    )
}

@FdvPreviews
@Composable
private fun DownloadsCompletedEmptyPreview() = FdvPreviewSurface {
    DownloadsScreen(uiState = DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false), onEvent = {})
}

@FdvPreviews
@Composable
private fun DownloadsDeleteDialogPreview() = FdvPreviewSurface {
    DownloadsScreen(
        uiState = DownloadsUiState(
            tab = DownloadsTab.COMPLETED,
            isLoading = false,
            completedGroups = sampleCompleted,
            dialog = DownloadsDialog.ConfirmDelete(itemId = 10),
        ),
        onEvent = {},
    )
}
