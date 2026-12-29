package com.example.audiobookstreamer.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audiobookstreamer.data.download.AndroidBookDownloadManager
import com.example.audiobookstreamer.data.library.BookCoverRepository
import com.example.audiobookstreamer.data.library.LibraryCollectionRepository
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ChapterCacheRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.webdav.WebDavClient
import com.example.audiobookstreamer.data.webdav.WebDavException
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
    private val downloadManager: AndroidBookDownloadManager? = null,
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
        downloadManager?.let { dm ->
            viewModelScope.launch {
                dm.downloadedBooks.collect { downloaded ->
                    _uiState.update { it.copy(downloadedBooksById = downloaded) }
                }
            }
            viewModelScope.launch {
                dm.activeDownloads.collect { active ->
                    _uiState.update { it.copy(activeDownloadsById = active) }
                }
            }
        }
        viewModelScope.launch {
            collectionRepository.observeCachedBooks().collect { cachedBooks ->
                _uiState.update { it.copy(allBooks = cachedBooks) }
                if (cachedBooks.isNotEmpty()) {
                    downloadManager?.rescanLocalDownloads(cachedBooks)
                    val bookIds = cachedBooks.map { it.bookId }
                    coverRepository.loadCachedPaths(bookIds)
                    scheduleCoverPrefetch(bookIds)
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
                .distinctUntilChangedBy { settings ->
                    settings.effectiveAccounts.map { acc ->
                        listOf(acc.id, acc.name, acc.baseUrl, acc.username, acc.password, acc.enabled, acc.isPrimary)
                    }
                }
                .collect { settings ->
                    latestSettings = settings
                    // Keep passwords out of UI state while exposing account names & hosts for Properties.
                    val safeAccounts = settings.effectiveAccounts.associate { acc ->
                        acc.id to acc.copy(password = "")
                    }
                    _uiState.update { it.copy(accountsById = safeAccounts) }
                    syncLibrary(settings)
                }
        }
    }

    fun refresh() {
        coverRepository.clearMissingMarkers()
        downloadManager?.rescanLastCatalog()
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
        val knownIds = _uiState.value.allBooks.mapTo(HashSet()) { it.bookId }
        _uiState.update {
            it.copy(
                selectionPurpose = SelectionPurpose.EDIT_COLLECTION,
                editingCollectionId = collectionId,
                selectedBookIds = current.bookIds.filterTo(LinkedHashSet()) { it in knownIds }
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

    fun removeBookFromCollection(collectionId: Long, bookId: String) {
        viewModelScope.launch {
            collectionRepository.removeBookFromCollection(collectionId, bookId)
        }
    }

    fun resetBookProgress(bookId: String) {
        viewModelScope.launch {
            progressRepository.resetProgress(bookId)
            runCatching { onSyncProgress() }
        }
    }

    fun markBookAsFinished(book: WebDavItem) {
        viewModelScope.launch {
            val existing = progressRepository.getProgress(book.bookId)
            val chapters = chapterCacheRepository?.getChapters(book.bookId).orEmpty()
            val chaptersEndMs = chapters.maxOfOrNull { it.endMs } ?: 0L
            val knownDuration = maxOf(existing?.durationMs ?: 0L, chaptersEndMs)
            progressRepository.markAsFinished(
                bookId = book.bookId,
                title = book.name,
                relativePath = book.relativePath,
                knownDurationMs = knownDuration
            )
            runCatching { onSyncProgress() }
        }
    }

    fun loadChapterCountForProperties(bookId: String) {
        if (bookId in _uiState.value.chapterCountByBookId) return
        viewModelScope.launch {
            val count = chapterCacheRepository?.getChapters(bookId)?.size ?: 0
            _uiState.update { state ->
                state.copy(chapterCountByBookId = state.chapterCountByBookId + (bookId to count))
            }
        }
    }

    private fun syncLibrary(settings: WebDavSettings) {
        val enabledAccounts = settings.enabledAccounts
        if (enabledAccounts.isEmpty()) {
            syncJob?.cancel()
            viewModelScope.launch {
                collectionRepository.clearCachedBooks()
            }
            _uiState.update { state ->
                state.copy(
                    isLoading = false,
                    errorMessage = "Add at least one WebDAV account in Settings to load your library.",
                    partialAccountWarning = null,
                    errorType = LibraryErrorType.MISSING_CREDENTIALS,
                    selectionPurpose = SelectionPurpose.NONE,
                    editingCollectionId = null,
                    selectedBookIds = emptySet()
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
                    partialAccountWarning = null,
                    errorType = LibraryErrorType.NONE
                )
            }

            val result = webDavClient.listAllAudiobooksAcrossAccounts(accounts = enabledAccounts)
            result.fold(
                onSuccess = { scan ->
                    collectionRepository.replaceCachedBooks(scan.books)
                    val warning = if (scan.accountErrors.isNotEmpty()) {
                        val failedNames = scan.accountErrors.keys.joinToString(", ")
                        "Couldn't refresh: $failedNames"
                    } else {
                        null
                    }
                    _uiState.update {
                        it.copy(
                            allBooks = scan.books,
                            isLoading = false,
                            errorMessage = null,
                            partialAccountWarning = warning,
                            errorType = LibraryErrorType.NONE
                        )
                    }
                    scheduleCoverPrefetch(scan.books.map { it.bookId })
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
                            partialAccountWarning = null,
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
        private val downloadManager: AndroidBookDownloadManager? = null,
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
                downloadManager,
                onSyncProgress
            ) as T
        }
    }
}
