package com.example.audiobookstreamer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.sync.SyncState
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
    val accounts: List<WebDavAccount> = emptyList(),
    val showAccountDialog: Boolean = false,
    val editingAccountId: String? = null,
    val editingAccountName: String = "",
    val baseUrl: String = WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL,
    val username: String = "",
    val password: String = "",
    val maxCacheSizeMb: Int = CacheConfig.DEFAULT_CACHE_MB,
    val wifiPreloadEnabled: Boolean = true,
    val pauseRewindSeconds: Int = PlaybackRewindConfig.DEFAULT_PAUSE_REWIND_SEC,
    val skipBackSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_BACK_SEC,
    val skipForwardSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_FORWARD_SEC,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    val progressSyncEnabled: Boolean = true,
    val isSyncingProgress: Boolean = false,
    val syncFeedbackMessage: String? = null,
    val isSyncError: Boolean = false,
    val currentCacheBytes: Long = 0L,
    val isSaving: Boolean = false,
    val isTestingConnection: Boolean = false,
    val isClearingCache: Boolean = false,
    val feedbackMessage: String? = null,
    val playbackFeedbackMessage: String? = null,
    val cacheFeedbackMessage: String? = null,
    val isError: Boolean = false
) {
    val hasAnyActiveAccount: Boolean
        get() = accounts.any { it.enabled && it.hasCredentials }

    val primaryAccount: WebDavAccount?
        get() = accounts.firstOrNull { it.isPrimary } ?: accounts.firstOrNull()
}

/**
 * Manages loading and encrypted persistence of WebDAV settings and disk cache controls.
 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val mediaCacheManager: MediaCacheManager,
    private val webDavClient: WebDavClient,
    private val syncStateFlow: StateFlow<SyncState>? = null,
    private val syncNowAction: suspend () -> Result<Int> = { Result.success(0) }
) : ViewModel() {

    private val _formState = MutableStateFlow(SettingsFormState())
    val formState: StateFlow<SettingsFormState> = _formState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { saved ->
                _formState.update { cur ->
                    cur.copy(
                        accounts = saved.effectiveAccounts,
                        maxCacheSizeMb = saved.maxCacheSizeMb,
                        wifiPreloadEnabled = saved.wifiPreloadEnabled,
                        pauseRewindSeconds = saved.pauseRewindSeconds,
                        skipBackSeconds = saved.skipBackSeconds,
                        skipForwardSeconds = saved.skipForwardSeconds,
                        appTheme = saved.appTheme,
                        progressSyncEnabled = saved.progressSyncEnabled
                    )
                }
            }
        }
        if (syncStateFlow != null) {
            viewModelScope.launch {
                syncStateFlow.collect { state ->
                    if (state is SyncState.Syncing) {
                        _formState.update { it.copy(isSyncingProgress = true) }
                    } else {
                        _formState.update { it.copy(isSyncingProgress = false) }
                    }
                }
            }
        }
        viewModelScope.launch {
            mediaCacheManager.cacheSizeBytes.collect { bytes ->
                _formState.update { it.copy(currentCacheBytes = bytes) }
            }
        }
    }

    fun onAccountNameChange(value: String) {
        _formState.update { it.copy(editingAccountName = value, feedbackMessage = null, isError = false) }
    }

    fun openAddAccountDialog() {
        val count = _formState.value.accounts.size
        _formState.update {
            it.copy(
                showAccountDialog = true,
                editingAccountId = null,
                editingAccountName = WebDavAccount.defaultLabelFor(WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL, count),
                baseUrl = WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL,
                username = "",
                password = "",
                feedbackMessage = null,
                isError = false
            )
        }
    }

    fun openEditAccountDialog(account: WebDavAccount) {
        _formState.update {
            it.copy(
                showAccountDialog = true,
                editingAccountId = account.id,
                editingAccountName = account.name,
                baseUrl = account.baseUrl,
                username = account.username,
                password = account.password,
                feedbackMessage = null,
                isError = false
            )
        }
    }

    fun dismissAccountDialog() {
        _formState.update {
            it.copy(
                showAccountDialog = false,
                feedbackMessage = null,
                isError = false,
                isTestingConnection = false,
                isSaving = false
            )
        }
    }

    fun setAccountEnabled(accountId: String, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAccountEnabled(accountId, enabled)
        }
    }

    fun setPrimaryAccount(accountId: String) {
        viewModelScope.launch {
            settingsRepository.setPrimaryAccount(accountId)
        }
    }

    fun deleteAccount(accountId: String) {
        viewModelScope.launch {
            settingsRepository.deleteAccount(accountId)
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

    fun onProgressSyncChange(enabled: Boolean) {
        _formState.update {
            it.copy(
                progressSyncEnabled = enabled,
                syncFeedbackMessage = if (enabled) "Cross-device sync enabled." else "Cross-device sync disabled.",
                isSyncError = false
            )
        }
        viewModelScope.launch {
            settingsRepository.saveProgressSyncEnabled(enabled)
            if (enabled) {
                syncProgressNow()
            }
        }
    }

    fun syncProgressNow() {
        val current = _formState.value
        if (!current.progressSyncEnabled) return
        viewModelScope.launch {
            _formState.update {
                it.copy(isSyncingProgress = true, syncFeedbackMessage = null, isSyncError = false)
            }
            val result = syncNowAction()
            result.fold(
                onSuccess = { updated ->
                    val msg = when {
                        updated == 1 -> "Synced. Updated 1 book from WebDAV."
                        updated > 1 -> "Synced. Updated $updated books from WebDAV."
                        else -> "Synced. Progress is up to date."
                    }
                    _formState.update {
                        it.copy(isSyncingProgress = false, syncFeedbackMessage = msg, isSyncError = false)
                    }
                },
                onFailure = { err ->
                    _formState.update {
                        it.copy(
                            isSyncingProgress = false,
                            syncFeedbackMessage = err.message ?: "Couldn't sync progress with WebDAV.",
                            isSyncError = true
                        )
                    }
                }
            )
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
        val trimmedUser = current.username.trim()
        if (!validateInputs(trimmedUrl, trimmedUser, current.password)) return

        val candidateIdentity = WebDavAccount.normalizeIdentityKey(trimmedUrl, trimmedUser)
        val duplicate = current.accounts.firstOrNull { existing ->
            existing.id != current.editingAccountId &&
                WebDavAccount.normalizeIdentityKey(existing.baseUrl, existing.username) == candidateIdentity
        }
        if (duplicate != null) {
            _formState.update {
                it.copy(
                    feedbackMessage = "This account is already added as \"${duplicate.name}\".",
                    isError = true
                )
            }
            return
        }

        viewModelScope.launch {
            _formState.update { it.copy(isSaving = true, feedbackMessage = null, isError = false) }
            try {
                val existing = current.accounts.firstOrNull { it.id == current.editingAccountId }
                val accountId = existing?.id ?: if (current.accounts.isEmpty()) {
                    WebDavAccount.PRIMARY_ID
                } else {
                    WebDavAccount.deterministicId(trimmedUrl, trimmedUser)
                }
                val label = current.editingAccountName.trim().ifEmpty {
                    WebDavAccount.defaultLabelFor(trimmedUrl, current.accounts.size)
                }
                settingsRepository.upsertAccount(
                    WebDavAccount(
                        id = accountId,
                        name = label,
                        baseUrl = trimmedUrl,
                        username = trimmedUser,
                        password = current.password,
                        enabled = existing?.enabled ?: true,
                        isPrimary = existing?.isPrimary ?: current.accounts.isEmpty()
                    )
                )
                _formState.update {
                    it.copy(
                        isSaving = false,
                        showAccountDialog = false,
                        feedbackMessage = null,
                        isError = false
                    )
                }
            } catch (e: Exception) {
                _formState.update {
                    it.copy(
                        isSaving = false,
                        feedbackMessage = "Couldn't save account: ${e.localizedMessage ?: "unknown error"}",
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
        private val webDavClient: WebDavClient,
        private val syncStateFlow: StateFlow<SyncState>? = null,
        private val syncNowAction: suspend () -> Result<Int> = { Result.success(0) }
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(
                settingsRepository,
                mediaCacheManager,
                webDavClient,
                syncStateFlow,
                syncNowAction
            ) as T
        }
    }
}
