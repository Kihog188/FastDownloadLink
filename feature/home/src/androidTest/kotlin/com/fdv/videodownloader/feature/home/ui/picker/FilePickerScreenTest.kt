package com.fdv.videodownloader.feature.home.ui.picker

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fdv.videodownloader.core.common.ui.Formatters
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme
import com.fdv.videodownloader.feature.home.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.fdv.videodownloader.core.common.R as CommonR

/**
 * Compose UI tests for [FilePickerScreen] with fake state (no ViewModel).
 * Strings come from resources so the test passes in both English and Vietnamese.
 */
@RunWith(AndroidJUnit4::class)
class FilePickerScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<FilePickerEvent>()
    private var backCount = 0

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val locale get() = context.resources.configuration.locales[0]

    private fun str(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    private val files = listOf(
        PickerFileUi("f1", "01.01 Sample clip (A)", 163_000_000, downloaded = false, selected = false),
        PickerFileUi("f2", "01.02 Sample clip (B)", 142_000_000, downloaded = false, selected = false),
        PickerFileUi("f3", "01.03 Sample clip (C)", 97_400_000, downloaded = true, selected = false),
    )
    private val opened = FilePickerUiState(listTitle = "Trailer 2024", files = files)

    private fun show(state: FilePickerUiState) {
        compose.setContent {
            FdvTheme {
                FilePickerScreen(uiState = state, onEvent = { events += it }, onBack = { backCount++ })
            }
        }
    }

    /** Same selection rules as the ViewModel, enough to drive the screen. */
    private fun showInteractive(initial: FilePickerUiState = opened) {
        var state by mutableStateOf(initial)
        compose.setContent {
            FdvTheme {
                FilePickerScreen(
                    uiState = state,
                    onEvent = { event ->
                        events += event
                        state = when (event) {
                            is FilePickerEvent.ToggleFile -> state.copy(
                                files = state.files.map { if (it.id == event.id) it.copy(selected = !it.selected) else it },
                                notEnoughSpace = false,
                            )
                            FilePickerEvent.ToggleAll -> {
                                val select = state.selectAll != SelectAllState.ON
                                state.copy(files = state.files.map { it.copy(selected = select) }, notEnoughSpace = false)
                            }
                            else -> state
                        }
                    },
                    onBack = { backCount++ },
                )
            }
        }
    }

    private fun selectAllHasState(expected: ToggleableState) =
        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, expected))

    // --- Main flow --------------------------------------------------------------------------------

    @Test
    fun opened_nothingSelected_downloadDisabled() {
        show(opened)
        compose.onNodeWithTag(FilePickerTestTags.SCREEN).assertIsDisplayed()
        selectAllHasState(ToggleableState.Off)
        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL)
            .assertTextContains(str(R.string.home_picker_select_all))
            .assertTextContains("0/3")
            .assertContentDescriptionEquals(str(R.string.home_picker_cd_selected_count, 0, 3))
        files.forEach { compose.onNodeWithTag(FilePickerTestTags.file(it.id)).assertIsOff() }
        compose.onNodeWithTag(FilePickerTestTags.DOWNLOAD)
            .assertTextContains(str(R.string.home_action_start_download))
            .assertIsNotEnabled()
        compose.onNodeWithTag(FilePickerTestTags.NO_SPACE).assertDoesNotExist()
    }

    @Test
    fun toggleFile_thenSelectAll_thenClearAll() {
        showInteractive()

        compose.onNodeWithTag(FilePickerTestTags.file("f2")).performClick()
        compose.onNodeWithTag(FilePickerTestTags.file("f2")).assertIsOn()
        selectAllHasState(ToggleableState.Indeterminate)
        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL).assertTextContains("1/3")
        compose.onNodeWithTag(FilePickerTestTags.DOWNLOAD).assertIsEnabled()

        // Partial -> select all.
        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL).performClick()
        selectAllHasState(ToggleableState.On)
        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL).assertTextContains("3/3")
        files.forEach { compose.onNodeWithTag(FilePickerTestTags.file(it.id)).assertIsOn() }

        // All -> clear all.
        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL).performClick()
        selectAllHasState(ToggleableState.Off)
        compose.onNodeWithTag(FilePickerTestTags.DOWNLOAD).assertIsNotEnabled()

        assertEquals(
            listOf(FilePickerEvent.ToggleFile("f2"), FilePickerEvent.ToggleAll, FilePickerEvent.ToggleAll),
            events,
        )
    }

    @Test
    fun download_emitsDownload() {
        show(opened.copy(files = files.map { it.copy(selected = it.id == "f1") }))
        compose.onNodeWithTag(FilePickerTestTags.DOWNLOAD).assertIsEnabled().performClick()
        assertEquals(listOf<FilePickerEvent>(FilePickerEvent.Download), events)
    }

    @Test
    fun adding_dropsRepeatedTaps() {
        show(opened.copy(files = files.map { it.copy(selected = true) }, adding = true))
        compose.onNodeWithTag(FilePickerTestTags.DOWNLOAD).performClick()
        assertTrue(events.isEmpty())
    }

    // --- Rows ---------------------------------------------------------------------------------------

    @Test
    fun rows_showSizeAndDownloadedLabel() {
        show(opened)
        val clipCSize = Formatters.formatBytes(97_400_000, locale)
        val downloaded = str(R.string.home_picker_downloaded)
        compose.onNodeWithTag(FilePickerTestTags.file("f3"))
            .assertTextContains("01.03 Sample clip (C)")
            .assertTextContains("$clipCSize · $downloaded")
            .assertContentDescriptionEquals("01.03 Sample clip (C), $clipCSize, $downloaded")
        compose.onNodeWithTag(FilePickerTestTags.file("f1"))
            .assertTextContains(Formatters.formatBytes(163_000_000, locale))
            .assertContentDescriptionEquals("01.01 Sample clip (A), ${Formatters.formatBytes(163_000_000, locale)}")
    }

    @Test
    fun unavailableRow_ignoresTaps_andIsLeftOutOfTheCount() {
        val locked = PickerFileUi(
            "f4", "Sample files.part2.rar", 2_100_000_000,
            downloaded = true, selected = false, isArchive = true, available = false,
        )
        showInteractive(opened.copy(files = files + locked))
        val size = Formatters.formatBytes(2_100_000_000, locale)
        val unavailable = str(R.string.home_picker_unavailable)
        compose.onNodeWithTag(FilePickerTestTags.file("f4"))
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertIsOff()
            // Replaces "Downloaded".
            .assertTextContains("$size · $unavailable")
            .assertContentDescriptionEquals("Sample files.part2.rar, $size, $unavailable")
            .performClick()
        assertTrue(events.isEmpty())

        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL).assertTextContains("0/3").performClick().assertTextContains("3/3")
        selectAllHasState(ToggleableState.On)
        compose.onNodeWithTag(FilePickerTestTags.file("f4")).assertIsOff()
    }

    @Test
    fun archiveName_isNeverCut_videoNameIsTwoLines() {
        val longName = "Sample files with a long descriptive name ".repeat(6)
        show(
            opened.copy(
                files = listOf(
                    PickerFileUi("v", longName + "video", 1_000_000, downloaded = false, selected = false),
                    PickerFileUi("a", longName + "part02.rar", 1_000_000, downloaded = false, selected = false, isArchive = true),
                ),
            ),
        )
        val video = textLayout(longName + "video")
        assertEquals(2, video.lineCount)
        assertTrue(video.isLineEllipsized(1))
        val archive = textLayout(longName + "part02.rar")
        assertTrue(archive.lineCount > 2)
        assertFalse(archive.hasVisualOverflow)
    }

    private fun textLayout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.first()
    }

    @Test
    fun longList_scrollsToLastRow_selectAllStaysVisible() {
        val many = (1..200).map { PickerFileUi("id$it", "File $it", it * 1_000_000L, downloaded = false, selected = false) }
        show(opened.copy(files = many))
        compose.onNodeWithTag(FilePickerTestTags.LIST).performScrollToKey("id200")
        compose.onNodeWithTag(FilePickerTestTags.file("id200")).assertIsDisplayed()
        compose.onNodeWithTag(FilePickerTestTags.SELECT_ALL).assertIsDisplayed().assertTextContains("0/200")
        compose.onNodeWithTag(FilePickerTestTags.DOWNLOAD).assertIsDisplayed()
    }

    // --- Not enough storage, back ---------------------------------------------------------------------

    @Test
    fun notEnoughSpace_showsLine_andSelectionChangeClearsIt() {
        showInteractive(opened.copy(files = files.map { it.copy(selected = true) }, notEnoughSpace = true))
        compose.onNodeWithTag(FilePickerTestTags.NO_SPACE)
            .assertTextContains(str(CommonR.string.error_no_space))
        compose.onNodeWithTag(FilePickerTestTags.DOWNLOAD).assertIsEnabled()

        compose.onNodeWithTag(FilePickerTestTags.file("f1")).performClick()
        compose.onNodeWithTag(FilePickerTestTags.NO_SPACE).assertDoesNotExist()
    }

    @Test
    fun back_invokesCallback() {
        show(opened)
        compose.onNodeWithContentDescription(str(R.string.home_cd_back)).performClick()
        assertEquals(1, backCount)
        assertTrue(events.isEmpty())
    }
}
