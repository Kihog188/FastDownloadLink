package com.fdv.videodownloader.feature.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.fdv.videodownloader.core.designsystem.component.FdvSettingItem
import com.fdv.videodownloader.core.designsystem.component.FdvTopBar
import com.fdv.videodownloader.core.designsystem.theme.FdvSpacing
import com.fdv.videodownloader.core.designsystem.util.FdvPreviewSurface
import com.fdv.videodownloader.core.designsystem.util.FdvPreviews
import com.fdv.videodownloader.feature.settings.R

/** Licenses list: component + license name rows, no bottom bar. */
@Composable
fun LicensesScreen(
    uiState: LicensesUiState,
    onEvent: (LicensesEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(SettingsTestTags.LICENSES_SCREEN),
    ) {
        FdvTopBar(
            title = stringResource(R.string.settings_licenses),
            onBack = onBack,
            backContentDescription = stringResource(R.string.settings_cd_back),
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            // No bottom bar here: keep the last row above the gesture area.
            contentPadding = WindowInsets.navigationBars.asPaddingValues(),
        ) {
            items(items = uiState.entries, key = { it.id }) { entry ->
                FdvSettingItem(
                    label = entry.component,
                    value = entry.licenseName,
                    onClick = { onEvent(LicensesEvent.Open(entry.id)) },
                    modifier = Modifier.testTag(SettingsTestTags.license(entry.id)),
                )
            }
            // One plain line after the list. No dialog, icon, background or action.
            item(key = "rights_notice", contentType = "notice") {
                Text(
                    text = stringResource(R.string.licenses_rights_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(
                            start = FdvSpacing.space4,
                            end = FdvSpacing.space4,
                            top = FdvSpacing.space6,
                            bottom = FdvSpacing.space4,
                        )
                        .testTag(SettingsTestTags.LICENSES_RIGHTS_NOTICE),
                )
            }
        }
    }
}

/** Full license text: `bodySmall` `onSurface`, 16dp margins, scrollable, nothing else. */
@Composable
fun LicenseDetailScreen(
    uiState: LicenseDetailUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Long texts (GPL ~35 KB) are split into paragraphs so the list stays lazy.
    val paragraphs = remember(uiState.text) {
        uiState.text?.split("\n\n")?.filter { it.isNotBlank() }.orEmpty()
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(SettingsTestTags.LICENSE_DETAIL_SCREEN),
    ) {
        FdvTopBar(
            title = uiState.component,
            onBack = onBack,
            backContentDescription = stringResource(R.string.settings_cd_back),
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag(SettingsTestTags.LICENSE_TEXT),
            contentPadding = WindowInsets.navigationBars.asPaddingValues(),
        ) {
            items(count = paragraphs.size) { index ->
                Text(
                    text = paragraphs[index],
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(
                        start = FdvSpacing.space4,
                        end = FdvSpacing.space4,
                        bottom = FdvSpacing.space3,
                    ),
                )
            }
        }
    }
}

// --- Previews ------------------------------------------------------------------------------------

@FdvPreviews
@Composable
private fun LicensesPreview() = FdvPreviewSurface {
    LicensesScreen(
        uiState = LicensesUiState(
            listOf(
                LicenseEntry("yt-dlp", "yt-dlp", "Unlicense", ""),
                LicenseEntry("python", "Python", "PSF-2.0", ""),
                LicenseEntry("ffmpeg", "FFmpeg", "GPL-3.0", ""),
                LicenseEntry("androidx", "AndroidX", "Apache-2.0", ""),
            ),
        ),
        onEvent = {},
        onBack = {},
    )
}

@FdvPreviews
@Composable
private fun LicensesEmptyPreview() = FdvPreviewSurface {
    LicensesScreen(uiState = LicensesUiState(), onEvent = {}, onBack = {})
}

@FdvPreviews
@Composable
private fun LicenseDetailPreview() = FdvPreviewSurface {
    LicenseDetailScreen(
        uiState = LicenseDetailUiState(
            component = "yt-dlp",
            text = "This is free and unencumbered software released into the public domain.\n\n" +
                "Anyone is free to copy, modify, publish, use, compile, sell, or distribute this software.",
        ),
        onBack = {},
    )
}

@FdvPreviews
@Composable
private fun LicenseDetailLoadingPreview() = FdvPreviewSurface {
    LicenseDetailScreen(uiState = LicenseDetailUiState(component = "yt-dlp"), onBack = {})
}
