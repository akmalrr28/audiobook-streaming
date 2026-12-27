package com.example.audiobookstreamer.desktop.data

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavAccountCodec
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.storage.SecretCipher
import com.example.audiobookstreamer.data.storage.SettingsStore
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Desktop settings store persisting multi-account preferences in `settings.json` with atomic
 * replacement and per-account DPAPI-encrypted WebDAV passwords.
 */
class DesktopSettingsRepository(
    private val settingsFile: File,
    private val cipher: SecretCipher = WindowsDpapiCipher()
) : SettingsStore {

    private val lock = Any()
    private val _settingsFlow = MutableStateFlow(loadFromDisk())
    override val settingsFlow: Flow<WebDavSettings> = _settingsFlow.asStateFlow()

    /** Synchronous lock-free snapshot of the latest saved settings for playback/cache providers. */
    val currentSettingsSnapshot: WebDavSettings
        get() = _settingsFlow.value

    override suspend fun currentSettings(): WebDavSettings = _settingsFlow.value

    override suspend fun saveWebDavSettings(baseUrl: String, username: String, password: String) {
        update { current ->
            val normalizedUrl = baseUrl.trim().ifEmpty { WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL }
            val existing = current.effectiveAccounts.toMutableList()
            val primaryIdx = existing.indexOfFirst { it.isPrimary }.takeIf { it >= 0 }
            if (primaryIdx != null) {
                existing[primaryIdx] = existing[primaryIdx].copy(
                    baseUrl = normalizedUrl,
                    username = username.trim(),
                    password = password
                )
            } else {
                existing.add(
                    0,
                    WebDavAccount(
                        id = WebDavAccount.PRIMARY_ID,
                        name = WebDavAccount.defaultLabelFor(normalizedUrl, 0),
                        baseUrl = normalizedUrl,
                        username = username.trim(),
                        password = password,
                        enabled = true,
                        isPrimary = true
                    )
                )
            }
            applyNormalizedAccounts(current, existing)
        }
    }

    override suspend fun saveAccounts(accounts: List<WebDavAccount>) {
        update { current -> applyNormalizedAccounts(current, accounts) }
    }

    suspend fun upsertAccount(account: WebDavAccount) {
        update { current ->
            val list = current.effectiveAccounts.toMutableList()
            val idx = list.indexOfFirst { it.id == account.id }
            if (idx >= 0) {
                list[idx] = account
            } else {
                val isFirst = list.isEmpty()
                val cleanId = if (isFirst) {
                    WebDavAccount.PRIMARY_ID
                } else {
                    account.id.ifBlank { WebDavAccount.deterministicId(account.baseUrl, account.username) }
                }
                list.add(account.copy(id = cleanId, isPrimary = isFirst || account.isPrimary))
            }
            applyNormalizedAccounts(current, list)
        }
    }

    suspend fun deleteAccount(accountId: String) {
        update { current ->
            val remaining = current.effectiveAccounts.filterNot { it.id == accountId }
            applyNormalizedAccounts(current, remaining)
        }
    }

    suspend fun setPrimaryAccount(accountId: String) {
        update { current ->
            val updated = current.effectiveAccounts.map { it.copy(isPrimary = it.id == accountId) }
            applyNormalizedAccounts(current, updated)
        }
    }

    suspend fun setAccountEnabled(accountId: String, enabled: Boolean) {
        update { current ->
            val updated = current.effectiveAccounts.map {
                if (it.id == accountId) it.copy(enabled = enabled) else it
            }
            applyNormalizedAccounts(current, updated)
        }
    }

    override suspend fun saveMaxCacheSizeMb(sizeMb: Int) {
        update { it.copy(maxCacheSizeMb = CacheConfig.clampCacheMb(sizeMb)) }
    }

    override suspend fun saveWifiPreloadEnabled(enabled: Boolean) {
        update { it.copy(wifiPreloadEnabled = enabled) }
    }

    override suspend fun savePauseRewindSeconds(seconds: Int) {
        update { it.copy(pauseRewindSeconds = PlaybackRewindConfig.clampPauseRewindSec(seconds)) }
    }

    override suspend fun saveSkipBackSeconds(seconds: Int) {
        update { it.copy(skipBackSeconds = PlaybackRewindConfig.clampSkipSec(seconds)) }
    }

    override suspend fun saveSkipForwardSeconds(seconds: Int) {
        update { it.copy(skipForwardSeconds = PlaybackRewindConfig.clampSkipSec(seconds)) }
    }

    override suspend fun saveAppTheme(appTheme: AppTheme) {
        update { it.copy(appTheme = appTheme) }
    }

    override suspend fun saveProgressSyncEnabled(enabled: Boolean) {
        update { it.copy(progressSyncEnabled = enabled) }
    }

    private fun applyNormalizedAccounts(
        current: WebDavSettings,
        accounts: List<WebDavAccount>
    ): WebDavSettings {
        val normalized = WebDavAccountCodec.normalizeAccountList(accounts)
        val primary = normalized.firstOrNull { it.isPrimary } ?: normalized.firstOrNull()
        return current.copy(
            baseUrl = primary?.baseUrl ?: WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL,
            username = primary?.username.orEmpty(),
            password = primary?.password.orEmpty(),
            accounts = normalized
        )
    }

    private suspend fun update(transform: (WebDavSettings) -> WebDavSettings) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val next = transform(_settingsFlow.value)
            writeToDisk(next)
            _settingsFlow.value = next
        }
    }

    private fun loadFromDisk(): WebDavSettings {
        if (!settingsFile.isFile) return WebDavSettings()
        return runCatching {
            val root = JSONObject(settingsFile.readText(Charsets.UTF_8))
            val legacyBaseUrl = root.optString(KEY_BASE_URL, WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL)
            val legacyUsername = root.optString(KEY_USERNAME, "")
            val encryptedPassword = root.optString(KEY_PASSWORD_ENC, "")
            val legacyPassword = if (encryptedPassword.isNotEmpty()) cipher.decrypt(encryptedPassword) else ""

            val decodedAccounts = WebDavAccountCodec.decodeFromJsonArray(
                arr = root.optJSONArray(KEY_ACCOUNTS),
                decryptPassword = { cipher.decrypt(it) }
            )
            val effectiveAccounts = if (decodedAccounts.isNotEmpty()) {
                decodedAccounts
            } else if (legacyBaseUrl.isNotBlank() && legacyUsername.isNotBlank() && legacyPassword.isNotBlank()) {
                listOf(
                    WebDavAccount(
                        id = WebDavAccount.PRIMARY_ID,
                        name = WebDavAccount.defaultLabelFor(legacyBaseUrl, 0),
                        baseUrl = legacyBaseUrl,
                        username = legacyUsername,
                        password = legacyPassword,
                        enabled = true,
                        isPrimary = true
                    )
                )
            } else {
                emptyList()
            }
            val primary = effectiveAccounts.firstOrNull { it.isPrimary } ?: effectiveAccounts.firstOrNull()

            WebDavSettings(
                baseUrl = primary?.baseUrl ?: legacyBaseUrl,
                username = primary?.username ?: legacyUsername,
                password = primary?.password ?: legacyPassword,
                lastFilePath = root.optString(KEY_LAST_FILE_PATH, ""),
                maxCacheSizeMb = CacheConfig.clampCacheMb(
                    root.optInt(KEY_MAX_CACHE_MB, CacheConfig.DEFAULT_CACHE_MB)
                ),
                wifiPreloadEnabled = root.optBoolean(KEY_WIFI_PRELOAD, true),
                pauseRewindSeconds = PlaybackRewindConfig.clampPauseRewindSec(
                    root.optInt(KEY_PAUSE_REWIND_SEC, PlaybackRewindConfig.DEFAULT_PAUSE_REWIND_SEC)
                ),
                skipBackSeconds = PlaybackRewindConfig.clampSkipSec(
                    root.optInt(KEY_SKIP_BACK_SEC, PlaybackRewindConfig.DEFAULT_SKIP_BACK_SEC)
                ),
                skipForwardSeconds = PlaybackRewindConfig.clampSkipSec(
                    root.optInt(KEY_SKIP_FORWARD_SEC, PlaybackRewindConfig.DEFAULT_SKIP_FORWARD_SEC)
                ),
                appTheme = AppTheme.fromStorageId(root.optString(KEY_APP_THEME, AppTheme.DEFAULT.storageId)),
                progressSyncEnabled = root.optBoolean(KEY_PROGRESS_SYNC, true),
                accounts = effectiveAccounts
            )
        }.onFailure { err ->
            CoreLogger.w(TAG, "Failed reading settings.json; using defaults", err)
        }.getOrDefault(WebDavSettings())
    }

    private fun writeToDisk(settings: WebDavSettings) {
        settingsFile.parentFile?.mkdirs()
        val normalized = WebDavAccountCodec.normalizeAccountList(settings.effectiveAccounts)
        val primary = normalized.firstOrNull { it.isPrimary } ?: normalized.firstOrNull()
        val encryptedPrimaryPassword = if (primary != null && primary.password.isNotEmpty()) {
            cipher.encrypt(primary.password)
        } else {
            ""
        }
        val accountsJson = WebDavAccountCodec.encodeToJsonArray(normalized) { cipher.encrypt(it) }
        val json = JSONObject().apply {
            put(KEY_BASE_URL, primary?.baseUrl ?: settings.baseUrl)
            put(KEY_USERNAME, primary?.username.orEmpty())
            put(KEY_PASSWORD_ENC, encryptedPrimaryPassword)
            put(KEY_ACCOUNTS, accountsJson)
            put(KEY_LAST_FILE_PATH, settings.lastFilePath)
            put(KEY_MAX_CACHE_MB, settings.maxCacheSizeMb)
            put(KEY_WIFI_PRELOAD, settings.wifiPreloadEnabled)
            put(KEY_PAUSE_REWIND_SEC, settings.pauseRewindSeconds)
            put(KEY_SKIP_BACK_SEC, settings.skipBackSeconds)
            put(KEY_SKIP_FORWARD_SEC, settings.skipForwardSeconds)
            put(KEY_APP_THEME, settings.appTheme.storageId)
            put(KEY_PROGRESS_SYNC, settings.progressSyncEnabled)
        }
        val tmp = File(settingsFile.parentFile, "${settingsFile.name}.tmp")
        tmp.writeText(json.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(settingsFile)) {
            settingsFile.writeText(json.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private companion object {
        const val TAG = "DesktopSettingsRepo"
        const val KEY_BASE_URL = "base_url"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD_ENC = "password_encrypted"
        const val KEY_ACCOUNTS = "accounts"
        const val KEY_LAST_FILE_PATH = "last_file_path"
        const val KEY_MAX_CACHE_MB = "max_cache_mb"
        const val KEY_WIFI_PRELOAD = "wifi_preload_enabled"
        const val KEY_PAUSE_REWIND_SEC = "pause_rewind_sec"
        const val KEY_SKIP_BACK_SEC = "skip_back_sec"
        const val KEY_SKIP_FORWARD_SEC = "skip_forward_sec"
        const val KEY_APP_THEME = "app_theme"
        const val KEY_PROGRESS_SYNC = "progress_sync_enabled"
    }
}
