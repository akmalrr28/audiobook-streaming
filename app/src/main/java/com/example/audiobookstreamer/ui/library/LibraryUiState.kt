package com.example.audiobookstreamer.ui.library

import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.model.WebDavItem

enum class LibraryErrorType {
    NONE,
    MISSING_CREDENTIALS,
    UNAUTHORIZED,
    NETWORK,
    OTHER
}

data class FolderBreadcrumb(
    val name: String,
    val url: String
)

/**
 * Immutable UI state for the WebDAV library browser and saved book progress indicators.
 */
data class LibraryUiState(
    val breadcrumbs: List<FolderBreadcrumb> = emptyList(),
    val items: List<WebDavItem> = emptyList(),
    val lastPlayedBook: BookProgressEntity? = null,
    val progressByBookId: Map<String, BookProgressEntity> = emptyMap(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val errorType: LibraryErrorType = LibraryErrorType.NONE
) {
    val canNavigateUp: Boolean
        get() = breadcrumbs.size > 1

    val currentPathLabel: String
        get() = if (breadcrumbs.isEmpty()) "Library" else breadcrumbs.joinToString(" / ") { it.name }
}
