package com.example.audiobookstreamer

import android.app.Application
import com.example.audiobookstreamer.data.db.AppDatabase
import com.example.audiobookstreamer.data.library.BookCoverRepository
import com.example.audiobookstreamer.data.library.LibraryCollectionRepository
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ChapterCacheRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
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
        LazyMp4HeaderCache(applicationContext)
    }

    @Volatile
    var latestSettings: WebDavSettings = WebDavSettings()
        private set

    override fun onCreate() {
        super.onCreate()
        var lastPreloadActive: Boolean? = null
        appScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                latestSettings = settings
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
