package com.fdv.videodownloader.core.designsystem.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing

/**
 * Filled primary button: full width, 48dp, pill, no icon, no shadow. At most one per screen
 * (design-system.md 5.1).
 */
@Composable
fun FdvPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FdvSize.primaryButtonHeight),
        enabled = enabled,
        elevation = null,
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Text button: `primary` label, 12dp horizontal padding, no icon. Touch target is >= 48dp (M3 default). */
@Composable
fun FdvTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = FdvSize.textButtonHeight),
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = FdvSpacing.space3),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** 48dp icon button, 24dp icon in `onSurfaceVariant`. Always pass a content description. */
@Composable
fun FdvIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
