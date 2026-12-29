package com.example.audiobookstreamer

import android.app.Application
import android.os.Build
import android.util.Log
import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.db.RoomProgressStoreAdapter
import com.example.audiobookstreamer.data.sync.WebDavProgressSyncManager
import kotlinx.coroutines.flow.first
import java.io.File
import com.example.audiobookstreamer.data.db.AppDatabase
import com.example.audiobookstreamer.data.download.AndroidBookDownloadManager
import com.example.audiobookstreamer.data.library.BookCoverRepository
import com.example.audiobookstreamer.data.library.LibraryCollectionRepository
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ChapterCacheRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.update.AndroidAppUpdater
import com.example.audiobookstreamer.data.upload.AndroidBookUploadManager
import com.example.audiobookstreamer.data.webdav.WebDavClient
import com.example.audiobookstreamer.player.MediaCacheManager
import com.example.audiobookstreamer.player.PlaybackStateStore
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.WifiPreloadScheduler
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application-scoped dependency container shared across Activity and [AudiobookPlaybackService].
 */
class AudiobookApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsRepository by lazy {
        SettingsRepository(applicationContext)
    }

    private val database by lazy {
        AppDatabase.getInstance(applicationContext)
    }

    val progressRepository by lazy {
        ProgressRepository(database.bookProgressDao())
    }

    val chapterCacheRepository by lazy {
        ChapterCacheRepository(database.bookChapterDao())
    }

    val libraryCollectionRepository by lazy {
        LibraryCollectionRepository(
            libraryBookDao = database.libraryBookDao(),
            collectionDao = database.bookCollectionDao()
        )
    }

    val bookCoverRepository by lazy {
        BookCoverRepository(
            context = applicationContext,
            isPlaybackBusy = {
                val status = playbackStateStore.current.status
                status == PlaybackStatus.LOADING ||
                    status == PlaybackStatus.BUFFERING ||
                    status == PlaybackStatus.RECONNECTING
            }
        )
    }

    val webDavClient by lazy {
        WebDavClient()
    }

    val playbackStateStore by lazy {
        PlaybackStateStore()
    }

    val mediaCacheManager by lazy {
        MediaCacheManager(applicationContext)
    }

    val mp4HeaderCache by lazy {
        LazyMp4HeaderCache(File(applicationContext.filesDir, LazyMp4HeaderCache.DIR_NAME))
    }

    val roomProgressStore by lazy {
        RoomProgressStoreAdapter(database.bookProgressDao())
    }

    val progressSyncManager by lazy {
        WebDavProgressSyncManager(deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android")
    }

    val appUpdater by lazy {
        AndroidAppUpdater(
            context = applicationContext,
            settingsRepository = settingsRepository
        )
    }

    val bookDownloadManager by lazy {
        AndroidBookDownloadManager(
            context = applicationContext,
            settingsRepository = settingsRepository,
            settingsProvider = { latestSettings }
        )
    }

    val bookUploadManager by lazy {
        AndroidBookUploadManager(
            context = applicationContext,
            downloadManager = bookDownloadManager,
            libraryRepository = libraryCollectionRepository
        )
    }

    suspend fun syncProgressWithWebDav(
        pushIfDirty: Boolean,
        forcePull: Boolean = false
    ): Result<Int> {
        val settings = latestSettings
        if (!settings.progressSyncEnabled || !settings.hasCredentials) return Result.success(0)
        val catalog = runCatching { libraryCollectionRepository.observeCachedBooks().first() }.getOrDefault(emptyList())
        return progressSyncManager.sync(
            settings = settings,
            progressStore = roomProgressStore,
            knownCatalogBooks = catalog,
            pushIfDirty = pushIfDirty,
            forcePull = forcePull
        )
    }

    @Volatile
    var latestSettings: WebDavSettings = WebDavSettings()
        private set

    override fun onCreate() {
        super.onCreate()
        CoreLogger.sink = { level, tag, message, throwable ->
            when (level) {
                CoreLogger.Level.DEBUG -> Log.d(tag, message, throwable)
                CoreLogger.Level.INFO -> Log.i(tag, message, throwable)
                CoreLogger.Level.WARN -> Log.w(tag, message, throwable)
                CoreLogger.Level.ERROR -> Log.e(tag, message, throwable)
            }
        }
        var lastPreloadActive: Boolean? = null
        var didInitialSyncPull = false
        appScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                latestSettings = settings
                if (!didInitialSyncPull && settings.hasCredentials && settings.progressSyncEnabled) {
                    didInitialSyncPull = true
                    appScope.launch { runCatching { syncProgressWithWebDav(pushIfDirty = false) } }
                }
                val status = playbackStateStore.current.status
                val isPlayerActive = status == PlaybackStatus.LOADING ||
                    status == PlaybackStatus.BUFFERING ||
                    status == PlaybackStatus.READY ||
                    status == PlaybackStatus.RECONNECTING
                // Pre-warm SimpleCache on Dispatchers.IO so AudiobookPlaybackService.onCreate() never stalls Main Thread.
                mediaCacheManager.getOrCreateCache(settings.maxCacheSizeMb)
                mediaCacheManager.reconfigureIfIdle(settings.maxCacheSizeMb, isPlayerActive)

                val shouldPreload = settings.wifiPreloadEnabled && settings.hasCredentials
                if (shouldPreload != lastPreloadActive) {
                    lastPreloadActive = shouldPreload
                    WifiPreloadScheduler.syncSchedule(applicationContext, shouldPreload)
                    if (shouldPreload) {
                        WifiPreloadScheduler.enqueueImmediateIfEnabled(applicationContext, true)
                    }
                }
            }
        }
    }
}
