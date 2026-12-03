package com.example.audiobookstreamer.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.webdav.WebDavClient
import com.example.audiobookstreamer.data.webdav.WebDavException
import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Manages WebDAV folder traversal, directory listing state, and saved playback progress.
 */
class LibraryViewModel(
    private val settingsRepository: SettingsRepository,
    private val webDavClient: WebDavClient,
    private val progressRepository: ProgressRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private var latestSettings: WebDavSettings = WebDavSettings()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            progressRepository.observeLastPlayed().collect { lastPlayed ->
                _uiState.update { it.copy(lastPlayedBook = lastPlayed) }
            }
        }
        viewModelScope.launch {
            progressRepository.observeAllByBookId().collect { progressMap ->
                _uiState.update { it.copy(progressByBookId = progressMap) }
            }
        }
        viewModelScope.launch {
            settingsRepository.settingsFlow
                .distinctUntilChangedBy { Triple(it.baseUrl, it.username, it.password) }
                .collect { settings ->
                    latestSettings = settings
                    resetToRootAndLoad(settings)
                }
        }
    }

    fun openFolder(item: WebDavItem) {
        if (!item.isDirectory) return
        val updatedBreadcrumbs = _uiState.value.breadcrumbs + FolderBreadcrumb(
            name = item.name,
            url = item.url
        )
        _uiState.update {
            it.copy(
                breadcrumbs = updatedBreadcrumbs,
                items = emptyList(),
                errorMessage = null,
                errorType = LibraryErrorType.NONE
            )
        }
        loadFolder(item.url)
    }

    fun navigateUp() {
        val current = _uiState.value.breadcrumbs
        if (current.size <= 1) return
        val parentBreadcrumbs = current.dropLast(1)
        val parentUrl = parentBreadcrumbs.last().url
        _uiState.update {
            it.copy(
                breadcrumbs = parentBreadcrumbs,
                items = emptyList(),
                errorMessage = null,
                errorType = LibraryErrorType.NONE
            )
        }
        loadFolder(parentUrl)
    }

    fun refresh() {
        val targetUrl = _uiState.value.breadcrumbs.lastOrNull()?.url
        if (targetUrl != null) {
            loadFolder(targetUrl)
        } else {
            resetToRootAndLoad(latestSettings)
        }
    }

    private fun resetToRootAndLoad(settings: WebDavSettings) {
        if (!settings.hasCredentials) {
            loadJob?.cancel()
            _uiState.update { state ->
                state.copy(
                    breadcrumbs = emptyList(),
                    items = emptyList(),
                    isLoading = false,
                    errorMessage = "Add your WebDAV URL, username, and password in Settings to browse your library.",
                    errorType = LibraryErrorType.MISSING_CREDENTIALS
                )
            }
            return
        }

        val normalizedRoot = WebDavUrlResolver.normalizeDirectoryUrl(settings.baseUrl)?.toString()
        if (normalizedRoot == null) {
            loadJob?.cancel()
            _uiState.update { state ->
                state.copy(
                    breadcrumbs = emptyList(),
                    items = emptyList(),
                    isLoading = false,
                    errorMessage = "Your WebDAV URL isn't valid. Check it in Settings.",
                    errorType = LibraryErrorType.OTHER
                )
            }
            return
        }

        _uiState.update { state ->
            state.copy(
                breadcrumbs = listOf(FolderBreadcrumb(name = "Library", url = normalizedRoot)),
                items = emptyList(),
                isLoading = true,
                errorMessage = null,
                errorType = LibraryErrorType.NONE
            )
        }
        loadFolder(normalizedRoot)
    }

    private fun loadFolder(folderUrl: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    errorType = LibraryErrorType.NONE
                )
            }

            val result = webDavClient.listDirectory(
                settings = latestSettings,
                directoryUrl = folderUrl
            )
            result.fold(
                onSuccess = { items ->
                    _uiState.update {
                        it.copy(
                            items = items,
                            isLoading = false,
                            errorMessage = null,
                            errorType = LibraryErrorType.NONE
                        )
                    }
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
                            errorMessage = throwable.message ?: "Couldn't load this folder. Try again.",
                            errorType = type
                        )
                    }
                }
            )
        }
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val webDavClient: WebDavClient,
        private val progressRepository: ProgressRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(settingsRepository, webDavClient, progressRepository) as T
        }
    }
}
