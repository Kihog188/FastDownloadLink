package com.fdv.videodownloader.core.designsystem.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing

/**
 * Dialog (design-system.md 5.6): `surfaceContainerHigh`, 28dp corners, no icon, flat. Prefer no title when the
 * content is a single sentence. Buttons are text buttons on the right; the confirm button is rightmost and stays
 * `primary` even for delete.
 */
@Composable
fun FdvDialog(
    onDismissRequest: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    dismissText: String? = null,
    onDismiss: () -> Unit = onDismissRequest,
    confirmTestTag: String = "dialog_confirm",
    dismissTestTag: String = "dialog_dismiss",
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            FdvTextButton(text = confirmText, onClick = onConfirm, modifier = Modifier.testTag(confirmTestTag))
        },
        modifier = modifier,
        dismissButton = dismissText?.let {
            { FdvTextButton(text = it, onClick = onDismiss, modifier = Modifier.testTag(dismissTestTag)) }
        },
        title = title?.let { { Text(text = it, style = MaterialTheme.typography.titleLarge) } },
        text = content,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
    )
}

/** Single-sentence dialog body in `bodyLarge`. */
@Composable
fun FdvDialogText(text: String, modifier: Modifier = Modifier) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = modifier)
}

/**
 * Modal bottom sheet (design-system.md 5.7): `surfaceContainerLow`, 28dp top corners, 32% scrim, default drag
 * handle, height follows content. Always opened fully expanded. Default content insets keep the content above
 * the gesture area.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FdvSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        content = content,
    )
}

/**
 * Snackbar (design-system.md 5.8): `inverseSurface`, 8dp corners, 16dp side margins, one optional action in
 * `inversePrimary`, no icon, no dismiss button.
 */
@Composable
fun FdvSnackbar(
    data: SnackbarData,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val actionLabel = data.visuals.actionLabel
    Snackbar(
        modifier = modifier
            .padding(horizontal = FdvSpacing.space4, vertical = FdvSpacing.space2)
            .testTag("snackbar"),
        action = actionLabel?.let {
            {
                TextButton(
                    onClick = { data.performAction() },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.inversePrimary),
                    modifier = Modifier.testTag("snackbar_action"),
                ) {
                    Text(text = it, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        shape = MaterialTheme.shapes.small,
        containerColor = colors.inverseSurface,
        contentColor = colors.inverseOnSurface,
    ) {
        Text(text = data.visuals.message, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
    }
}

/**
 * Dropdown menu (design-system.md 5.9): `surfaceContainer`, 8dp corners, 2dp shadow (the only shadow in the app),
 * min width 168dp. Items have no icon and no divider.
 */
@Composable
fun FdvMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.widthIn(min = FdvSize.menuMinWidth),
        // verify-api: shape / containerColor / tonalElevation / shadowElevation need material3 >= 1.3.0.
        shape = MaterialTheme.shapes.small,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        shadowElevation = FdvSize.menuShadow,
        content = content,
    )
}

@Composable
fun FdvMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DropdownMenuItem(
        text = { Text(text = text, style = MaterialTheme.typography.bodyLarge) },
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = FdvSpacing.space4),
    )
}
