package com.example.audiobookstreamer.desktop

import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.sync.WebDavProgressSyncManager
import com.example.audiobookstreamer.data.webdav.WebDavClient
import com.example.audiobookstreamer.data.webdav.WebDavNetworkPool
import com.example.audiobookstreamer.desktop.data.DesktopAppPaths
import com.example.audiobookstreamer.desktop.data.DesktopDatabase
import com.example.audiobookstreamer.desktop.data.DesktopFileLogger
import com.example.audiobookstreamer.desktop.data.DesktopSettingsRepository
import com.example.audiobookstreamer.desktop.data.SqliteChapterStore
import com.example.audiobookstreamer.desktop.data.SqliteCollectionStore
import com.example.audiobookstreamer.desktop.data.SqliteLibraryBookStore
import com.example.audiobookstreamer.desktop.data.SqliteProgressStore
import com.example.audiobookstreamer.desktop.data.WindowStateStore
import com.example.audiobookstreamer.desktop.download.DesktopBookDownloadManager
import com.example.audiobookstreamer.desktop.player.DesktopPlaybackController
import com.example.audiobookstreamer.desktop.player.MpvAudioEngine
import com.example.audiobookstreamer.desktop.streaming.DesktopBookCoverRepository
import com.example.audiobookstreamer.desktop.streaming.DesktopDiskRangeCache
import com.example.audiobookstreamer.desktop.streaming.LocalWebDavRangeProxy
import com.example.audiobookstreamer.desktop.update.DesktopAppUpdater
import com.example.audiobookstreamer.desktop.upload.DesktopBookUploadManager
import com.example.audiobookstreamer.player.PlaybackStateStore
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderCache
import kotlinx.coroutines.flow.first
import java.io.Closeable
import java.net.InetAddress

/**
 * Manual DI container for the Windows Desktop application, mirroring Android's
 * `AudiobookApplication` cleanly without heavy DI frameworks.
 */
class DesktopAppContainer(
    val paths: DesktopAppPaths = DesktopAppPaths()
) : Closeable {

    val fileLogger = DesktopFileLogger(paths.logFile)

    init {
        paths.ensureDirectories()
        fileLogger.install()
    }

    val windowStateStore = WindowStateStore(paths.windowStateFile)
    val settingsRepository = DesktopSettingsRepository(paths.settingsFile)
    val database = DesktopDatabase(paths.databaseFile)

    val progressStore = SqliteProgressStore(database)
    val chapterStore = SqliteChapterStore(database)
    val libraryBookStore = SqliteLibraryBookStore(database)
    val collectionStore = SqliteCollectionStore(database)

    val webDavClient = WebDavClient()
    val playbackStateStore = PlaybackStateStore()
    val headerCache = LazyMp4HeaderCache(paths.mp4HeadersDir)

    val progressSyncManager = WebDavProgressSyncManager(
        deviceName = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("Windows-PC")
    )

    val appUpdater = DesktopAppUpdater(paths = paths)

    val bookDownloadManager = DesktopBookDownloadManager(
        paths = paths,
        settingsProvider = { latestSettings }
    )

    val bookUploadManager = DesktopBookUploadManager(
        downloadManager = bookDownloadManager,
        libraryBookStore = libraryBookStore
    )

    val latestSettings: WebDavSettings
        get() = settingsRepository.currentSettingsSnapshot

    val diskCache: DesktopDiskRangeCache = DesktopDiskRangeCache(
        cacheDir = paths.audioCacheDir,
        settingsProvider = { latestSettings },
        onRangeDiagnostics = { diag -> playbackController.onRangeDiagnostics(diag) },
        onTransferStats = { stats -> playbackController.onTransferStats(stats) }
    ).also { cache ->
        cache.reconfigureLimit(latestSettings.maxCacheSizeMb)
    }

    val localProxy = LocalWebDavRangeProxy(diskCache).also { it.start() }

    val coverRepository = DesktopBookCoverRepository(
        coversDir = paths.bookCoversDir,
        diskCache = diskCache,
        headerCache = headerCache,
        isPlaybackBusy = {
            val state = playbackStateStore.current
            val status = state.status
            state.isPlaying ||
                status == PlaybackStatus.LOADING ||
                status == PlaybackStatus.BUFFERING ||
                status == PlaybackStatus.RECONNECTING
        }
    )

    val audioEngine = MpvAudioEngine()

    val playbackController: DesktopPlaybackController = DesktopPlaybackController(
        engine = audioEngine,
        proxy = localProxy,
        diskCache = diskCache,
        headerCache = headerCache,
        progressStore = progressStore,
        chapterStore = chapterStore,
        coverRepository = coverRepository,
        settingsProvider = { latestSettings },
        stateStore = playbackStateStore,
        localFileProvider = { bookId -> bookDownloadManager.resolveLocalFile(bookId) },
        onSyncPullBeforeLoad = { syncProgressWithWebDav(pushIfDirty = false) },
        onSyncPushAfterSave = { syncProgressWithWebDav(pushIfDirty = true) }
    )

    suspend fun syncProgressWithWebDav(
        pushIfDirty: Boolean,
        forcePull: Boolean = false
    ): Result<Int> {
        val settings = latestSettings
        if (!settings.progressSyncEnabled || !settings.hasCredentials) return Result.success(0)
        val catalog: List<WebDavItem> = runCatching { libraryBookStore.observeCachedBooks().first() }.getOrDefault(emptyList())
        return progressSyncManager.sync(
            settings = settings,
            progressStore = progressStore,
            knownCatalogBooks = catalog,
            pushIfDirty = pushIfDirty,
            forcePull = forcePull
        )
    }

    override fun close() {
        // Close local proxy FIRST so any loopback socket held by libmpv breaks immediately
        // instead of stalling mpv_terminate_destroy().
        runCatching { appUpdater.close() }
        runCatching { bookUploadManager.close() }
        runCatching { bookDownloadManager.close() }
        runCatching { localProxy.close() }
        runCatching { playbackController.close() }
        runCatching { database.close() }
        runCatching { WebDavNetworkPool.shutdown() }
    }
}
