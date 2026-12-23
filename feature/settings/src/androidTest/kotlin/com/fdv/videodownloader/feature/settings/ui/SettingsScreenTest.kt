package com.fdv.videodownloader.feature.settings.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.feature.settings.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose UI tests for [SettingsScreen], [LicensesScreen] and [LicenseDetailScreen] with fake state. */
@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<SettingsEvent>()

    private fun str(@StringRes id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun show(state: SettingsUiState) {
        compose.setContent { FdvTheme { SettingsScreen(uiState = state, onEvent = { events += it }) } }
    }

    @Test
    fun rows_showLabelAndValueOnly() {
        show(SettingsUiState(engineVersion = "2026.12.10", appVersion = "1.0.0"))
        compose.onNodeWithText(str(R.string.settings_engine)).assertIsDisplayed()
        compose.onNodeWithText("2026.12.10").assertIsDisplayed()
        compose.onNodeWithTag(SettingsTestTags.VERSION).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.settings_version)).assertIsDisplayed()
        compose.onNodeWithText("1.0.0").assertIsDisplayed()
        compose.onNodeWithTag(SettingsTestTags.SOURCE).assertTextEquals(str(R.string.settings_source))
        compose.onNodeWithTag(SettingsTestTags.LICENSES).assertTextEquals(str(R.string.settings_licenses))
        // No copyright notice anywhere in Settings.
        compose.onNode(hasText("bản quyền", substring = true, ignoreCase = true)).assertDoesNotExist()
        compose.onNode(hasText("copyright", substring = true, ignoreCase = true)).assertDoesNotExist()
        compose.onNode(hasText("responsib", substring = true, ignoreCase = true)).assertDoesNotExist()
    }

    @Test
    fun updateButton_shortLabel_emitsEvent() {
        show(SettingsUiState(engineVersion = "2026.12.10", appVersion = "1.0.0"))
        compose.onNodeWithTag(SettingsTestTags.ENGINE_UPDATE)
            .assertTextEquals(str(R.string.settings_action_update))
            .performClick()
        compose.onNodeWithTag(SettingsTestTags.ENGINE_SPINNER).assertDoesNotExist()
        assertEquals(SettingsEvent.UpdateEngine, events.single())
    }

    @Test
    fun updating_showsCheckingAndSpinner_noButton() {
        show(SettingsUiState(engineVersion = "2026.12.10", engineUpdate = EngineUpdateState.InProgress, appVersion = "1.0.0"))
        compose.onNodeWithText(str(R.string.settings_engine_checking)).assertIsDisplayed()
        compose.onNodeWithTag(SettingsTestTags.ENGINE_SPINNER).assertIsDisplayed()
        compose.onNodeWithTag(SettingsTestTags.ENGINE_UPDATE).assertDoesNotExist()
    }

    @Test
    fun engineVersionUnknown_stillShowsButton() {
        show(SettingsUiState(engineVersion = null, appVersion = "1.0.0"))
        compose.onNodeWithText(str(R.string.settings_engine)).assertIsDisplayed()
        compose.onNodeWithTag(SettingsTestTags.ENGINE_UPDATE).assertIsDisplayed()
    }

    @Test
    fun sourceAndLicensesRows_emitEvents() {
        show(SettingsUiState(engineVersion = "2026.12.10", appVersion = "1.0.0"))
        compose.onNodeWithTag(SettingsTestTags.SOURCE).performClick()
        compose.onNodeWithTag(SettingsTestTags.LICENSES).performClick()
        assertEquals(listOf(SettingsEvent.OpenSourceCode, SettingsEvent.OpenLicenses), events)
    }

    @Test
    fun licenses_listOpensEntry_andBack() {
        val opened = mutableListOf<LicensesEvent>()
        var back = 0
        compose.setContent {
            FdvTheme {
                LicensesScreen(
                    uiState = LicensesUiState(
                        listOf(
                            LicenseEntry("yt-dlp", "yt-dlp", "Unlicense", ""),
                            LicenseEntry("ffmpeg", "FFmpeg", "GPL-3.0", ""),
                        ),
                    ),
                    onEvent = { opened += it },
                    onBack = { back++ },
                )
            }
        }
        compose.onNodeWithTag(SettingsTestTags.license("ffmpeg")).assertTextContains("GPL-3.0", substring = true).performClick()
        compose.onNodeWithTag(SettingsTestTags.LICENSES_RIGHTS_NOTICE)
            .assertIsDisplayed()
            .assertTextEquals(str(R.string.licenses_rights_notice))
        compose.onNodeWithTag("top_bar_back").performClick()
        assertEquals(listOf<LicensesEvent>(LicensesEvent.Open("ffmpeg")), opened)
        assertEquals(1, back)
    }

    @Test
    fun licenseDetail_showsText() {
        compose.setContent {
            FdvTheme {
                LicenseDetailScreen(
                    uiState = LicenseDetailUiState(component = "yt-dlp", text = "This is free and unencumbered software.\n\nSecond paragraph."),
                    onBack = {},
                )
            }
        }
        compose.onNodeWithText("This is free and unencumbered software.").assertIsDisplayed()
        compose.onNodeWithText("Second paragraph.").assertIsDisplayed()
    }
}
