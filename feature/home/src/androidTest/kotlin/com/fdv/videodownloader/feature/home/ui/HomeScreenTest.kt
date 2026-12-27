package com.fdv.videodownloader.feature.home.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fdv.videodownloader.core.common.ui.Formatters
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.FormatOption
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.feature.home.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.fdv.videodownloader.core.common.R as CommonR

/**
 * Compose UI tests for [HomeScreen] with fake state (no ViewModel, no engine).
 * Strings are read from resources so the test passes in both English and Vietnamese.
 */
@RunWith(AndroidJUnit4::class)
class HomeScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<HomeEvent>()

    private fun str(@StringRes id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun show(state: HomeUiState) {
        compose.setContent {
            FdvTheme { HomeScreen(uiState = state, onEvent = { events += it }) }
        }
    }

    private val link = "https://youtu.be/k3Xb9Qm2LwE"
    private val media = MediaPreview(
        title = "Cách pha cà phê phin tại nhà cho người mới bắt đầu",
        uploader = "Nhật ký nấu ăn",
        thumbnailUrl = null,
        durationSeconds = 768,
    )
    private val sheet = FormatSheetState(
        videoOptions = listOf(
            FormatOption(FormatChoice.Video(1080), 142_000_000),
            FormatOption(FormatChoice.Video(720), 78_400_000),
            FormatOption(FormatChoice.Video(360), null),
        ),
        audioOptions = listOf(
            FormatOption(FormatChoice.Audio(AudioContainer.M4A), 12_300_000),
            FormatOption(FormatChoice.Audio(AudioContainer.MP3), 18_400_000),
        ),
        selected = FormatChoice.Video(1080),
    )

    // --- Main flow: empty -> type link -> preview -> format sheet ---------------------------------

    @Test
    fun mainFlow_emptyToPreviewToFormatSheet() {
        var state by mutableStateOf(HomeUiState())
        compose.setContent {
            FdvTheme {
                HomeScreen(
                    uiState = state,
                    onEvent = { event ->
                        events += event
                        // Minimal stand-in for HomeViewModel.
                        state = when (event) {
                            is HomeEvent.InputChanged -> state.copy(input = event.text)
                            HomeEvent.Submit -> state.copy(platform = Platform.YOUTUBE, result = HomeResult.Loading)
                            HomeEvent.OpenFormatSheet -> state.copy(formatSheet = sheet)
                            else -> state
                        }
                    },
                )
            }
        }

        // Empty: only the field with "Paste"; no preview, no Download button.
        compose.onNodeWithTag(HomeTestTags.LINK_FIELD).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.PASTE).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.CLEAR).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.DOWNLOAD_BUTTON).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.PREVIEW).assertDoesNotExist()

        // Type + IME Go.
        compose.onNodeWithTag(HomeTestTags.LINK_FIELD).performTextInput(link)
        compose.onNodeWithTag(HomeTestTags.CLEAR).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.PASTE).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.LINK_FIELD).performImeAction()
        assertTrue(events.contains(HomeEvent.Submit))

        // Loading: skeleton + platform label, still no Download button.
        compose.onNodeWithTag(HomeTestTags.SKELETON).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.SUPPORT_LINE).assertTextEquals("YouTube")
        compose.onNodeWithTag(HomeTestTags.DOWNLOAD_BUTTON).assertDoesNotExist()

        // Engine returns the preview.
        compose.runOnIdle { state = state.copy(result = HomeResult.Preview(media)) }
        compose.onNodeWithTag(HomeTestTags.SKELETON).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.PREVIEW_TITLE).assertTextEquals(media.title)
        compose.onNodeWithTag(HomeTestTags.DOWNLOAD_BUTTON).assertIsDisplayed().performClick()

        // Format sheet with both groups and the preselected row.
        compose.onNodeWithTag(HomeTestTags.FORMAT_SHEET).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.home_format_group_video)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.home_format_group_audio)).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Video(1080))).assertIsSelected()
        compose.onNodeWithTag(HomeTestTags.FORMAT_CONFIRM).assertIsDisplayed()
        assertEquals(HomeEvent.OpenFormatSheet, events.last())
    }

    // --- Single states --------------------------------------------------------------------------

    @Test
    fun paste_emitsPastedEvent() {
        show(HomeUiState())
        compose.onNodeWithTag(HomeTestTags.PASTE).assertTextEquals(str(R.string.home_action_paste)).performClick()
        assertTrue(events.single() is HomeEvent.Pasted)
    }

    @Test
    fun clear_emitsClearInput() {
        show(HomeUiState(input = link, platform = Platform.YOUTUBE, result = HomeResult.Preview(media)))
        compose.onNodeWithContentDescriptionOf(R.string.home_cd_clear_link).performClick()
        assertEquals(HomeEvent.ClearInput, events.single())
    }

    @Test
    fun invalidLink_showsErrorOnSupportLine() {
        show(HomeUiState(input = "video nấu ăn", inputError = ErrorCode.INVALID_URL))
        compose.onNodeWithTag(HomeTestTags.SUPPORT_LINE).assertTextEquals(str(CommonR.string.error_invalid_url))
        compose.onNodeWithTag(HomeTestTags.PREVIEW).assertDoesNotExist()
    }

    @Test
    fun playlist_showsPlaylistError() {
        show(HomeUiState(input = "https://www.youtube.com/playlist?list=PL1", inputError = ErrorCode.PLAYLIST_NOT_SUPPORTED))
        compose.onNodeWithTag(HomeTestTags.SUPPORT_LINE)
            .assertTextEquals(str(CommonR.string.error_playlist_not_supported))
    }

    @Test
    fun preview_showsUploaderAndDuration() {
        show(HomeUiState(input = link, platform = Platform.YOUTUBE, result = HomeResult.Preview(media)))
        compose.onNodeWithTag(HomeTestTags.PREVIEW_META).assertTextEquals("Nhật ký nấu ăn · 12:48")
        compose.onNodeWithTag(HomeTestTags.SUPPORT_LINE).assertTextEquals("YouTube")
    }

    @Test
    fun preview_withoutUploaderAndDuration_hidesMetaLine() {
        show(
            HomeUiState(
                input = link,
                platform = Platform.TIKTOK,
                result = HomeResult.Preview(media.copy(uploader = null, durationSeconds = null)),
            ),
        )
        compose.onNodeWithTag(HomeTestTags.PREVIEW_META).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.DOWNLOAD_BUTTON).assertIsDisplayed()
    }

    @Test
    fun preview_longDuration_usesHourFormat() {
        show(HomeUiState(input = link, result = HomeResult.Preview(media.copy(uploader = null, durationSeconds = 3_725))))
        compose.onNodeWithTag(HomeTestTags.PREVIEW_META).assertTextEquals("1:02:05")
    }

    @Test
    fun extractorError_showsUpdateAndRetry_withShortLabel() {
        show(
            HomeUiState(
                input = link,
                platform = Platform.YOUTUBE,
                result = HomeResult.Error(ErrorCode.EXTRACTOR_ERROR, ErrorActions(showUpdateEngine = true, showRetry = true)),
            ),
        )
        compose.onNodeWithTag(HomeTestTags.ERROR_MESSAGE).assertTextEquals(str(CommonR.string.error_extractor))
        // The in-place button reads "Update" / "Cập nhật", not "Update engine".
        compose.onNodeWithTag(HomeTestTags.ERROR_UPDATE).assertTextEquals(str(CommonR.string.action_update_engine))
        compose.onNodeWithTag(HomeTestTags.ERROR_UPDATE).performClick()
        compose.onNodeWithTag(HomeTestTags.ERROR_RETRY).performClick()
        assertEquals(listOf(HomeEvent.UpdateEngine, HomeEvent.Retry), events)
        compose.onNodeWithTag(HomeTestTags.DOWNLOAD_BUTTON).assertDoesNotExist()
    }

    @Test
    fun networkError_showsRetryOnly() {
        show(
            HomeUiState(
                input = link,
                result = HomeResult.Error(ErrorCode.NETWORK, ErrorActions(showUpdateEngine = false, showRetry = true)),
            ),
        )
        compose.onNodeWithTag(HomeTestTags.ERROR_MESSAGE).assertTextEquals(str(CommonR.string.error_network))
        compose.onNodeWithTag(HomeTestTags.ERROR_RETRY).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.ERROR_UPDATE).assertDoesNotExist()
    }

    @Test
    fun loginRequired_showsMessageWithoutButtons() {
        show(
            HomeUiState(
                input = "https://www.instagram.com/reel/Cx1AbCdEfGh/",
                platform = Platform.INSTAGRAM,
                result = HomeResult.Error(ErrorCode.LOGIN_REQUIRED, ErrorActions(showUpdateEngine = false, showRetry = false)),
            ),
        )
        compose.onNodeWithTag(HomeTestTags.ERROR_MESSAGE).assertTextEquals(str(CommonR.string.error_login_required))
        compose.onNodeWithTag(HomeTestTags.ERROR_RETRY).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.ERROR_UPDATE).assertDoesNotExist()
    }

    @Test
    fun updatingEngine_replacesButtonsWithStatus() {
        show(
            HomeUiState(
                input = link,
                result = HomeResult.Error(
                    ErrorCode.EXTRACTOR_ERROR,
                    ErrorActions(showUpdateEngine = true, showRetry = true, updatingEngine = true),
                ),
            ),
        )
        compose.onNodeWithTag(HomeTestTags.ERROR_UPDATING).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.home_status_updating)).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.ERROR_UPDATE).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.ERROR_RETRY).assertDoesNotExist()
    }

    // --- Format sheet -----------------------------------------------------------------------------

    @Test
    fun formatSheet_selectAndConfirm() {
        show(HomeUiState(input = link, result = HomeResult.Preview(media), formatSheet = sheet))
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Video(720))).assertIsNotSelected()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Audio(AudioContainer.MP3)))
            .assertTextContains("MP3", substring = true)
            .performClick()
        compose.onNodeWithTag(HomeTestTags.FORMAT_CONFIRM)
            .assertTextEquals(str(R.string.home_action_start_download))
            .assertIsEnabled()
            .performClick()
        assertEquals(
            listOf(HomeEvent.SelectFormat(FormatChoice.Audio(AudioContainer.MP3)), HomeEvent.ConfirmDownload),
            events,
        )
        compose.onNodeWithTag(HomeTestTags.FORMAT_NO_SPACE).assertDoesNotExist()
    }

    @Test
    fun formatSheet_rowLabelsAndSizes() {
        show(HomeUiState(input = link, result = HomeResult.Preview(media), formatSheet = sheet))
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Video(1080))).assertTextContains("1080p", substring = true)
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Audio(AudioContainer.M4A))).assertTextContains("M4A", substring = true)
        // Unknown size: label only.
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Video(360))).assertTextEquals("360p")
    }

    @Test
    fun formatSheet_notEnoughSpace_showsLine() {
        show(HomeUiState(input = link, result = HomeResult.Preview(media), formatSheet = sheet.copy(notEnoughSpace = true)))
        compose.onNodeWithTag(HomeTestTags.FORMAT_NO_SPACE).assertTextEquals(str(CommonR.string.error_no_space))
    }

    @Test
    fun formatSheet_submitting_disablesConfirm() {
        show(HomeUiState(input = link, result = HomeResult.Preview(media), formatSheet = sheet.copy(submitting = true)))
        compose.onNodeWithTag(HomeTestTags.FORMAT_CONFIRM).assertIsNotEnabled()
    }

    @Test
    fun formatSheet_singleVideoFormat_hasOneVideoRowAndBothAudioRows() {
        val single = sheet.copy(videoOptions = listOf(FormatOption(FormatChoice.Video(720), null)), selected = FormatChoice.Video(720))
        show(HomeUiState(input = link, result = HomeResult.Preview(media), formatSheet = single))
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Video(720))).assertIsSelected()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Video(1080))).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Audio(AudioContainer.M4A))).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Audio(AudioContainer.MP3))).assertIsDisplayed()
    }

    // --- Direct files and Pixeldrain ----------------------------------------------------------------

    private val locale get() = InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.locales[0]

    @Test
    fun formatSheet_originalVideo_showsOriginalWithSizeAndAudioRows() {
        val original = FormatSheetState(
            videoOptions = listOf(FormatOption(FormatChoice.Original, 163_000_000)),
            audioOptions = listOf(
                FormatOption(FormatChoice.Audio(AudioContainer.M4A), null),
                FormatOption(FormatChoice.Audio(AudioContainer.MP3), null),
            ),
            selected = FormatChoice.Original,
        )
        show(HomeUiState(input = link, result = HomeResult.Preview(media), formatSheet = original))
        compose.onNodeWithText(str(R.string.home_format_group_video)).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Original))
            .assertIsSelected()
            .assertTextContains(str(CommonR.string.quality_original))
            .assertTextContains(Formatters.formatBytes(163_000_000, locale))
        // Direct files have no audio size: label only.
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Audio(AudioContainer.M4A))).assertTextEquals("M4A")
    }

    @Test
    fun formatSheet_originalAudio_hidesVideoGroup() {
        val audioOnly = FormatSheetState(
            videoOptions = emptyList(),
            audioOptions = listOf(FormatOption(FormatChoice.Original, 8_200_000)),
            selected = FormatChoice.Original,
        )
        show(HomeUiState(input = link, result = HomeResult.Preview(media), formatSheet = audioOnly))
        compose.onNodeWithText(str(R.string.home_format_group_video)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.home_format_group_audio)).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Original)).assertIsSelected()
    }

    @Test
    fun pixeldrainFile_metaIsSizeOnly() {
        show(
            HomeUiState(
                input = "https://pixeldrain.com/u/AbCd1234",
                platform = Platform.PIXELDRAIN,
                result = HomeResult.Preview(
                    MediaPreview("01.01 Sample clip (A)", null, null, null, sizeBytes = 163_000_000),
                ),
            ),
        )
        compose.onNodeWithTag(HomeTestTags.SUPPORT_LINE).assertTextEquals(str(CommonR.string.platform_pixeldrain))
        compose.onNodeWithTag(HomeTestTags.PREVIEW_META).assertTextEquals(Formatters.formatBytes(163_000_000, locale))
    }

    private val archive = MediaPreview(
        title = "Sample archive.zip",
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = null,
        sizeBytes = 1_800_000_000,
        archiveType = "ZIP",
    )

    @Test
    fun archivePreview_showsFullNameSizeAndType() {
        show(HomeUiState(input = "https://pixeldrain.com/u/AbCd1234", platform = Platform.PIXELDRAIN, result = HomeResult.Preview(archive)))
        compose.onNodeWithTag(HomeTestTags.PREVIEW_TITLE).assertTextEquals("Sample archive.zip")
        compose.onNodeWithTag(HomeTestTags.PREVIEW_META).assertTextEquals(Formatters.formatBytes(1_800_000_000, locale))
        // The type is drawn, but accessibility services do not read it: the name already ends with it.
        compose.onNodeWithText("ZIP", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("ZIP").assertDoesNotExist()
    }

    @Test
    fun mediaWithoutThumbnail_hasNoTypeLabel() {
        show(HomeUiState(input = link, result = HomeResult.Preview(media)))
        compose.onNodeWithText("MP4", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun formatSheet_archive_hasOneOriginalRowWithoutGroups() {
        val file = FormatSheetState(
            videoOptions = emptyList(),
            audioOptions = emptyList(),
            selected = FormatChoice.Original,
            fileOption = FormatOption(FormatChoice.Original, 1_800_000_000),
        )
        show(HomeUiState(input = link, result = HomeResult.Preview(archive), formatSheet = file))
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Original))
            .assertIsSelected()
            .assertTextEquals(str(CommonR.string.quality_original), Formatters.formatBytes(1_800_000_000, locale))
        compose.onNodeWithText(str(R.string.home_format_group_video)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.home_format_group_audio)).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.formatOption(FormatChoice.Audio(AudioContainer.M4A))).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.FORMAT_CONFIRM).performClick()
        assertEquals(HomeEvent.ConfirmDownload, events.single())
    }

    @Test
    fun listPreview_withoutThumbnail_showsArchiveType() {
        show(
            HomeUiState(
                input = "https://pixeldrain.com/l/ListId01",
                platform = Platform.PIXELDRAIN,
                result = HomeResult.ListPreview(
                    ListPreviewUi("Sample collection", thumbnailUrl = null, fileCount = 3, totalBytes = 5_300_000_000, archiveType = "RAR"),
                ),
            ),
        )
        compose.onNodeWithText("RAR", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun listPreview_showsCountAndTotal_andDownloadEmitsOpenFormatSheet() {
        show(
            HomeUiState(
                input = "https://pixeldrain.com/l/ListId01",
                platform = Platform.PIXELDRAIN,
                result = HomeResult.ListPreview(
                    ListPreviewUi(title = "Trailer 2024", thumbnailUrl = null, fileCount = 116, totalBytes = 8_400_000_000),
                ),
            ),
        )
        val count = InstrumentationRegistry.getInstrumentation().targetContext.resources
            .getQuantityString(R.plurals.home_list_file_count, 116, 116)
        compose.onNodeWithTag(HomeTestTags.LIST_PREVIEW).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.PREVIEW_TITLE).assertTextEquals("Trailer 2024")
        compose.onNodeWithTag(HomeTestTags.PREVIEW_META)
            .assertTextEquals("$count · ${Formatters.formatBytes(8_400_000_000, locale)}")
        compose.onNodeWithTag(HomeTestTags.DOWNLOAD_BUTTON).performClick()
        assertEquals(HomeEvent.OpenFormatSheet, events.single())
    }

    // --- Already downloaded dialog -----------------------------------------------------------------

    @Test
    fun alreadyDownloadedDialog_buttons() {
        show(HomeUiState(input = link, result = HomeResult.Preview(media), dialog = HomeDialog.AlreadyDownloaded(1)))
        compose.onNodeWithText(str(R.string.home_dialog_already_downloaded)).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.DIALOG_OPEN).assertTextEquals(str(R.string.home_action_open)).performClick()
        compose.onNodeWithTag(HomeTestTags.DIALOG_DOWNLOAD_AGAIN)
            .assertTextEquals(str(R.string.home_action_download_again))
            .performClick()
        assertEquals(listOf(HomeEvent.OpenExisting, HomeEvent.ConfirmRedownload), events)
    }

    @Test
    fun alreadyDownloadedDialog_archiveUsesFileWording() {
        show(
            HomeUiState(
                input = link,
                result = HomeResult.Preview(archive),
                dialog = HomeDialog.AlreadyDownloaded(1, isArchive = true),
            ),
        )
        compose.onNodeWithText(str(R.string.home_dialog_already_downloaded_file)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.home_dialog_already_downloaded)).assertDoesNotExist()
        compose.onNodeWithTag(HomeTestTags.DIALOG_OPEN).assertIsDisplayed()
        compose.onNodeWithTag(HomeTestTags.DIALOG_DOWNLOAD_AGAIN).assertIsDisplayed()
    }

    // --- Helpers --------------------------------------------------------------------------------------

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithContentDescriptionOf(@StringRes id: Int) =
        onNode(androidx.compose.ui.test.hasContentDescription(str(id)))
}
