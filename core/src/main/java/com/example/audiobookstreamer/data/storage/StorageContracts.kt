package com.example.audiobookstreamer.data.storage

import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.ui.theme.AppTheme
import kotlinx.coroutines.flow.Flow

/**
 * Platform-neutral domain model representing stored playback progress for a single audiobook.
 */
data class BookProgress(
    val bookId: String,
    val title: String,
    val relativePath: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastPlayedAt: Long,
    val playbackSpeed: Float = 1.0f
)

/**
 * Platform cipher abstraction (Android Keystore AES-256-GCM on Android; Windows DPAPI on Desktop).
 */
interface SecretCipher {
    fun encrypt(plainText: String): String
    fun decrypt(encryptedPayload: String): String
}

interface BookProgressStore {
    fun observeLastPlayed(): Flow<BookProgress?>
    fun observeAllByBookId(): Flow<Map<String, BookProgress>>
    suspend fun getAll(): List<BookProgress>
    suspend fun getProgress(bookId: String): BookProgress?
    suspend fun upsert(progress: BookProgress)
    suspend fun updatePlaybackSpeed(bookId: String, playbackSpeed: Float)
    suspend fun resetProgress(bookId: String)
}

interface BookChapterStore {
    suspend fun getChapters(bookId: String): List<BookChapter>
    suspend fun saveChapters(bookId: String, chapters: List<BookChapter>)
}

interface LibraryBookStore {
    fun observeCachedBooks(): Flow<List<WebDavItem>>
    suspend fun replaceCachedBooks(books: List<WebDavItem>)
    suspend fun clearCachedBooks()
}

interface BookCollectionStore {
    fun observeCollections(): Flow<List<BookCollection>>
    suspend fun createCollection(name: String, bookIds: Collection<String>): Long?
    suspend fun renameCollection(collectionId: Long, newName: String): Boolean
    suspend fun deleteCollection(collectionId: Long)
    suspend fun addBooksToCollection(collectionId: Long, bookIds: Collection<String>)
    suspend fun replaceCollectionBooks(collectionId: Long, bookIds: Collection<String>)
}

interface SettingsStore {
    val settingsFlow: Flow<WebDavSettings>
    suspend fun currentSettings(): WebDavSettings
    suspend fun saveWebDavSettings(baseUrl: String, username: String, password: String)
    suspend fun saveAccounts(accounts: List<WebDavAccount>)
    suspend fun saveMaxCacheSizeMb(sizeMb: Int)
    suspend fun saveWifiPreloadEnabled(enabled: Boolean)
    suspend fun savePauseRewindSeconds(seconds: Int)
    suspend fun saveSkipBackSeconds(seconds: Int)
    suspend fun saveSkipForwardSeconds(seconds: Int)
    suspend fun saveAppTheme(appTheme: AppTheme)
    suspend fun saveProgressSyncEnabled(enabled: Boolean)
}
