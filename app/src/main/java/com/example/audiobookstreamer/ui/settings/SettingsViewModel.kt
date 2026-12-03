package com.example.audiobookstreamer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.MediaCacheManager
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
    val currentCacheBytes: Long = 0L,
    val isSaving: Boolean = false,
    val isClearingCache: Boolean = false,
    val feedbackMessage: String? = null,
    val cacheFeedbackMessage: String? = null,
    val isError: Boolean = false
)

/**
 * Manages loading and encrypted persistence of WebDAV settings and disk cache controls.
 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val mediaCacheManager: MediaCacheManager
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
                    maxCacheSizeMb = saved.maxCacheSizeMb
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
                it.copy(cacheFeedbackMessage = "Batas cache disimpan: $sizeMb MB.")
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
                        cacheFeedbackMessage = "Cache berhasil dibersihkan."
                    )
                }
            } catch (e: Exception) {
                _formState.update {
                    it.copy(
                        isClearingCache = false,
                        cacheFeedbackMessage = "Gagal menghapus cache: ${e.localizedMessage ?: "error"}"
                    )
                }
            }
        }
    }

    fun saveSettings() {
        val current = _formState.value
        val trimmedUrl = current.baseUrl.trim()
        if (!trimmedUrl.startsWith("https://", ignoreCase = true) &&
            !trimmedUrl.startsWith("http://", ignoreCase = true)
        ) {
            _formState.update {
                it.copy(
                    feedbackMessage = "URL WebDAV harus diawali https:// atau http://",
                    isError = true
                )
            }
            return
        }
        if (current.username.isBlank() || current.password.isBlank()) {
            _formState.update {
                it.copy(
                    feedbackMessage = "Username dan password tidak boleh kosong.",
                    isError = true
                )
            }
            return
        }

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
                        feedbackMessage = "Kredensial & pengaturan tersimpan terenkripsi.",
                        isError = false
                    )
                }
            } catch (e: Exception) {
                _formState.update {
                    it.copy(
                        isSaving = false,
                        feedbackMessage = "Gagal menyimpan pengaturan: ${e.localizedMessage ?: "error"}",
                        isError = true
                    )
                }
            }
        }
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val mediaCacheManager: MediaCacheManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(settingsRepository, mediaCacheManager) as T
        }
    }
}
