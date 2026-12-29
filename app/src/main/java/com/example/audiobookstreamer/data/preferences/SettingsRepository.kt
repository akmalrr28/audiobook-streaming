package com.example.audiobookstreamer.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.audiobookstreamer.data.crypto.KeystoreCryptoManager
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavAccountCodec
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.theme.AppTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "audiobook_settings"
)

/**
 * Persists WebDAV multi-account settings and cache limits in Jetpack DataStore, encrypting every
 * account password via Android Keystore (AES-256-GCM) before writing to disk.
 */
class SettingsRepository(
    context: Context,
    private val cryptoManager: KeystoreCryptoManager = KeystoreCryptoManager()
) {
    private val dataStore = context.applicationContext.settingsDataStore

    val settingsFlow: Flow<WebDavSettings> = dataStore.data.map { prefs ->
        val legacyBaseUrl = prefs[KEY_BASE_URL] ?: WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL
        val legacyUsername = prefs[KEY_USERNAME].orEmpty()
        val legacyPassword = cryptoManager.decrypt(prefs[KEY_ENCRYPTED_PASSWORD].orEmpty())

        val decodedAccounts = WebDavAccountCodec.decodeFromJsonString(
            raw = prefs[KEY_ACCOUNTS_JSON],
            decryptPassword = { cryptoManager.decrypt(it) }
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
            lastFilePath = prefs[KEY_LAST_FILE_PATH].orEmpty(),
            maxCacheSizeMb = CacheConfig.clampCacheMb(
                prefs[KEY_MAX_CACHE_SIZE_MB] ?: CacheConfig.DEFAULT_CACHE_MB
            ),
            wifiPreloadEnabled = prefs[KEY_WIFI_PRELOAD_ENABLED] ?: true,
            pauseRewindSeconds = PlaybackRewindConfig.clampPauseRewindSec(
                prefs[KEY_PAUSE_REWIND_SECONDS] ?: PlaybackRewindConfig.DEFAULT_PAUSE_REWIND_SEC
            ),
            skipBackSeconds = PlaybackRewindConfig.clampSkipSec(
                prefs[KEY_SKIP_BACK_SECONDS] ?: PlaybackRewindConfig.DEFAULT_SKIP_BACK_SEC
            ),
            skipForwardSeconds = PlaybackRewindConfig.clampSkipSec(
                prefs[KEY_SKIP_FORWARD_SECONDS] ?: PlaybackRewindConfig.DEFAULT_SKIP_FORWARD_SEC
            ),
            appTheme = AppTheme.fromStorageId(prefs[KEY_APP_THEME]),
            progressSyncEnabled = prefs[KEY_PROGRESS_SYNC_ENABLED] ?: true,
            accounts = effectiveAccounts
        )
    }

    suspend fun saveCredentials(
        baseUrl: String,
        username: String,
        password: String,
        maxCacheSizeMb: Int? = null
    ) {
        val current = settingsFlow.first()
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
        saveAccounts(existing, maxCacheSizeMb = maxCacheSizeMb)
    }

    suspend fun saveAccounts(
        accounts: List<WebDavAccount>,
        maxCacheSizeMb: Int? = null
    ) {
        val normalized = WebDavAccountCodec.normalizeAccountList(accounts)
        val encodedJson = WebDavAccountCodec.encodeToJsonString(normalized) { plain ->
            cryptoManager.encrypt(plain)
        }
        val primary = normalized.firstOrNull { it.isPrimary } ?: normalized.firstOrNull()
        val encryptedPrimaryPassword = if (primary != null && primary.password.isNotEmpty()) {
            cryptoManager.encrypt(primary.password)
        } else {
            ""
        }
        dataStore.edit { prefs ->
            prefs[KEY_ACCOUNTS_JSON] = encodedJson
            prefs[KEY_BASE_URL] = primary?.baseUrl ?: WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL
            prefs[KEY_USERNAME] = primary?.username.orEmpty()
            prefs[KEY_ENCRYPTED_PASSWORD] = encryptedPrimaryPassword
            if (maxCacheSizeMb != null) {
                prefs[KEY_MAX_CACHE_SIZE_MB] = CacheConfig.clampCacheMb(maxCacheSizeMb)
            }
        }
    }

    suspend fun upsertAccount(account: WebDavAccount) {
        val current = settingsFlow.first().effectiveAccounts.toMutableList()
        val existingIdx = current.indexOfFirst { it.id == account.id }
        if (existingIdx >= 0) {
            current[existingIdx] = account
        } else {
            val isFirst = current.isEmpty()
            val cleanId = if (isFirst) {
                WebDavAccount.PRIMARY_ID
            } else {
                account.id.ifBlank { WebDavAccount.deterministicId(account.baseUrl, account.username) }
            }
            current.add(account.copy(id = cleanId, isPrimary = isFirst || account.isPrimary))
        }
        saveAccounts(current)
    }

    suspend fun deleteAccount(accountId: String) {
        val remaining = settingsFlow.first().effectiveAccounts.filterNot { it.id == accountId }
        saveAccounts(remaining)
    }

    suspend fun setPrimaryAccount(accountId: String) {
        val updated = settingsFlow.first().effectiveAccounts.map { acc ->
            acc.copy(isPrimary = acc.id == accountId)
        }
        saveAccounts(updated)
    }

    suspend fun setAccountEnabled(accountId: String, enabled: Boolean) {
        val updated = settingsFlow.first().effectiveAccounts.map { acc ->
            if (acc.id == accountId) acc.copy(enabled = enabled) else acc
        }
        saveAccounts(updated)
    }

    suspend fun saveMaxCacheSizeMb(sizeMb: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_MAX_CACHE_SIZE_MB] = CacheConfig.clampCacheMb(sizeMb)
        }
    }

    suspend fun saveWifiPreloadEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_WIFI_PRELOAD_ENABLED] = enabled
        }
    }

    suspend fun saveLastFilePath(filePath: String) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_FILE_PATH] = filePath.trim()
        }
    }

    suspend fun savePauseRewindSeconds(seconds: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_PAUSE_REWIND_SECONDS] = PlaybackRewindConfig.clampPauseRewindSec(seconds)
        }
    }

    suspend fun saveSkipBackSeconds(seconds: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_SKIP_BACK_SECONDS] = PlaybackRewindConfig.clampSkipSec(seconds)
        }
    }

    suspend fun saveSkipForwardSeconds(seconds: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_SKIP_FORWARD_SECONDS] = PlaybackRewindConfig.clampSkipSec(seconds)
        }
    }

    suspend fun saveAppTheme(theme: AppTheme) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_THEME] = theme.storageId
        }
    }

    suspend fun saveProgressSyncEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_PROGRESS_SYNC_ENABLED] = enabled
        }
    }

    suspend fun getSkippedUpdateVersion(): String {
        return dataStore.data.first()[KEY_SKIPPED_UPDATE_VERSION].orEmpty()
    }

    suspend fun saveSkippedUpdateVersion(versionName: String) {
        dataStore.edit { prefs ->
            prefs[KEY_SKIPPED_UPDATE_VERSION] = versionName.trim()
        }
    }

    suspend fun getLastUpdateCheckMs(): Long {
        return dataStore.data.first()[KEY_LAST_UPDATE_CHECK_MS] ?: 0L
    }

    suspend fun saveLastUpdateCheckMs(timestampMs: Long) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_UPDATE_CHECK_MS] = timestampMs
        }
    }

    val downloadDirectoryFlow: Flow<Pair<String, String>> = dataStore.data.map { prefs ->
        val uri = prefs[KEY_DOWNLOAD_TREE_URI].orEmpty()
        val label = prefs[KEY_DOWNLOAD_DIR_LABEL].orEmpty()
        uri to label
    }

    suspend fun getDownloadTreeUri(): String {
        return dataStore.data.first()[KEY_DOWNLOAD_TREE_URI].orEmpty()
    }

    suspend fun saveDownloadDirectory(treeUri: String, displayLabel: String) {
        dataStore.edit { prefs ->
            prefs[KEY_DOWNLOAD_TREE_URI] = treeUri.trim()
            prefs[KEY_DOWNLOAD_DIR_LABEL] = displayLabel.trim()
        }
    }

    private companion object {
        val KEY_BASE_URL = stringPreferencesKey("webdav_base_url")
        val KEY_USERNAME = stringPreferencesKey("webdav_username")
        val KEY_ENCRYPTED_PASSWORD = stringPreferencesKey("webdav_encrypted_password")
        val KEY_ACCOUNTS_JSON = stringPreferencesKey("webdav_accounts_json")
        val KEY_LAST_FILE_PATH = stringPreferencesKey("last_file_path")
        val KEY_MAX_CACHE_SIZE_MB = intPreferencesKey("max_cache_size_mb")
        val KEY_WIFI_PRELOAD_ENABLED = booleanPreferencesKey("wifi_preload_enabled")
        val KEY_PAUSE_REWIND_SECONDS = intPreferencesKey("pause_rewind_seconds")
        val KEY_SKIP_BACK_SECONDS = intPreferencesKey("skip_back_seconds")
        val KEY_SKIP_FORWARD_SECONDS = intPreferencesKey("skip_forward_seconds")
        val KEY_APP_THEME = stringPreferencesKey("app_theme")
        val KEY_PROGRESS_SYNC_ENABLED = booleanPreferencesKey("progress_sync_enabled")
        val KEY_SKIPPED_UPDATE_VERSION = stringPreferencesKey("skipped_update_version")
        val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val KEY_DOWNLOAD_TREE_URI = stringPreferencesKey("download_tree_uri")
        val KEY_DOWNLOAD_DIR_LABEL = stringPreferencesKey("download_dir_label")
    }
}
