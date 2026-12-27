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
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Dialog: `surfaceContainerHigh`, 28dp corners, no icon, flat. Prefer no title when the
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

private const val HIDE_RETRY_MILLIS = 50L

/** Closes an [FdvSheet] from code. Keep the sheet in the composition until [hide] returns. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
class FdvSheetState internal constructor(internal val material: SheetState) {

    /** Closed, or on its way down. */
    val isHiddenOrHiding: Boolean get() = material.targetValue == SheetValue.Hidden

    /** Slides the sheet down and returns once it is out of sight. */
    suspend fun hide() {
        // The current value stays Hidden until the opening animation ends, so the target counts as well.
        while (material.isVisible || material.targetValue != SheetValue.Hidden) {
            try {
                material.hide()
                return
            } catch (_: CancellationException) {
                // Either this coroutine was canceled, or a drag or another tap took over the sheet: then try again.
                currentCoroutineContext().ensureActive()
                delay(HIDE_RETRY_MILLIS)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFdvSheetState(): FdvSheetState {
    val material = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    return remember(material) { FdvSheetState(material) }
}

/**
 * Modal bottom sheet: `surfaceContainerLow`, 28dp top corners, 32% scrim, default drag
 * handle, height follows content. Always opened fully expanded. Default content insets keep the content above
 * the gesture area.
 *
 * [paneTitle] is what accessibility services announce when the sheet opens; null = the generic Material name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FdvSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    state: FdvSheetState = rememberFdvSheetState(),
    paneTitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        // Same layout node as the sheet surface, where the outer value wins over the Material one.
        modifier = if (paneTitle != null) modifier.semantics { this.paneTitle = paneTitle } else modifier,
        sheetState = state.material,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        content = content,
    )
}

/**
 * Snackbar: `inverseSurface`, 8dp corners, 16dp side margins, one optional action in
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
 * Dropdown menu: `surfaceContainer`, 8dp corners, 2dp shadow (the only shadow in the app),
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
