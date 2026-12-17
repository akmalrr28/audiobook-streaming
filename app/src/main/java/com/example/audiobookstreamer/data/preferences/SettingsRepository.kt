package com.example.audiobookstreamer.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.audiobookstreamer.data.crypto.KeystoreCryptoManager
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.theme.AppTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "audiobook_settings"
)

/**
 * Persists WebDAV settings and cache limits in Jetpack DataStore, encrypting the password
 * via Android Keystore before writing to disk.
 */
class SettingsRepository(
    context: Context,
    private val cryptoManager: KeystoreCryptoManager = KeystoreCryptoManager()
) {
    private val dataStore = context.applicationContext.settingsDataStore

    val settingsFlow: Flow<WebDavSettings> = dataStore.data.map { prefs ->
        val encryptedPassword = prefs[KEY_ENCRYPTED_PASSWORD].orEmpty()
        WebDavSettings(
            baseUrl = prefs[KEY_BASE_URL] ?: WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL,
            username = prefs[KEY_USERNAME].orEmpty(),
            password = cryptoManager.decrypt(encryptedPassword),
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
            progressSyncEnabled = prefs[KEY_PROGRESS_SYNC_ENABLED] ?: true
        )
    }

    suspend fun saveCredentials(
        baseUrl: String,
        username: String,
        password: String,
        maxCacheSizeMb: Int? = null
    ) {
        val normalizedUrl = baseUrl.trim().ifEmpty { WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL }
        val encryptedPassword = cryptoManager.encrypt(password)
        dataStore.edit { prefs ->
            prefs[KEY_BASE_URL] = normalizedUrl
            prefs[KEY_USERNAME] = username.trim()
            prefs[KEY_ENCRYPTED_PASSWORD] = encryptedPassword
            if (maxCacheSizeMb != null) {
                prefs[KEY_MAX_CACHE_SIZE_MB] = CacheConfig.clampCacheMb(maxCacheSizeMb)
            }
        }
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

    private companion object {
        val KEY_BASE_URL = stringPreferencesKey("webdav_base_url")
        val KEY_USERNAME = stringPreferencesKey("webdav_username")
        val KEY_ENCRYPTED_PASSWORD = stringPreferencesKey("webdav_encrypted_password")
        val KEY_LAST_FILE_PATH = stringPreferencesKey("last_file_path")
        val KEY_MAX_CACHE_SIZE_MB = intPreferencesKey("max_cache_size_mb")
        val KEY_WIFI_PRELOAD_ENABLED = booleanPreferencesKey("wifi_preload_enabled")
        val KEY_PAUSE_REWIND_SECONDS = intPreferencesKey("pause_rewind_seconds")
        val KEY_SKIP_BACK_SECONDS = intPreferencesKey("skip_back_seconds")
        val KEY_SKIP_FORWARD_SECONDS = intPreferencesKey("skip_forward_seconds")
        val KEY_APP_THEME = stringPreferencesKey("app_theme")
        val KEY_PROGRESS_SYNC_ENABLED = booleanPreferencesKey("progress_sync_enabled")
    }
}
