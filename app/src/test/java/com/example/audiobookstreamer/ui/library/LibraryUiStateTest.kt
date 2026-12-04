package com.example.audiobookstreamer.ui.library

import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.WebDavItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryUiStateTest {

    private val bookA = WebDavItem("Demon in White.m4b", "https://dav/a.m4b", "Audiobook/a.m4b", false, 100L)
    private val bookB = WebDavItem("Howling Dark.m4b", "https://dav/b.m4b", "Audiobook/b.m4b", false, 200L)
    private val bookC = WebDavItem("Iron Gold.m4b", "https://dav/c.m4b", "Audiobook/c.m4b", false, 300L)

    @Test
    fun `visibleBooks filters by active collection in normal mode and shows all books in selection mode`() {
        val sunEater = BookCollection(id = 1L, name = "Sun Eater", bookIds = setOf(bookA.url, bookB.url, "https://dav/deleted.m4b"))
        val state = LibraryUiState(
            allBooks = listOf(bookA, bookB, bookC),
            collections = listOf(sunEater),
            selectedCollectionId = 1L
        )

        assertFalse(state.isSelectionMode)
        assertEquals(listOf(bookA, bookB), state.visibleBooks)
        assertEquals(2, state.visibleCountFor(sunEater))

        // Entering selection mode exposes all books so user can add/remove any .m4b file.
        val editing = state.copy(
            selectionPurpose = SelectionPurpose.EDIT_COLLECTION,
            editingCollectionId = 1L,
            selectedBookIds = setOf(bookA.url, bookB.url)
        )
        assertTrue(editing.isSelectionMode)
        assertEquals(listOf(bookA, bookB, bookC), editing.visibleBooks)

        // Switching back to All shows full flat list.
        val allState = state.copy(selectedCollectionId = null)
        assertEquals(listOf(bookA, bookB, bookC), allState.visibleBooks)
    }
}
