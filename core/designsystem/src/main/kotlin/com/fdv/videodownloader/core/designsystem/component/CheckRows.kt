package com.fdv.videodownloader.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fdv.videodownloader.core.designsystem.theme.FdvAlpha
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.theme.tabular
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews

/**
 * Item row with a checkbox: checkbox, title (`bodyMedium`, max [titleMaxLines] lines), value line
 * (`bodySmall`, 1 line). The whole row is one toggle target with Role.Checkbox; the checkbox itself is not
 * clickable. The checkbox stays aligned with the first title line when the title wraps.
 *
 * Not [enabled]: no reaction to taps, checkbox drawn disabled, title in `onSurfaceVariant` so that it stays readable.
 *
 * [contentDescription] replaces the merged text for accessibility services, e.g. "title, 163 MB, Downloaded".
 */
@Composable
fun FdvCheckRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    contentDescription: String? = null,
    enabled: Boolean = true,
    titleMaxLines: Int = 2,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.checkRowHeight)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .padding(start = FdvSpacing.space1, end = FdvSpacing.space4),
        verticalAlignment = Alignment.Top,
    ) {
        // Fixed top offset: the 48dp box is centered 28dp below the row top, i.e. on the first title line.
        Box(
            modifier = Modifier
                .padding(top = FdvCheckRowDefaults.boxTopOffset)
                .size(FdvSize.trailingColumnWidth),
            contentAlignment = Alignment.Center,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = FdvCheckRowDefaults.colors(),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = FdvSpacing.space2),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (value != null) {
                Spacer(Modifier.height(FdvSpacing.space1))
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * "Select all" row: tri-state checkbox, `bodyLarge` label that may wrap,
 * and a counter on the right that never wraps. The whole row is one tri-state toggle target.
 *
 * [contentDescription] is read instead of the visible counter ("12/116" must not be spelled out).
 */
@Composable
fun FdvCheckAllRow(
    label: String,
    state: ToggleableState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    contentDescription: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.checkRowHeight)
            .triStateToggleable(state = state, role = Role.Checkbox, onClick = onClick)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .padding(start = FdvSpacing.space1, end = FdvSpacing.space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(FdvSize.trailingColumnWidth), contentAlignment = Alignment.Center) {
            TriStateCheckbox(state = state, onClick = null, colors = FdvCheckRowDefaults.colors())
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Spacer(Modifier.width(FdvSpacing.space4))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

object FdvCheckRowDefaults {
    /** 28dp (checkbox center) - 24dp (half of the 48dp box). */
    val boxTopOffset = 4.dp

    @Composable
    fun colors(): CheckboxColors {
        val colors = MaterialTheme.colorScheme
        return CheckboxDefaults.colors(
            checkedColor = colors.primary,
            uncheckedColor = colors.outline,
            checkmarkColor = colors.onPrimary,
            disabledUncheckedColor = colors.onSurface.copy(alpha = FdvAlpha.disabled),
        )
    }
}

// --- Previews ------------------------------------------------------------------------------------

@FdvPreviews
@Composable
private fun FdvCheckRowPreview() = FdvPreviewSurface {
    Column {
        FdvCheckAllRow(label = "Select all", state = ToggleableState.Indeterminate, onClick = {}, value = "1/3")
        FdvCheckRow(title = "01.01 Sample clip (A)", checked = true, onCheckedChange = {}, value = "163 MB")
        FdvCheckRow(
            title = "01.04 Sample clip (D) - Full version with alternate ending and extra scenes",
            checked = false,
            onCheckedChange = {},
            value = "171 MB",
        )
        FdvCheckRow(title = "01.03 Sample clip (C)", checked = false, onCheckedChange = {}, value = "97.4 MB · Downloaded")
        FdvCheckRow(
            title = "Sample files with a long descriptive name that needs more than two lines on a phone.part02.rar",
            checked = false,
            onCheckedChange = {},
            value = "2.1 GB · Unavailable",
            enabled = false,
            titleMaxLines = Int.MAX_VALUE,
        )
    }
}
