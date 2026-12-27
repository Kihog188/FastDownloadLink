package com.fdv.videodownloader.feature.downloads.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.DownloadStatus
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.Platform
import com.fdv.videodownloader.feature.downloads.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.fdv.videodownloader.core.common.R as CommonR

/** Compose UI tests for [DownloadsScreen] with fake state. Strings come from resources (vi / en). */
@RunWith(AndroidJUnit4::class)
class DownloadsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<DownloadsEvent>()

    private fun str(@StringRes id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun show(state: DownloadsUiState) {
        compose.setContent {
            FdvTheme { DownloadsScreen(uiState = state, onEvent = { events += it }) }
        }
    }

    private fun active(
        id: Long,
        status: DownloadStatus,
        progress: Float? = null,
        errorCode: ErrorCode? = null,
        inlineAction: InlineAction? = null,
        choice: FormatChoice = FormatChoice.Video(720),
    ) = ActiveItemUi(
        id = id,
        title = "Video $id",
        platform = Platform.YOUTUBE,
        thumbnailUrl = null,
        choice = choice,
        status = status,
        progress = progress,
        bytesPerSecond = if (status == DownloadStatus.DOWNLOADING) 2_400_000 else null,
        etaSeconds = if (status == DownloadStatus.DOWNLOADING) 18 else null,
        errorCode = errorCode,
        inlineAction = inlineAction,
    )

    private val completed = listOf(
        CompletedGroup(
            DayLabel.Today,
            listOf(
                CompletedItemUi(10, "Done video", Platform.TIKTOK, null, FormatChoice.Video(1080), 24_600_000, fileMissing = false),
                CompletedItemUi(11, "Gone video", Platform.X, null, FormatChoice.Audio(AudioContainer.MP3), null, fileMissing = true),
            ),
        ),
    )

    // --- Tabs ----------------------------------------------------------------------------------------

    @Test
    fun opensOnActiveTab_andTabsSwitch() {
        var state by mutableStateOf(DownloadsUiState(isLoading = false, completedGroups = completed))
        compose.setContent {
            FdvTheme {
                DownloadsScreen(
                    uiState = state,
                    onEvent = {
                        events += it
                        if (it is DownloadsEvent.SelectTab) state = state.copy(tab = it.tab)
                    },
                )
            }
        }
        compose.onNodeWithTag(DownloadsTestTags.tab(DownloadsTab.ACTIVE)).assertIsSelected()
            .assertTextEquals(str(R.string.downloads_tab_active))
        compose.onNodeWithTag(DownloadsTestTags.tab(DownloadsTab.COMPLETED)).assertIsNotSelected()
            .assertTextEquals(str(R.string.downloads_tab_done))
        // Active empty even though history exists: the screen still opens on Active.
        compose.onNodeWithTag(DownloadsTestTags.ACTIVE_EMPTY).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.downloads_active_empty)).assertIsDisplayed()

        compose.onNodeWithTag(DownloadsTestTags.tab(DownloadsTab.COMPLETED)).performClick()
        compose.onNodeWithTag(DownloadsTestTags.tab(DownloadsTab.COMPLETED)).assertIsSelected()
        compose.onNodeWithTag(DownloadsTestTags.completedRow(10)).assertIsDisplayed()
        assertTrue(events.contains(DownloadsEvent.SelectTab(DownloadsTab.COMPLETED)))
    }

    @Test
    fun loading_showsNothing() {
        show(DownloadsUiState(isLoading = true))
        compose.onNodeWithTag(DownloadsTestTags.ACTIVE_EMPTY).assertDoesNotExist()
        compose.onNodeWithTag(DownloadsTestTags.ACTIVE_LIST).assertDoesNotExist()
    }

    @Test
    fun completedEmpty_showsOneLine() {
        show(DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false))
        compose.onNodeWithTag(DownloadsTestTags.DONE_EMPTY).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.downloads_done_empty)).assertIsDisplayed()
    }

    // --- Active rows -----------------------------------------------------------------------------------

    @Test
    fun downloadingRow_showsProgressSpeedEta_andCloseCancels() {
        show(DownloadsUiState(isLoading = false, active = listOf(active(1, DownloadStatus.DOWNLOADING, progress = 0.62f))))
        // Active rows are not clickable, so their texts are separate nodes (no merged row text).
        compose.onNodeWithTag(DownloadsTestTags.activeRow(1)).assertIsDisplayed()
        compose.onNodeWithText("Video 1").assertIsDisplayed()
        compose.onNodeWithText("YouTube · 720p").assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.activeRowProgress(1))
            .assert(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.62f, 0f..1f)))
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(1))
            .assertTextContains("62%", substring = true)
            .assertTextContains(str(R.string.downloads_eta, "0:18"), substring = true)
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(1)).assertDoesNotExist()
        compose.onNodeWithTag(DownloadsTestTags.activeRowClose(1))
            .assertContentDescriptionEquals(str(R.string.downloads_cd_cancel))
            .performClick()
        assertEquals(DownloadsEvent.Cancel(1), events.single())
    }

    @Test
    fun processingAndQueuedRows_showStatusLabels() {
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(active(2, DownloadStatus.PROCESSING), active(3, DownloadStatus.QUEUED)),
            ),
        )
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(2))
            .assertTextEquals(str(CommonR.string.status_processing))
        compose.onNodeWithTag(DownloadsTestTags.activeRowProgress(2)).assertExists()
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(3))
            .assertTextEquals(str(CommonR.string.status_waiting))
        compose.onNodeWithTag(DownloadsTestTags.activeRowProgress(3)).assertDoesNotExist()
        compose.onNodeWithTag(DownloadsTestTags.activeRowClose(3)).performClick()
        assertEquals(DownloadsEvent.Cancel(3), events.single())
    }

    @Test
    fun convertingRow_showsLabelAndPercent_noSpeedOrEta_andCloseCancels() {
        show(DownloadsUiState(isLoading = false, active = listOf(active(40, DownloadStatus.CONVERTING, progress = 0.45f))))
        val label = str(CommonR.string.status_converting)
        compose.onNodeWithTag(DownloadsTestTags.activeRow(40)).assertIsDisplayed()
        // Bar and status text are one accessibility node: "<label>, 45%", the percent only as the state.
        compose.onNodeWithTag(DownloadsTestTags.activeRowProgress(40))
            .assertIsDisplayed()
            .assert(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.45f, 0f..1f)))
            .assertContentDescriptionEquals(label)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "45%"))
        // The visible "<label> · 45%" text is drawn, but it is cleared from the semantics tree that accessibility
        // services read (the merged tree), so it is not a second node and the percent is read once.
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(40), useUnmergedTree = true)
            .assertTextEquals("$label · 45%")
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(40)).assertDoesNotExist()
        compose.onNodeWithText("45%", substring = true).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.downloads_eta, "0:18"), substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(40)).assertDoesNotExist()
        compose.onNodeWithTag(DownloadsTestTags.activeRowClose(40))
            .assertContentDescriptionEquals(str(R.string.downloads_cd_cancel))
            .performClick()
        assertEquals(DownloadsEvent.Cancel(40), events.single())
    }

    @Test
    fun convertingRow_unknownProgress_isIndeterminateWithoutPercent() {
        show(DownloadsUiState(isLoading = false, active = listOf(active(41, DownloadStatus.CONVERTING))))
        compose.onNodeWithTag(DownloadsTestTags.activeRowProgress(41))
            .assert(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertContentDescriptionEquals(str(CommonR.string.status_converting))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        compose.onNodeWithText("%", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(DownloadsTestTags.activeRowClose(41))
            .assertContentDescriptionEquals(str(R.string.downloads_cd_cancel))
            .performClick()
        assertEquals(DownloadsEvent.Cancel(41), events.single())
    }

    @Test
    fun failedRow_showsErrorAndRetry_andCloseRemoves() {
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(active(4, DownloadStatus.FAILED, errorCode = ErrorCode.NETWORK, inlineAction = InlineAction.RETRY)),
            ),
        )
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(4))
            .assertTextEquals(str(CommonR.string.error_network))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(4))
            .assertTextEquals(str(CommonR.string.action_retry))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(4)).performClick()
        compose.onNodeWithTag(DownloadsTestTags.activeRowClose(4))
            .assertContentDescriptionEquals(str(R.string.downloads_cd_remove))
            .performClick()
        assertEquals(
            listOf(DownloadsEvent.InlineActionClicked(4, InlineAction.RETRY), DownloadsEvent.Remove(4)),
            events,
        )
    }

    @Test
    fun extractorErrorRow_updateButtonUsesShortLabel() {
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(
                    active(5, DownloadStatus.FAILED, errorCode = ErrorCode.EXTRACTOR_ERROR, inlineAction = InlineAction.UPDATE_ENGINE),
                ),
            ),
        )
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(5))
            .assertTextEquals(str(CommonR.string.error_extractor))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(5))
            .assertTextEquals(str(CommonR.string.action_update_engine))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(5)).performClick()
        assertEquals(DownloadsEvent.InlineActionClicked(5, InlineAction.UPDATE_ENGINE), events.single())
    }

    @Test
    fun updatingRow_showsSpinnerText_noButton() {
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(
                    active(5, DownloadStatus.FAILED, errorCode = ErrorCode.EXTRACTOR_ERROR, inlineAction = InlineAction.UPDATING_ENGINE),
                ),
            ),
        )
        compose.onNodeWithTag(DownloadsTestTags.activeRowUpdating(5)).assertExists()
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(5)).assertDoesNotExist()
    }

    @Test
    fun canceledAndInterruptedRows() {
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(
                    active(6, DownloadStatus.CANCELED, inlineAction = InlineAction.DOWNLOAD_AGAIN),
                    active(7, DownloadStatus.INTERRUPTED, inlineAction = InlineAction.RETRY),
                ),
            ),
        )
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(6))
            .assertTextEquals(str(CommonR.string.status_cancelled))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(6))
            .assertTextEquals(str(R.string.downloads_action_download_again))
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(7))
            .assertTextEquals(str(CommonR.string.status_interrupted))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(7))
            .assertTextEquals(str(CommonR.string.action_retry))
    }

    @Test
    fun storageDeniedRow_opensSettings() {
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(
                    active(8, DownloadStatus.FAILED, errorCode = ErrorCode.STORAGE_PERMISSION_DENIED, inlineAction = InlineAction.OPEN_SETTINGS),
                ),
            ),
        )
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(8))
            .assertTextEquals(str(CommonR.string.action_open_settings))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(8)).performClick()
        assertEquals(DownloadsEvent.InlineActionClicked(8, InlineAction.OPEN_SETTINGS), events.single())
    }

    @Test
    fun notificationsOff_rowWithTurnOn_evenWhenEmpty() {
        show(DownloadsUiState(isLoading = false, notificationsDisabled = true))
        compose.onNodeWithTag(DownloadsTestTags.NOTIFICATIONS_OFF).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.downloads_notifications_off)).assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.ACTIVE_EMPTY).assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.NOTIFICATIONS_ENABLE)
            .assertTextEquals(str(R.string.downloads_action_enable))
            .performClick()
        assertEquals(DownloadsEvent.EnableNotifications, events.single())
    }

    // --- Completed rows -----------------------------------------------------------------------------

    @Test
    fun completedRows_metaAndTapOpens() {
        show(DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false, completedGroups = completed))
        compose.onNodeWithText(str(R.string.downloads_date_today)).assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.completedRow(10)).assertTextContains("TikTok · 1080p", substring = true)
        compose.onNodeWithTag(DownloadsTestTags.completedRow(11))
            .assertTextContains(str(R.string.downloads_file_missing), substring = true)
        compose.onNodeWithTag(DownloadsTestTags.completedRow(10)).performClick()
        assertEquals(DownloadsEvent.OpenItem(10), events.single())
    }

    @Test
    fun completedMenu_shareCopyDelete() {
        show(DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false, completedGroups = completed))
        compose.onNodeWithTag(DownloadsTestTags.completedRowMore(10))
            .assertContentDescriptionEquals(str(R.string.downloads_cd_more))
            .performClick()
        compose.onNodeWithTag(DownloadsTestTags.MENU_SHARE).assertTextEquals(str(R.string.downloads_menu_share))
        compose.onNodeWithTag(DownloadsTestTags.MENU_COPY_LINK).assertTextEquals(str(R.string.downloads_menu_copy_link))
        compose.onNodeWithTag(DownloadsTestTags.MENU_DELETE).assertTextEquals(str(R.string.downloads_menu_delete)).performClick()
        assertEquals(DownloadsEvent.RequestDelete(10), events.single())
        compose.onNodeWithTag(DownloadsTestTags.MENU_DELETE).assertDoesNotExist()

        compose.onNodeWithTag(DownloadsTestTags.completedRowMore(10)).performClick()
        compose.onNodeWithTag(DownloadsTestTags.MENU_SHARE).performClick()
        compose.onNodeWithTag(DownloadsTestTags.completedRowMore(10)).performClick()
        compose.onNodeWithTag(DownloadsTestTags.MENU_COPY_LINK).performClick()
        assertEquals(listOf(DownloadsEvent.Share(10), DownloadsEvent.CopyLink(10)), events.drop(1))
    }

    // --- Original / Pixeldrain rows --------------------------------------------------------------------

    @Test
    fun pixeldrainActiveRows_showOriginalLabel_rateLimitedRetry() {
        val original = str(CommonR.string.quality_original)
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(
                    active(20, DownloadStatus.FAILED, errorCode = ErrorCode.RATE_LIMITED, inlineAction = InlineAction.RETRY, choice = FormatChoice.Original)
                        .copy(platform = Platform.PIXELDRAIN, title = "Clip A"),
                    active(21, DownloadStatus.QUEUED, choice = FormatChoice.Original)
                        .copy(platform = Platform.PIXELDRAIN, title = "Clip B"),
                ),
            ),
        )
        compose.onAllNodesWithText("Pixeldrain · $original").assertCountEquals(2)
        compose.onNodeWithTag(DownloadsTestTags.activeRowStatus(20))
            .assertTextEquals(str(CommonR.string.error_rate_limited))
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(20))
            .assertTextEquals(str(CommonR.string.action_retry))
            .performClick()
        compose.onNodeWithTag(DownloadsTestTags.activeRowAction(21)).assertDoesNotExist()
        assertEquals(DownloadsEvent.InlineActionClicked(20, InlineAction.RETRY), events.single())
    }

    @Test
    fun pixeldrainCompletedRow_metaIsPlatformOriginalSize() {
        val original = str(CommonR.string.quality_original)
        show(
            DownloadsUiState(
                tab = DownloadsTab.COMPLETED,
                isLoading = false,
                completedGroups = listOf(
                    CompletedGroup(
                        DayLabel.Today,
                        listOf(CompletedItemUi(30, "01.01 Sample clip (A)", Platform.PIXELDRAIN, null, FormatChoice.Original, 5_000_000, fileMissing = false)),
                    ),
                ),
            ),
        )
        compose.onNodeWithTag(DownloadsTestTags.completedRow(30))
            .assertTextContains("Pixeldrain · $original · ", substring = true)
        // No container or resolution next to the Original label.
        compose.onNodeWithText("MP4", substring = true).assertDoesNotExist()
        compose.onNodeWithText("1080p", substring = true).assertDoesNotExist()
    }

    @Test
    fun archiveActiveRow_showsFullNameAndType() {
        show(
            DownloadsUiState(
                isLoading = false,
                active = listOf(
                    active(50, DownloadStatus.DOWNLOADING, progress = 0.3f, choice = FormatChoice.Original)
                        .copy(platform = Platform.PIXELDRAIN, title = "Sample archive.zip", archiveType = "ZIP"),
                ),
            ),
        )
        compose.onNodeWithText("Sample archive.zip").assertIsDisplayed()
        compose.onNodeWithText("Pixeldrain · ${str(CommonR.string.quality_original)}").assertIsDisplayed()
        // Drawn in the thumbnail frame, not read by accessibility services.
        compose.onNodeWithText("ZIP", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("ZIP").assertDoesNotExist()
    }

    @Test
    fun archiveCompletedRows_showType_alsoWhenFileIsMissing() {
        show(
            DownloadsUiState(
                tab = DownloadsTab.COMPLETED,
                isLoading = false,
                completedGroups = listOf(
                    CompletedGroup(
                        DayLabel.Today,
                        listOf(
                            CompletedItemUi(
                                51, "Sample files.part1.rar", Platform.PIXELDRAIN, null, FormatChoice.Original, 5_000_000,
                                fileMissing = false, archiveType = "RAR",
                            ),
                            CompletedItemUi(
                                52, "Sample backup.7z", Platform.PIXELDRAIN, null, FormatChoice.Original, null,
                                fileMissing = true, archiveType = "7Z",
                            ),
                        ),
                    ),
                ),
            ),
        )
        compose.onNodeWithText("RAR", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("7Z", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.completedRow(52))
            .assertTextContains("Sample backup.7z")
            .assertTextContains(str(R.string.downloads_file_missing))
        compose.onNodeWithTag(DownloadsTestTags.completedRow(51)).performClick()
        assertEquals(DownloadsEvent.OpenItem(51), events.single())
    }

    @Test
    fun missingFileMenu_hasNoShare() {
        show(DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false, completedGroups = completed))
        compose.onNodeWithTag(DownloadsTestTags.completedRowMore(11)).performClick()
        compose.onNodeWithTag(DownloadsTestTags.MENU_SHARE).assertDoesNotExist()
        compose.onNodeWithTag(DownloadsTestTags.MENU_COPY_LINK).assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.MENU_DELETE).assertIsDisplayed()
    }

    // --- Dialogs ---------------------------------------------------------------------------------------

    @Test
    fun deleteDialog_historyOnlyPreselected_switchAndConfirm() {
        var state by mutableStateOf(
            DownloadsUiState(
                tab = DownloadsTab.COMPLETED,
                isLoading = false,
                completedGroups = completed,
                dialog = DownloadsDialog.ConfirmDelete(10),
            ),
        )
        compose.setContent {
            FdvTheme {
                DownloadsScreen(
                    uiState = state,
                    onEvent = {
                        events += it
                        if (it is DownloadsEvent.SetDeleteFile) {
                            state = state.copy(dialog = DownloadsDialog.ConfirmDelete(10, it.alsoDeleteFile))
                        }
                    },
                )
            }
        }
        compose.onNodeWithTag(DownloadsTestTags.DELETE_DIALOG).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.downloads_dialog_delete_title)).assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.DELETE_HISTORY_ONLY).assertIsSelected()
        compose.onNodeWithTag(DownloadsTestTags.DELETE_WITH_FILE).assertIsNotSelected().performClick()
        compose.onNodeWithTag(DownloadsTestTags.DELETE_WITH_FILE).assertIsSelected()
        compose.onNodeWithTag(DownloadsTestTags.DELETE_HISTORY_ONLY).assertIsNotSelected()
        compose.onNodeWithTag(DownloadsTestTags.DELETE_CONFIRM).assertTextEquals(str(R.string.downloads_action_delete)).performClick()
        assertEquals(listOf(DownloadsEvent.SetDeleteFile(true), DownloadsEvent.ConfirmDelete), events)
    }

    @Test
    fun deleteDialog_cancel() {
        show(DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false, completedGroups = completed, dialog = DownloadsDialog.ConfirmDelete(10)))
        compose.onNodeWithTag(DownloadsTestTags.DELETE_CANCEL).assertTextEquals(str(CommonR.string.action_cancel)).performClick()
        assertEquals(DownloadsEvent.DismissDialog, events.single())
    }

    @Test
    fun fileMissingDialog_redownloadAndRemove() {
        show(DownloadsUiState(tab = DownloadsTab.COMPLETED, isLoading = false, completedGroups = completed, dialog = DownloadsDialog.FileMissing(11)))
        compose.onNodeWithTag(DownloadsTestTags.FILE_MISSING_DIALOG).assertIsDisplayed()
        compose.onNodeWithTag(DownloadsTestTags.FILE_MISSING_REDOWNLOAD)
            .assertTextEquals(str(R.string.downloads_action_download_again))
            .performClick()
        compose.onNodeWithTag(DownloadsTestTags.FILE_MISSING_REMOVE)
            .assertTextEquals(str(R.string.downloads_action_remove_from_history))
            .performClick()
        assertEquals(listOf(DownloadsEvent.Redownload(11), DownloadsEvent.RemoveFromHistory(11)), events)
    }
}
