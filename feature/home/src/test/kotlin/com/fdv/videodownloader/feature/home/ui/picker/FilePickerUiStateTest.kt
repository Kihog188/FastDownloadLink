package com.fdv.videodownloader.feature.home.ui.picker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePickerUiStateTest {

    private fun file(id: String, selected: Boolean = false, available: Boolean = true) =
        PickerFileUi(id, "File $id", 100, downloaded = false, selected = selected, available = available)

    @Test
    fun `counts and select all leave out unavailable files`() {
        val none = FilePickerUiState(files = listOf(file("a"), file("b", available = false), file("c")))
        assertEquals(2, none.totalCount)
        assertEquals(SelectAllState.OFF, none.selectAll)

        val some = none.copy(files = listOf(file("a", selected = true), file("b", available = false), file("c")))
        assertEquals(SelectAllState.INDETERMINATE, some.selectAll)

        val all = none.copy(files = listOf(file("a", selected = true), file("b", available = false), file("c", selected = true)))
        assertEquals(2, all.selectedCount)
        assertEquals(SelectAllState.ON, all.selectAll)
        assertTrue(all.canDownload)
    }

    @Test
    fun `an unavailable file never counts as selected`() {
        val state = FilePickerUiState(files = listOf(file("a"), file("b", selected = true, available = false)))
        assertEquals(0, state.selectedCount)
        assertFalse(state.canDownload)
    }
}
