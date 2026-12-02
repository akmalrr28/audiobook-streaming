package com.example.audiobookstreamer.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.audiobookstreamer.data.crypto.KeystoreCryptoManager
import com.example.audiobookstreamer.data.model.WebDavSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "audiobook_settings"
)

/**
 * Persists WebDAV settings in Jetpack DataStore, encrypting the password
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
            lastFilePath = prefs[KEY_LAST_FILE_PATH].orEmpty()
        )
    }

    suspend fun saveCredentials(
        baseUrl: String,
        username: String,
        password: String
    ) {
        val normalizedUrl = baseUrl.trim().ifEmpty { WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL }
        val encryptedPassword = cryptoManager.encrypt(password)
        dataStore.edit { prefs ->
            prefs[KEY_BASE_URL] = normalizedUrl
            prefs[KEY_USERNAME] = username.trim()
            prefs[KEY_ENCRYPTED_PASSWORD] = encryptedPassword
        }
    }

    suspend fun saveLastFilePath(filePath: String) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_FILE_PATH] = filePath.trim()
        }
    }

    private companion object {
        val KEY_BASE_URL = stringPreferencesKey("webdav_base_url")
        val KEY_USERNAME = stringPreferencesKey("webdav_username")
        val KEY_ENCRYPTED_PASSWORD = stringPreferencesKey("webdav_encrypted_password")
        val KEY_LAST_FILE_PATH = stringPreferencesKey("last_file_path")
    }
}
