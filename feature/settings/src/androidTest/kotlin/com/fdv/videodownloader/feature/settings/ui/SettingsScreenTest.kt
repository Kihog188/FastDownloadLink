package com.fdv.videodownloader.feature.settings.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme
import com.fdv.videodownloader.core.model.AppLanguage
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.VideoContainer
import com.fdv.videodownloader.feature.settings.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    private val loaded = SettingsUiState(
        engineVersion = "2026.12.10",
        appVersion = "1.0.0",
        language = AppLanguage.SYSTEM,
        videoContainer = VideoContainer.MP4,
        autoConvert = true,
    )

    /** Same rules as the ViewModel, enough to drive the sheets. */
    private fun showInteractive(initial: SettingsUiState = loaded) {
        var state by mutableStateOf(initial)
        compose.setContent {
            FdvTheme {
                SettingsScreen(
                    uiState = state,
                    onEvent = { event ->
                        events += event
                        state = when (event) {
                            is SettingsEvent.OpenPicker -> state.copy(openPicker = event.picker)
                            SettingsEvent.DismissPicker -> state.copy(openPicker = null)
                            is SettingsEvent.SelectLanguage -> state.copy(language = event.language, openPicker = null)
                            is SettingsEvent.SelectVideoContainer ->
                                state.copy(videoContainer = event.container, openPicker = null)
                            is SettingsEvent.SetAutoConvert -> state.copy(autoConvert = event.enabled)
                            else -> state
                        }
                    },
                )
            }
        }
    }

    // --- Language, video format, conversion switch ----------------------------------------------------

    @Test
    fun valuesNotRead_rowsKeepHeightAndIgnoreTaps() {
        show(SettingsUiState(appVersion = "1.0.0"))
        compose.onNodeWithText(str(R.string.settings_language)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.settings_video_format)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.settings_auto_convert)).assertIsDisplayed()
        // No default value is shown while waiting.
        compose.onNodeWithText(str(R.string.settings_language_system)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.settings_video_format_mp4)).assertDoesNotExist()
        compose.onNodeWithTag(SettingsTestTags.LANGUAGE).assertHasNoClickAction().assertHeightIsAtLeast(72.dp).performClick()
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT).assertHasNoClickAction().assertHeightIsAtLeast(72.dp).performClick()
        compose.onNodeWithTag(SettingsTestTags.AUTO_CONVERT)
            .assertHasNoClickAction()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertHeightIsAtLeast(56.dp)
            .performClick()
        assertTrue(events.isEmpty())
    }

    @Test
    fun valuesRead_rowsShowCurrentValue() {
        show(loaded.copy(language = AppLanguage.VIETNAMESE, videoContainer = VideoContainer.MKV))
        compose.onNodeWithTag(SettingsTestTags.LANGUAGE).assertTextEquals(str(R.string.settings_language), "Tiếng Việt")
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT).assertTextEquals(str(R.string.settings_video_format), "MKV")
    }

    @Test
    fun autoConvert_wholeRowIsOneSwitch() {
        showInteractive()
        compose.onNodeWithTag(SettingsTestTags.AUTO_CONVERT)
            .assertTextEquals(str(R.string.settings_auto_convert))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertIsOn()
            .performClick()
            .assertIsOff()
            .performClick()
            .assertIsOn()
        assertEquals(listOf(SettingsEvent.SetAutoConvert(false), SettingsEvent.SetAutoConvert(true)), events)
    }

    @Test
    fun languageSheet_showsThreeOptions_andIsNamedAfterTheRow() {
        showInteractive()
        compose.onNodeWithTag(SettingsTestTags.LANGUAGE).performClick()
        compose.onNodeWithTag(SettingsTestTags.LANGUAGE_SHEET)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, str(R.string.settings_language)))
        compose.onNodeWithTag(SettingsTestTags.languageOption(AppLanguage.SYSTEM))
            .assertTextEquals(str(R.string.settings_language_system))
            .assertIsSelected()
        compose.onNodeWithTag(SettingsTestTags.languageOption(AppLanguage.VIETNAMESE))
            .assertTextEquals("Tiếng Việt")
            .assertIsNotSelected()
        compose.onNodeWithTag(SettingsTestTags.languageOption(AppLanguage.ENGLISH))
            .assertTextEquals("English")
            .assertIsNotSelected()
    }

    @Test
    fun selectLanguage_isSentOnlyAfterTheSheetIsHidden() {
        showInteractive()
        compose.onNodeWithTag(SettingsTestTags.LANGUAGE).performClick()
        compose.waitForIdle()
        events.clear()

        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(SettingsTestTags.languageOption(AppLanguage.ENGLISH)).performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        // The radio has moved, the sheet is still sliding down.
        compose.onNodeWithTag(SettingsTestTags.languageOption(AppLanguage.ENGLISH)).assertIsSelected()
        assertTrue(events.isEmpty())

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf<SettingsEvent>(SettingsEvent.SelectLanguage(AppLanguage.ENGLISH)), events)
        compose.onNodeWithTag(SettingsTestTags.LANGUAGE_SHEET).assertDoesNotExist()
        compose.onNodeWithTag(SettingsTestTags.LANGUAGE).assertTextEquals(str(R.string.settings_language), "English")
    }

    @Test
    fun selectVideoFormat_isSentOnTap_andSheetCloses() {
        showInteractive()
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT).performClick()
        compose.onNodeWithTag(SettingsTestTags.videoFormatOption(VideoContainer.MP4)).assertTextEquals("MP4").assertIsSelected()
        compose.onNodeWithTag(SettingsTestTags.videoFormatOption(VideoContainer.MKV)).assertTextEquals("MKV").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf(
                SettingsEvent.OpenPicker(SettingsPicker.VIDEO_FORMAT),
                SettingsEvent.SelectVideoContainer(VideoContainer.MKV),
            ),
            events,
        )
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT_SHEET).assertDoesNotExist()
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT).assertTextEquals(str(R.string.settings_video_format), "MKV")
    }

    @Test
    fun sheet_canBeOpenedAgainAfterClosing() {
        showInteractive()
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT).performClick()
        compose.onNodeWithTag(SettingsTestTags.videoFormatOption(VideoContainer.MKV)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT).performClick()
        compose.onNodeWithTag(SettingsTestTags.videoFormatOption(VideoContainer.MKV)).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag(SettingsTestTags.videoFormatOption(VideoContainer.MP4)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SettingsTestTags.VIDEO_FORMAT).assertTextEquals(str(R.string.settings_video_format), "MP4")
    }

    // --- Engine, version, source, licenses ------------------------------------------------------------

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
