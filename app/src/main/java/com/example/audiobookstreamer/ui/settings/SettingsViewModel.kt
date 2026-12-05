package com.example.audiobookstreamer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.webdav.WebDavClient
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.MediaCacheManager
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI state for WebDAV settings and disk cache controls.
 */
data class SettingsFormState(
    val baseUrl: String = WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL,
    val username: String = "",
    val password: String = "",
    val maxCacheSizeMb: Int = CacheConfig.DEFAULT_CACHE_MB,
    val wifiPreloadEnabled: Boolean = true,
    val pauseRewindSeconds: Int = PlaybackRewindConfig.DEFAULT_PAUSE_REWIND_SEC,
    val skipBackSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_BACK_SEC,
    val skipForwardSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_FORWARD_SEC,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    val currentCacheBytes: Long = 0L,
    val isSaving: Boolean = false,
    val isTestingConnection: Boolean = false,
    val isClearingCache: Boolean = false,
    val feedbackMessage: String? = null,
    val playbackFeedbackMessage: String? = null,
    val cacheFeedbackMessage: String? = null,
    val isError: Boolean = false
)

/**
 * Manages loading and encrypted persistence of WebDAV settings and disk cache controls.
 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val mediaCacheManager: MediaCacheManager,
    private val webDavClient: WebDavClient
) : ViewModel() {

    private val _formState = MutableStateFlow(SettingsFormState())
    val formState: StateFlow<SettingsFormState> = _formState.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = settingsRepository.settingsFlow.first()
            _formState.update {
                it.copy(
                    baseUrl = saved.baseUrl,
                    username = saved.username,
                    password = saved.password,
                    maxCacheSizeMb = saved.maxCacheSizeMb,
                    wifiPreloadEnabled = saved.wifiPreloadEnabled,
                    pauseRewindSeconds = saved.pauseRewindSeconds,
                    skipBackSeconds = saved.skipBackSeconds,
                    skipForwardSeconds = saved.skipForwardSeconds,
                    appTheme = saved.appTheme
                )
            }
        }
        viewModelScope.launch {
            mediaCacheManager.cacheSizeBytes.collect { bytes ->
                _formState.update { it.copy(currentCacheBytes = bytes) }
            }
        }
    }

    fun onBaseUrlChange(value: String) {
        _formState.update { it.copy(baseUrl = value, feedbackMessage = null, isError = false) }
    }

    fun onUsernameChange(value: String) {
        _formState.update { it.copy(username = value, feedbackMessage = null, isError = false) }
    }

    fun onPasswordChange(value: String) {
        _formState.update { it.copy(password = value, feedbackMessage = null, isError = false) }
    }

    fun onMaxCacheSizeChange(sizeMb: Int) {
        val clamped = CacheConfig.clampCacheMb(sizeMb)
        _formState.update { it.copy(maxCacheSizeMb = clamped, cacheFeedbackMessage = null) }
    }

    fun persistMaxCacheSize() {
        val sizeMb = _formState.value.maxCacheSizeMb
        viewModelScope.launch {
            settingsRepository.saveMaxCacheSizeMb(sizeMb)
            _formState.update {
                it.copy(cacheFeedbackMessage = "Cache limit saved ($sizeMb MB).")
            }
        }
    }

    fun onWifiPreloadChange(enabled: Boolean) {
        _formState.update {
            it.copy(
                wifiPreloadEnabled = enabled,
                cacheFeedbackMessage = if (enabled) {
                    "Wi-Fi preload enabled."
                } else {
                    "Wi-Fi preload disabled."
                }
            )
        }
        viewModelScope.launch {
            settingsRepository.saveWifiPreloadEnabled(enabled)
        }
    }

    fun onAppThemeSelected(theme: AppTheme) {
        _formState.update { it.copy(appTheme = theme) }
        viewModelScope.launch {
            settingsRepository.saveAppTheme(theme)
        }
    }

    fun onPauseRewindChange(seconds: Int) {
        val clamped = PlaybackRewindConfig.clampPauseRewindSec(seconds)
        _formState.update { it.copy(pauseRewindSeconds = clamped, playbackFeedbackMessage = null) }
    }

    fun persistPauseRewind() {
        val sec = _formState.value.pauseRewindSeconds
        viewModelScope.launch {
            settingsRepository.savePauseRewindSeconds(sec)
            val label = PlaybackRewindConfig.formatPauseRewindLabel(sec)
            _formState.update {
                it.copy(playbackFeedbackMessage = "Pause auto-rewind saved ($label).")
            }
        }
    }

    fun onSkipBackChange(seconds: Int) {
        val clamped = PlaybackRewindConfig.clampSkipSec(seconds)
        _formState.update { it.copy(skipBackSeconds = clamped, playbackFeedbackMessage = null) }
    }

    fun persistSkipBack() {
        val sec = _formState.value.skipBackSeconds
        viewModelScope.launch {
            settingsRepository.saveSkipBackSeconds(sec)
            _formState.update {
                it.copy(playbackFeedbackMessage = "Quick rewind saved (${sec}s).")
            }
        }
    }

    fun onSkipForwardChange(seconds: Int) {
        val clamped = PlaybackRewindConfig.clampSkipSec(seconds)
        _formState.update { it.copy(skipForwardSeconds = clamped, playbackFeedbackMessage = null) }
    }

    fun persistSkipForward() {
        val sec = _formState.value.skipForwardSeconds
        viewModelScope.launch {
            settingsRepository.saveSkipForwardSeconds(sec)
            _formState.update {
                it.copy(playbackFeedbackMessage = "Quick forward saved (${sec}s).")
            }
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                mediaCacheManager.refreshCacheSize()
            }
        }
    }

    fun clearCache(clearAction: suspend () -> Unit) {
        viewModelScope.launch {
            _formState.update { it.copy(isClearingCache = true, cacheFeedbackMessage = null) }
            try {
                clearAction()
                withContext(Dispatchers.IO) {
                    mediaCacheManager.refreshCacheSize()
                }
                _formState.update {
                    it.copy(
                        isClearingCache = false,
                        cacheFeedbackMessage = "Cache cleared."
                    )
                }
            } catch (e: Exception) {
                _formState.update {
                    it.copy(
                        isClearingCache = false,
                        cacheFeedbackMessage = "Couldn't clear cache: ${e.localizedMessage ?: "unknown error"}"
                    )
                }
            }
        }
    }

    fun testConnection() {
        val current = _formState.value
        val trimmedUrl = current.baseUrl.trim()
        if (!validateInputs(trimmedUrl, current.username, current.password)) return

        viewModelScope.launch {
            _formState.update {
                it.copy(
                    isTestingConnection = true,
                    feedbackMessage = null,
                    isError = false
                )
            }
            val candidate = WebDavSettings(
                baseUrl = trimmedUrl,
                username = current.username,
                password = current.password,
                maxCacheSizeMb = current.maxCacheSizeMb
            )
            val result = webDavClient.listDirectory(settings = candidate, directoryUrl = trimmedUrl)
            result.fold(
                onSuccess = { items ->
                    val countLabel = if (items.size == 1) "1 item" else "${items.size} items"
                    _formState.update {
                        it.copy(
                            baseUrl = trimmedUrl,
                            isTestingConnection = false,
                            feedbackMessage = "Connection works. Found $countLabel in this folder.",
                            isError = false
                        )
                    }
                },
                onFailure = { err ->
                    _formState.update {
                        it.copy(
                            isTestingConnection = false,
                            feedbackMessage = err.message ?: "Couldn't reach the WebDAV server.",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    fun saveSettings() {
        val current = _formState.value
        val trimmedUrl = current.baseUrl.trim()
        if (!validateInputs(trimmedUrl, current.username, current.password)) return

        viewModelScope.launch {
            _formState.update { it.copy(isSaving = true, feedbackMessage = null, isError = false) }
            try {
                settingsRepository.saveCredentials(
                    baseUrl = trimmedUrl,
                    username = current.username,
                    password = current.password,
                    maxCacheSizeMb = current.maxCacheSizeMb
                )
                _formState.update {
                    it.copy(
                        baseUrl = trimmedUrl,
                        isSaving = false,
                        feedbackMessage = "Settings saved securely.",
                        isError = false
                    )
                }
            } catch (e: Exception) {
                _formState.update {
                    it.copy(
                        isSaving = false,
                        feedbackMessage = "Couldn't save settings: ${e.localizedMessage ?: "unknown error"}",
                        isError = true
                    )
                }
            }
        }
    }

    private fun validateInputs(trimmedUrl: String, username: String, password: String): Boolean {
        if (!trimmedUrl.startsWith("https://", ignoreCase = true) &&
            !trimmedUrl.startsWith("http://", ignoreCase = true)
        ) {
            _formState.update {
                it.copy(
                    feedbackMessage = "WebDAV URL must start with https:// or http://.",
                    isError = true
                )
            }
            return false
        }
        if (username.isBlank() || password.isBlank()) {
            _formState.update {
                it.copy(
                    feedbackMessage = "Enter both your username and password.",
                    isError = true
                )
            }
            return false
        }
        return true
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val mediaCacheManager: MediaCacheManager,
        private val webDavClient: WebDavClient
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(settingsRepository, mediaCacheManager, webDavClient) as T
        }
    }
}
