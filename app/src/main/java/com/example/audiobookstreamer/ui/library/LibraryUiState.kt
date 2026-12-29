package com.example.audiobookstreamer.ui.library

import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.download.DownloadProgress
import com.example.audiobookstreamer.data.download.DownloadedBookRecord
import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem

enum class LibraryErrorType {
    NONE,
    MISSING_CREDENTIALS,
    UNAUTHORIZED,
    NETWORK,
    OTHER
}

enum class SelectionPurpose {
    NONE,
    CREATE_COLLECTION,
    EDIT_COLLECTION,
    ADD_TO_COLLECTION
}

/**
 * Immutable UI state for the unified multi-account Library and local-only custom collections.
 */
data class LibraryUiState(
    val allBooks: List<WebDavItem> = emptyList(),
    val accountsById: Map<String, WebDavAccount> = emptyMap(),
    val collections: List<BookCollection> = emptyList(),
    val selectedCollectionId: Long? = null,
    val selectionPurpose: SelectionPurpose = SelectionPurpose.NONE,
    val editingCollectionId: Long? = null,
    val selectedBookIds: Set<String> = emptySet(),
    val lastPlayedBook: BookProgressEntity? = null,
    val lastPlayedChapterLabel: String? = null,
    val progressByBookId: Map<String, BookProgressEntity> = emptyMap(),
    val coverPathsByBookId: Map<String, String> = emptyMap(),
    val chapterCountByBookId: Map<String, Int> = emptyMap(),
    val downloadedBooksById: Map<String, DownloadedBookRecord> = emptyMap(),
    val activeDownloadsById: Map<String, DownloadProgress> = emptyMap(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val partialAccountWarning: String? = null,
    val errorType: LibraryErrorType = LibraryErrorType.NONE
) {
    val isSelectionMode: Boolean
        get() = selectionPurpose != SelectionPurpose.NONE

    val activeCollection: BookCollection?
        get() = selectedCollectionId?.let { id -> collections.firstOrNull { it.id == id } }

    val visibleBooks: List<WebDavItem>
        get() {
            if (isSelectionMode) return allBooks
            val collection = activeCollection ?: return allBooks
            return allBooks.filter { it.bookId in collection.bookIds }
        }

    fun visibleCountFor(collection: BookCollection): Int {
        if (allBooks.isEmpty()) return collection.bookIds.size
        val knownIds = allBooks.mapTo(HashSet(allBooks.size)) { it.bookId }
        return collection.bookIds.count { it in knownIds }
    }
}
