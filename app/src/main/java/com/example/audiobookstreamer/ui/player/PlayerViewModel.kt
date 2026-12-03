package com.example.audiobookstreamer.ui.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.player.SingleFilePlayerController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Coordinates audiobook streaming playback, manual file path input, and saved progress.
 */
class PlayerViewModel(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val progressRepository: ProgressRepository
) : ViewModel() {

    private val playerController = SingleFilePlayerController(context, progressRepository)

    val playerState: StateFlow<PlayerUiState> = playerController.uiState

    val settingsState: StateFlow<WebDavSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = WebDavSettings()
    )

    private val _filePathInput = MutableStateFlow("")
    val filePathInput: StateFlow<String> = _filePathInput.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = settingsRepository.settingsFlow.first()
            if (_filePathInput.value.isEmpty() && saved.lastFilePath.isNotEmpty()) {
                _filePathInput.value = saved.lastFilePath
            }
        }
    }

    fun onFilePathChange(value: String) {
        _filePathInput.value = value
    }

    fun startStreaming() {
        val path = _filePathInput.value.trim()
        viewModelScope.launch {
            settingsRepository.saveLastFilePath(path)
            val latestSettings = settingsRepository.settingsFlow.first()
            playerController.loadAndPlay(latestSettings, path)
        }
    }

    fun openBook(item: WebDavItem) {
        val displayPath = item.relativePath.ifBlank { item.url }
        _filePathInput.value = displayPath
        viewModelScope.launch {
            settingsRepository.saveLastFilePath(displayPath)
            val latestSettings = settingsRepository.settingsFlow.first()
            playerController.loadAndPlay(
                settings = latestSettings,
                filePath = item.url,
                displayNameOverride = item.name,
                relativePathOverride = displayPath
            )
        }
    }

    fun resumeBook(book: BookProgressEntity) {
        val displayPath = book.relativePath.ifBlank { book.bookId }
        _filePathInput.value = displayPath
        viewModelScope.launch {
            settingsRepository.saveLastFilePath(displayPath)
            val latestSettings = settingsRepository.settingsFlow.first()
            playerController.loadAndPlay(
                settings = latestSettings,
                filePath = book.bookId,
                displayNameOverride = book.title,
                relativePathOverride = displayPath
            )
        }
    }

    fun togglePlayPause() {
        playerController.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        playerController.seekTo(positionMs)
    }

    fun previousChapter() {
        playerController.previousChapter()
    }

    fun nextChapter() {
        playerController.nextChapter()
    }

    fun setPlaybackSpeed(speed: Float) {
        playerController.setPlaybackSpeed(speed)
    }

    fun persistProgressNow() {
        playerController.persistProgressNow()
    }

    override fun onCleared() {
        playerController.release()
        super.onCleared()
    }

    class Factory(
        private val context: Context,
        private val settingsRepository: SettingsRepository,
        private val progressRepository: ProgressRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PlayerViewModel(
                context.applicationContext,
                settingsRepository,
                progressRepository
            ) as T
        }
    }
}
