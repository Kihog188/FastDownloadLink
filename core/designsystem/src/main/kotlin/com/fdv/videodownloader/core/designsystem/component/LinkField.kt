package com.fdv.videodownloader.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import com.fdv.videodownloader.core.designsystem.icon.FdvIcons
import com.fdv.videodownloader.core.designsystem.theme.FdvSize
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing

/**
 * Link input (design-system.md 5.2): `surfaceContainer` background, 12dp corners, no border or underline in any
 * state, no floating label. Trailing: "Paste" text button when empty, `close` icon button otherwise.
 * The support line under the field always keeps its height so the layout does not jump.
 *
 * Not auto-focused: the main actions are Paste and Share.
 */
@Composable
fun FdvLinkField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    pasteLabel: String,
    clearContentDescription: String,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onGo: () -> Unit,
    modifier: Modifier = Modifier,
    supportText: String? = null,
    supportIsError: Boolean = false,
    fieldTestTag: String = "link_field",
    pasteTestTag: String = "link_paste",
    clearTestTag: String = "link_clear",
    supportTestTag: String = "link_support",
) {
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface)
    Column(modifier = modifier.fillMaxWidth()) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(fieldTestTag),
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = FdvSize.linkFieldHeight)
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.surfaceContainer)
                        .padding(start = FdvSpacing.space4, end = FdvSpacing.space1),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = FdvSpacing.space2),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = textStyle,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                    if (value.isEmpty()) {
                        FdvTextButton(
                            text = pasteLabel,
                            onClick = onPaste,
                            modifier = Modifier.testTag(pasteTestTag),
                        )
                    } else {
                        FdvIconButton(
                            icon = FdvIcons.Close,
                            contentDescription = clearContentDescription,
                            onClick = onClear,
                            modifier = Modifier.testTag(clearTestTag),
                        )
                    }
                }
            },
        )
        Spacer(Modifier.height(FdvSpacing.space2))
        Text(
            text = supportText.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = if (supportIsError) colors.error else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(horizontal = FdvSpacing.space4)
                .heightIn(min = FdvSpacing.space4)
                .testTag(supportTestTag),
        )
    }
}
