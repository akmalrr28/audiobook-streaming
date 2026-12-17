package com.example.audiobookstreamer.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audiobookstreamer.data.library.BookCoverRepository
import com.example.audiobookstreamer.data.library.LibraryCollectionRepository
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ChapterCacheRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.webdav.WebDavClient
import com.example.audiobookstreamer.data.webdav.WebDavException
import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import com.example.audiobookstreamer.player.ChapterNavigator
import com.example.audiobookstreamer.ui.common.ChapterLabelFormatter
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Manages the flat .m4b audiobook catalog (recursively discovered from WebDAV and cached in Room),
 * saved playback progress, and local-only user collections with multi-select editing.
 */
class LibraryViewModel(
    private val settingsRepository: SettingsRepository,
    private val webDavClient: WebDavClient,
    private val progressRepository: ProgressRepository,
    private val collectionRepository: LibraryCollectionRepository,
    private val coverRepository: BookCoverRepository,
    private val chapterCacheRepository: ChapterCacheRepository? = null,
    private val onSyncProgress: suspend () -> Unit = {}
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private var latestSettings: WebDavSettings = WebDavSettings()
    private var syncJob: Job? = null
    private var coverPrefetchJob: Job? = null

    init {
        viewModelScope.launch {
            progressRepository.observeLastPlayed().collect { lastPlayed ->
                _uiState.update { it.copy(lastPlayedBook = lastPlayed) }
                if (lastPlayed != null) {
                    coverRepository.loadCachedPaths(listOf(lastPlayed.bookId))
                    val chapterLabel = resolveLastPlayedChapterLabel(
                        bookId = lastPlayed.bookId,
                        positionMs = lastPlayed.positionMs
                    )
                    _uiState.update { state ->
                        if (state.lastPlayedBook?.bookId == lastPlayed.bookId) {
                            state.copy(lastPlayedChapterLabel = chapterLabel)
                        } else {
                            state
                        }
                    }
                } else {
                    _uiState.update { it.copy(lastPlayedChapterLabel = null) }
                }
            }
        }
        viewModelScope.launch {
            progressRepository.observeAllByBookId().collect { progressMap ->
                _uiState.update { it.copy(progressByBookId = progressMap) }
            }
        }
        viewModelScope.launch {
            coverRepository.coverPaths.collect { coverMap ->
                _uiState.update { it.copy(coverPathsByBookId = coverMap) }
            }
        }
        viewModelScope.launch {
            collectionRepository.observeCachedBooks().collect { cachedBooks ->
                _uiState.update { it.copy(allBooks = cachedBooks) }
                if (cachedBooks.isNotEmpty()) {
                    coverRepository.loadCachedPaths(cachedBooks.map { it.url })
                    scheduleCoverPrefetch(cachedBooks.map { it.url })
                }
            }
        }
        viewModelScope.launch {
            collectionRepository.observeCollections().collect { collections ->
                _uiState.update { state ->
                    val stillValidSelected = state.selectedCollectionId?.takeIf { id ->
                        collections.any { it.id == id }
                    }
                    state.copy(
                        collections = collections,
                        selectedCollectionId = stillValidSelected
                    )
                }
            }
        }
        viewModelScope.launch {
            settingsRepository.settingsFlow
                .distinctUntilChangedBy { Triple(it.baseUrl, it.username, it.password) }
                .collect { settings ->
                    latestSettings = settings
                    syncLibrary(settings)
                }
        }
    }

    fun refresh() {
        coverRepository.clearMissingMarkers()
        syncLibrary(latestSettings)
        viewModelScope.launch { runCatching { onSyncProgress() } }
    }

    private fun scheduleCoverPrefetch(bookUrls: List<String>) {
        if (!latestSettings.hasCredentials || bookUrls.isEmpty()) return
        val prioritized = buildList {
            _uiState.value.lastPlayedBook?.bookId?.takeIf { it.isNotBlank() }?.let { add(it) }
            addAll(bookUrls)
        }.distinct()
        coverPrefetchJob?.cancel()
        coverPrefetchJob = viewModelScope.launch {
            coverRepository.prefetchMissingCovers(prioritized, latestSettings)
        }
    }

    fun selectCollection(collectionId: Long?) {
        _uiState.update {
            it.copy(selectedCollectionId = collectionId)
        }
    }

    fun startCreateCollectionSelection() {
        _uiState.update {
            it.copy(
                selectionPurpose = SelectionPurpose.CREATE_COLLECTION,
                editingCollectionId = null,
                selectedBookIds = emptySet()
            )
        }
    }

    fun startEditCollectionSelection(collectionId: Long) {
        val current = _uiState.value.collections.firstOrNull { it.id == collectionId } ?: return
        val knownUrls = _uiState.value.allBooks.mapTo(HashSet()) { it.url }
        _uiState.update {
            it.copy(
                selectionPurpose = SelectionPurpose.EDIT_COLLECTION,
                editingCollectionId = collectionId,
                selectedBookIds = current.bookIds.filterTo(LinkedHashSet()) { it in knownUrls }
            )
        }
    }

    fun startAddSelectionWithBook(bookId: String) {
        _uiState.update {
            it.copy(
                selectionPurpose = SelectionPurpose.ADD_TO_COLLECTION,
                editingCollectionId = null,
                selectedBookIds = setOf(bookId)
            )
        }
    }

    fun toggleBookSelection(bookId: String) {
        _uiState.update { state ->
            val updated = if (bookId in state.selectedBookIds) {
                state.selectedBookIds - bookId
            } else {
                state.selectedBookIds + bookId
            }
            state.copy(selectedBookIds = updated)
        }
    }

    fun exitSelectionMode() {
        _uiState.update {
            it.copy(
                selectionPurpose = SelectionPurpose.NONE,
                editingCollectionId = null,
                selectedBookIds = emptySet()
            )
        }
    }

    fun createCollectionFromSelection(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val pickedIds = _uiState.value.selectedBookIds
        viewModelScope.launch {
            val newId = collectionRepository.createCollection(trimmed, pickedIds)
            _uiState.update { state ->
                state.copy(
                    selectedCollectionId = newId ?: state.selectedCollectionId,
                    selectionPurpose = SelectionPurpose.NONE,
                    editingCollectionId = null,
                    selectedBookIds = emptySet()
                )
            }
        }
    }

    fun saveEditedCollectionSelection() {
        val collectionId = _uiState.value.editingCollectionId ?: return
        val pickedIds = _uiState.value.selectedBookIds
        viewModelScope.launch {
            collectionRepository.replaceCollectionBooks(collectionId, pickedIds)
            exitSelectionMode()
        }
    }

    fun addSelectionToExistingCollection(collectionId: Long) {
        val pickedIds = _uiState.value.selectedBookIds
        if (pickedIds.isEmpty()) {
            exitSelectionMode()
            return
        }
        viewModelScope.launch {
            collectionRepository.addBooksToCollection(collectionId, pickedIds)
            _uiState.update { state ->
                state.copy(
                    selectedCollectionId = collectionId,
                    selectionPurpose = SelectionPurpose.NONE,
                    editingCollectionId = null,
                    selectedBookIds = emptySet()
                )
            }
        }
    }

    fun renameCollection(collectionId: Long, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            collectionRepository.renameCollection(collectionId, trimmed)
        }
    }

    fun deleteCollection(collectionId: Long) {
        viewModelScope.launch {
            collectionRepository.deleteCollection(collectionId)
            _uiState.update { state ->
                if (state.selectedCollectionId == collectionId) {
                    state.copy(selectedCollectionId = null)
                } else {
                    state
                }
            }
        }
    }

    private fun syncLibrary(settings: WebDavSettings) {
        if (!settings.hasCredentials) {
            syncJob?.cancel()
            viewModelScope.launch {
                collectionRepository.clearCachedBooks()
            }
            _uiState.update { state ->
                state.copy(
                    isLoading = false,
                    errorMessage = "Add your WebDAV URL, username, and password in Settings to load your library.",
                    errorType = LibraryErrorType.MISSING_CREDENTIALS,
                    selectionPurpose = SelectionPurpose.NONE,
                    editingCollectionId = null,
                    selectedBookIds = emptySet()
                )
            }
            return
        }

        val normalizedRoot = WebDavUrlResolver.normalizeDirectoryUrl(settings.baseUrl)?.toString()
        if (normalizedRoot == null) {
            syncJob?.cancel()
            _uiState.update { state ->
                state.copy(
                    isLoading = false,
                    errorMessage = "Your WebDAV URL isn't valid. Check it in Settings.",
                    errorType = LibraryErrorType.OTHER
                )
            }
            return
        }

        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    errorType = LibraryErrorType.NONE
                )
            }

            val result = webDavClient.listAllAudiobooks(settings = settings)
            result.fold(
                onSuccess = { books ->
                    collectionRepository.replaceCachedBooks(books)
                    _uiState.update {
                        it.copy(
                            allBooks = books,
                            isLoading = false,
                            errorMessage = null,
                            errorType = LibraryErrorType.NONE
                        )
                    }
                    scheduleCoverPrefetch(books.map { it.url })
                },
                onFailure = { throwable ->
                    val type = when (throwable) {
                        is WebDavException.Unauthorized -> LibraryErrorType.UNAUTHORIZED
                        is WebDavException.Network -> LibraryErrorType.NETWORK
                        is WebDavException.InvalidConfig -> {
                            if (!latestSettings.hasCredentials) {
                                LibraryErrorType.MISSING_CREDENTIALS
                            } else {
                                LibraryErrorType.OTHER
                            }
                        }
                        else -> LibraryErrorType.OTHER
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = throwable.message ?: "Couldn't refresh your library. Try again.",
                            errorType = type
                        )
                    }
                }
            )
        }
    }

    private suspend fun resolveLastPlayedChapterLabel(
        bookId: String,
        positionMs: Long
    ): String? {
        val chapters = chapterCacheRepository?.getChapters(bookId).orEmpty()
        if (chapters.isEmpty()) return null
        val idx = ChapterNavigator.findActiveChapterIndex(chapters, positionMs) ?: return null
        val chapter = chapters.getOrNull(idx) ?: return null
        val formatted = ChapterLabelFormatter.format(
            chapterNumber = idx + 1,
            totalChapters = chapters.size,
            rawTitle = chapter.title
        )
        return if (formatted.distinctTitle != null) {
            "${formatted.positionLabel} · ${formatted.distinctTitle}"
        } else {
            formatted.positionLabel
        }
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val webDavClient: WebDavClient,
        private val progressRepository: ProgressRepository,
        private val collectionRepository: LibraryCollectionRepository,
        private val coverRepository: BookCoverRepository,
        private val chapterCacheRepository: ChapterCacheRepository? = null,
        private val onSyncProgress: suspend () -> Unit = {}
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(
                settingsRepository,
                webDavClient,
                progressRepository,
                collectionRepository,
                coverRepository,
                chapterCacheRepository,
                onSyncProgress
            ) as T
        }
    }
}
