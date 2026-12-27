package com.fdv.videodownloader.feature.downloads.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import com.fdv.videodownloader.core.common.ui.Formatters
import com.fdv.videodownloader.core.common.ui.labelRes
import com.fdv.videodownloader.core.common.ui.messageRes
import com.fdv.videodownloader.core.designsystem.component.FdvDownloadRow
import com.fdv.videodownloader.core.designsystem.component.FdvFileType
import com.fdv.videodownloader.core.designsystem.component.FdvIconButton
import com.fdv.videodownloader.core.designsystem.component.FdvLinearProgress
import com.fdv.videodownloader.core.designsystem.component.FdvMenu
import com.fdv.videodownloader.core.designsystem.component.FdvMenuItem
import com.fdv.videodownloader.core.designsystem.component.FdvSpinner
import com.fdv.videodownloader.core.designsystem.component.FdvTextButton
import com.fdv.videodownloader.core.designsystem.icon.FdvIcons
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.theme.tabular
import com.fdv.videodownloader.core.designsystem.util.currentLocale
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.feature.downloads.R
import com.fdv.videodownloader.core.common.R as CommonR

private const val META_SEPARATOR = " · "

/**
 * Row of the "Downloading" tab. No touch action on the row itself;
 * trailing `close` cancels a running item or removes a stopped one, without confirmation.
 */
@Composable
internal fun ActiveItemRow(
    item: ActiveItemUi,
    onEvent: (DownloadsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    // QUEUED / DOWNLOADING / PROCESSING / CONVERTING: `close` cancels; otherwise it removes the row.
    val running = item.status.isPending
    FdvDownloadRow(
        title = item.title,
        meta = listOf(stringResource(item.platform.labelRes()), item.choice.label()).joinToString(META_SEPARATOR),
        modifier = modifier.testTag(DownloadsTestTags.activeRow(item.id)),
        thumbnail = { Thumbnail(item.thumbnailUrl, item.archiveType) },
        trailing = {
            FdvIconButton(
                icon = FdvIcons.Close,
                contentDescription = stringResource(
                    if (running) R.string.downloads_cd_cancel else R.string.downloads_cd_remove,
                ),
                onClick = { onEvent(if (running) DownloadsEvent.Cancel(item.id) else DownloadsEvent.Remove(item.id)) },
                modifier = Modifier.testTag(DownloadsTestTags.activeRowClose(item.id)),
            )
        },
    ) {
        StatusDetails(item)
        InlineActionSlot(item, onEvent)
    }
}

@Composable
private fun ColumnScope.StatusDetails(item: ActiveItemUi) {
    val locale = currentLocale()
    when (item.status) {
        DownloadStatus.DOWNLOADING -> {
            Spacer(Modifier.height(FdvSpacing.space2))
            FdvLinearProgress(
                progress = item.progress,
                modifier = Modifier.testTag(DownloadsTestTags.activeRowProgress(item.id)),
            )
            Spacer(Modifier.height(FdvSpacing.space1))
            val parts = listOfNotNull(
                item.progress?.let(Formatters::formatPercent),
                item.bytesPerSecond?.let { Formatters.formatSpeed(it, locale) },
                item.etaSeconds?.let { stringResource(R.string.downloads_eta, Formatters.formatEta(it)) },
            )
            StatusText(
                text = if (parts.isEmpty()) stringResource(item.status.labelRes()) else parts.joinToString(META_SEPARATOR),
                id = item.id,
            )
        }
        DownloadStatus.CONVERTING -> {
            // Same layout as DOWNLOADING, without speed/ETA. Null progress = waiting for the converter slot.
            // Bar and text form one accessibility node announced as "<label>, <percent>": the percent is the
            // state description only, so neither the text nor the default range announcement repeats it.
            val label = stringResource(item.status.labelRes())
            val progress = item.progress
            val percent = progress?.let(Formatters::formatPercent)
            Spacer(Modifier.height(FdvSpacing.space2))
            Column(
                modifier = Modifier.clearAndSetSemantics {
                    testTag = DownloadsTestTags.activeRowProgress(item.id)
                    contentDescription = label
                    if (percent != null) stateDescription = percent
                    progressBarRangeInfo = if (progress == null) {
                        ProgressBarRangeInfo.Indeterminate
                    } else {
                        ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
                    }
                },
            ) {
                FdvLinearProgress(progress = progress)
                Spacer(Modifier.height(FdvSpacing.space1))
                StatusText(
                    text = if (percent == null) label else label + META_SEPARATOR + percent,
                    id = item.id,
                )
            }
        }
        DownloadStatus.PROCESSING -> {
            Spacer(Modifier.height(FdvSpacing.space2))
            FdvLinearProgress(
                progress = null,
                modifier = Modifier.testTag(DownloadsTestTags.activeRowProgress(item.id)),
            )
            Spacer(Modifier.height(FdvSpacing.space1))
            StatusText(text = stringResource(item.status.labelRes()), id = item.id)
        }
        DownloadStatus.FAILED -> {
            Spacer(Modifier.height(FdvSpacing.space1))
            StatusText(
                text = stringResource((item.errorCode ?: ErrorCode.UNKNOWN).messageRes()),
                id = item.id,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
            )
        }
        DownloadStatus.QUEUED, DownloadStatus.INTERRUPTED, DownloadStatus.CANCELED -> {
            Spacer(Modifier.height(FdvSpacing.space1))
            StatusText(text = stringResource(item.status.labelRes()), id = item.id)
        }
        DownloadStatus.COMPLETED -> Unit // never in this tab
    }
}

@Composable
private fun StatusText(
    text: String,
    id: Long,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines: Int = 1,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.tabular(),
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag(DownloadsTestTags.activeRowStatus(id)),
    )
}

/** At most one inline button, shifted left so its label lines up with the text above. */
@Composable
private fun InlineActionSlot(item: ActiveItemUi, onEvent: (DownloadsEvent) -> Unit) {
    val action = item.inlineAction ?: return
    Spacer(Modifier.height(FdvSpacing.space1))
    if (action == InlineAction.UPDATING_ENGINE) {
        Row(
            modifier = Modifier
                .heightIn(min = FdvSize.textButtonHeight)
                .testTag(DownloadsTestTags.activeRowUpdating(item.id)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FdvSpinner()
            Spacer(Modifier.width(FdvSpacing.space3))
            Text(
                text = stringResource(R.string.downloads_status_updating),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val label = when (action) {
        InlineAction.RETRY -> stringResource(CommonR.string.action_retry)
        InlineAction.DOWNLOAD_AGAIN -> stringResource(R.string.downloads_action_download_again)
        InlineAction.UPDATE_ENGINE -> stringResource(CommonR.string.action_update_engine)
        InlineAction.OPEN_SETTINGS -> stringResource(CommonR.string.action_open_settings)
        InlineAction.UPDATING_ENGINE -> return
    }
    FdvTextButton(
        text = label,
        onClick = { onEvent(DownloadsEvent.InlineActionClicked(item.id, action)) },
        modifier = Modifier
            .offset(x = -FdvSpacing.space3)
            .testTag(DownloadsTestTags.activeRowAction(item.id)),
    )
}

/**
 * Row of the "Downloaded" tab. Tap opens the file (or the File-missing dialog, decided by the
 * ViewModel); long press or `more_vert` opens the menu. Missing files are dimmed and show "File not found".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CompletedItemRow(
    item: CompletedItemUi,
    onEvent: (DownloadsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val locale = currentLocale()
    val meta = if (item.fileMissing) {
        stringResource(R.string.downloads_file_missing)
    } else {
        listOfNotNull(
            stringResource(item.platform.labelRes()),
            item.choice.label(),
            item.fileSizeBytes?.let { Formatters.formatBytes(it, locale) },
        ).joinToString(META_SEPARATOR)
    }
    FdvDownloadRow(
        title = item.title,
        meta = meta,
        dimmed = item.fileMissing,
        // Long press haptic is the combinedClickable default (the only haptic in the app).
        modifier = modifier
            .combinedClickable(
                onClick = { onEvent(DownloadsEvent.OpenItem(item.id)) },
                onLongClick = { menuOpen = true },
            )
            .testTag(DownloadsTestTags.completedRow(item.id)),
        thumbnail = { Thumbnail(item.thumbnailUrl, item.archiveType) },
        trailing = {
            Box {
                FdvIconButton(
                    icon = FdvIcons.MoreVert,
                    contentDescription = stringResource(R.string.downloads_cd_more),
                    onClick = { menuOpen = true },
                    modifier = Modifier.testTag(DownloadsTestTags.completedRowMore(item.id)),
                )
                FdvMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!item.fileMissing) {
                        FdvMenuItem(
                            text = stringResource(R.string.downloads_menu_share),
                            onClick = {
                                menuOpen = false
                                onEvent(DownloadsEvent.Share(item.id))
                            },
                            modifier = Modifier.testTag(DownloadsTestTags.MENU_SHARE),
                        )
                    }
                    FdvMenuItem(
                        text = stringResource(R.string.downloads_menu_copy_link),
                        onClick = {
                            menuOpen = false
                            onEvent(DownloadsEvent.CopyLink(item.id))
                        },
                        modifier = Modifier.testTag(DownloadsTestTags.MENU_COPY_LINK),
                    )
                    FdvMenuItem(
                        text = stringResource(R.string.downloads_menu_delete),
                        onClick = {
                            menuOpen = false
                            onEvent(DownloadsEvent.RequestDelete(item.id))
                        },
                        modifier = Modifier.testTag(DownloadsTestTags.MENU_DELETE),
                    )
                }
            }
        },
    )
}

@Composable
private fun Thumbnail(url: String?, archiveType: String?) {
    if (archiveType != null) {
        FdvFileType(archiveType)
    } else if (url != null) {
        AsyncImage(
            model = url,
            contentDescription = null, // decorative: the title is next to it
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** "1080p", "M4A", "MP3", "Original". */
@Composable
internal fun FormatChoice.label(): String = when (this) {
    FormatChoice.Original -> stringResource(CommonR.string.quality_original)
    is FormatChoice.Video -> stringResource(R.string.downloads_quality_video, height)
    is FormatChoice.Audio -> when (container) {
        AudioContainer.M4A -> stringResource(R.string.downloads_format_m4a)
        AudioContainer.MP3 -> stringResource(R.string.downloads_format_mp3)
    }
}
