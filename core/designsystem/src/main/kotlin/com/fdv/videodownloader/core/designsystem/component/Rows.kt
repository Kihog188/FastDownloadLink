package com.fdv.videodownloader.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.fdv.videodownloader.core.designsystem.icon.FdvIcons
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.theme.tabular
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews

/**
 * Small top app bar: `surface`, never changes color on scroll, no elevation, no actions.
 * Sub-screens pass [onBack] for the `arrow_back` button. Handles the status bar inset.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FdvTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backContentDescription: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("top_bar_back")) {
                    Icon(imageVector = FdvIcons.ArrowBack, contentDescription = backContentDescription)
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.surface,
            scrolledContainerColor = colors.surface,
            navigationIconContentColor = colors.onSurfaceVariant,
            titleContentColor = colors.onSurface,
        ),
    )
}

/**
 * Settings-style row: label + current value + at most one trailing element.
 * No icon, no chevron, no description, no divider. Clickable as a whole when [onClick] is set.
 */
@Composable
fun FdvSettingItem(
    label: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (value != null) FdvSize.settingRowWithValueHeight else FdvSize.settingRowHeight)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(
                start = FdvSpacing.space4,
                end = if (trailing != null) FdvSpacing.space1 else FdvSpacing.space4,
                top = FdvSpacing.space3,
                bottom = FdvSpacing.space3,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
            if (value != null) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

/**
 * Settings-style row with a switch at the end. The whole row is one toggle target with Role.Switch; the switch itself
 * is not clickable, so accessibility services stop once and read label, role and state.
 *
 * [checked] null = value not known yet: the label shows, the place of the switch stays empty and taps do nothing.
 */
@Composable
fun FdvSwitchItem(
    label: String,
    checked: Boolean?,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.settingRowHeight)
            .then(
                if (checked != null) {
                    Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = FdvSpacing.space4, vertical = FdvSpacing.space3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(FdvSpacing.space4))
        if (checked != null) {
            Switch(checked = checked, onCheckedChange = null, colors = FdvSwitchItemDefaults.colors())
        } else {
            Spacer(Modifier.size(FdvSwitchItemDefaults.switchSize))
        }
    }
}

object FdvSwitchItemDefaults {
    /** Size of the Material switch, reserved while the value is not known. */
    val switchSize = DpSize(width = 52.dp, height = 32.dp)

    @Composable
    fun colors(): SwitchColors {
        val colors = MaterialTheme.colorScheme
        return SwitchDefaults.colors(
            checkedThumbColor = colors.onPrimary,
            checkedTrackColor = colors.primary,
            checkedBorderColor = colors.primary,
            uncheckedThumbColor = colors.outline,
            uncheckedTrackColor = colors.surfaceContainerHighest,
            uncheckedBorderColor = colors.outline,
        )
    }
}

/** Empty state: one line, centered, no icon, no button. */
@Composable
fun FdvEmpty(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(FdvSpacing.space4),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Permission status row: text + one text button. No background, icon or border. */
@Composable
fun FdvNoticeRow(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionTestTag: String = "notice_action",
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.noticeRowHeight)
            .padding(start = FdvSpacing.space4, end = FdvSpacing.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        FdvTextButton(text = actionLabel, onClick = onAction, modifier = Modifier.testTag(actionTestTag))
    }
}

/**
 * Download list row, used by both Downloads tabs. No card, no divider.
 *
 * 80x45 thumbnail, title (max 2 lines), meta (1 line), then [details] (progress, status line, inline button),
 * and a 48dp trailing column whose icon is centered on the thumbnail.
 * Pass click handling (whole row) through [modifier].
 */
@Composable
fun FdvDownloadRow(
    title: String,
    meta: String,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    thumbnail: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    details: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = FdvSpacing.space4,
                end = FdvSpacing.space1,
                top = FdvSpacing.space3,
                bottom = FdvSpacing.space3,
            ),
    ) {
        FdvThumbnail(
            shape = MaterialTheme.shapes.small,
            dimmed = dimmed,
            modifier = Modifier.size(width = FdvSize.listThumbnailWidth, height = FdvSize.listThumbnailHeight),
            content = thumbnail,
        )
        Spacer(Modifier.width(FdvSpacing.space3))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (dimmed) colors.onSurfaceVariant else colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(FdvDownloadRowDefaults.metaGap))
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            details()
        }
        Box(
            modifier = Modifier
                .width(FdvSize.trailingColumnWidth)
                .height(FdvSize.listThumbnailHeight)
                // The 48dp button overflows the 45dp thumbnail height evenly, so both centers line up.
                .wrapContentHeight(align = Alignment.CenterVertically, unbounded = true),
            contentAlignment = Alignment.Center,
        ) {
            trailing()
        }
    }
}

/**
 * File type ("ZIP", "RAR") in place of the image of an [FdvThumbnail], centered, one line.
 * Hidden from accessibility services: the file name next to it already ends with the type.
 */
@Composable
fun FdvFileType(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

object FdvDownloadRowDefaults {
    val metaGap = FdvSpacing.space1 / 2
}

/** Group title inside a sheet or list: `labelLarge` `onSurfaceVariant`, text aligned to the bottom. */
@Composable
fun FdvGroupTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.sheetGroupTitleHeight)
            .padding(horizontal = FdvSpacing.space4),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Selectable sheet row: 56dp, whole row selectable with Role.RadioButton,
 * radio first, label `bodyLarge`, optional value on the right in tabular `bodyMedium`.
 */
@Composable
fun FdvRadioOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.sheetRowHeight)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(start = FdvSpacing.space1, end = FdvSpacing.space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(FdvSize.trailingColumnWidth), contentAlignment = Alignment.Center) {
            RadioButton(selected = selected, onClick = null)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Radio row inside a dialog: 48dp, no side padding (the dialog already pads 24dp). */
@Composable
fun FdvDialogRadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.menuItemHeight)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(FdvSpacing.space4))
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
    }
}

// --- Previews ------------------------------------------------------------------------------------

@FdvPreviews
@Composable
private fun FdvSettingRowsPreview() = FdvPreviewSurface {
    Column {
        FdvSettingItem(label = "Video format", value = "MP4", onClick = {})
        FdvSwitchItem(label = "Convert unplayable videos", checked = true, onCheckedChange = {})
        FdvSwitchItem(label = "Convert unplayable videos", checked = false, onCheckedChange = {})
        FdvSwitchItem(label = "Convert unplayable videos", checked = null, onCheckedChange = {})
    }
}

@FdvPreviews
@Composable
private fun FdvFileTypePreview() = FdvPreviewSurface {
    Column {
        FdvDownloadRow(title = "Sample archive.zip", meta = "1.8 GB", thumbnail = { FdvFileType("ZIP") })
        FdvDownloadRow(title = "Sample files.part1.rar", meta = "2.1 GB", dimmed = true, thumbnail = { FdvFileType("RAR") })
    }
}
