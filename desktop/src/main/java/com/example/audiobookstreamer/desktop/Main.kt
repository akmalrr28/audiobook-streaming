package com.example.audiobookstreamer.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.sync.SyncState
import com.example.audiobookstreamer.desktop.data.SavedWindowState
import com.example.audiobookstreamer.desktop.os.WindowsMediaKeyBridge
import com.example.audiobookstreamer.desktop.ui.common.DesktopAppIcon
import com.example.audiobookstreamer.desktop.ui.navigation.DesktopAppShell
import com.example.audiobookstreamer.desktop.ui.navigation.DesktopDestination
import com.example.audiobookstreamer.desktop.ui.theme.DesktopAudiobookTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

fun main() {
    try {
        application(exitProcessOnExit = true) {
            val container = remember { DesktopAppContainer() }
            val savedWin = remember { container.windowStateStore.load() }
            val appIcon = remember { DesktopAppIcon.createPainter(64) }
            val scope = rememberCoroutineScope()
            val shuttingDown = remember { AtomicBoolean(false) }

            val windowState = rememberWindowState(
                size = DpSize(savedWin.widthDp.dp, savedWin.heightDp.dp),
                position = if (savedWin.x != null && savedWin.y != null) {
                    WindowPosition.Absolute(savedWin.x.dp, savedWin.y.dp)
                } else {
                    WindowPosition.PlatformDefault
                }
            )

            var isWindowVisible by remember { mutableStateOf(true) }

            fun shutdownAndExit() {
                if (!shuttingDown.compareAndSet(false, true)) return
                // Hide window immediately so clicking X feels instantaneous (<10ms)
                // while bounded progress save & native cleanup finish cleanly off the UI thread.
                isWindowVisible = false
                runCatching {
                    val pos = windowState.position
                    container.windowStateStore.save(
                        SavedWindowState(
                            widthDp = windowState.size.width.value.toInt(),
                            heightDp = windowState.size.height.value.toInt(),
                            x = if (pos is WindowPosition.Absolute) pos.x.value.toInt() else null,
                            y = if (pos is WindowPosition.Absolute) pos.y.value.toInt() else null
                        )
                    )
                }
                Thread({
                    runCatching { container.audioEngine.pause() }
                    runCatching {
                        runBlocking {
                            container.playbackController.persistOnShutdown()
                        }
                    }
                    runCatching { container.close() }
                    SwingUtilities.invokeLater {
                        runCatching { exitApplication() }
                    }
                    // Failsafe clean process exit in case any native/AWT thread lingers after exitApplication().
                    runCatching { Thread.sleep(1_200L) }
                    exitProcess(0)
                }, "audiobook-shutdown").apply {
                    isDaemon = true
                    start()
                }
            }

    // Global Windows hardware media keys (Play/Pause, Next, Previous, Stop)
    DisposableEffect(container) {
        val mediaKeys = WindowsMediaKeyBridge(
            onPlayPause = { container.playbackController.togglePlayPause() },
            onNext = { container.playbackController.nextChapter() },
            onPrevious = { container.playbackController.previousChapter() },
            onStop = { container.playbackController.stopAndClear() }
        )
        mediaKeys.start()
        onDispose { mediaKeys.close() }
    }

    val settings by container.settingsRepository.settingsFlow.collectAsState(initial = container.latestSettings)
    val allBooks by container.libraryBookStore.observeCachedBooks().collectAsState(initial = emptyList())
    val collections by container.collectionStore.observeCollections().collectAsState(initial = emptyList())
    val lastPlayedBook by container.progressStore.observeLastPlayed().collectAsState(initial = null)
    val progressByBookId by container.progressStore.observeAllByBookId().collectAsState(initial = emptyMap())
    val coverPaths by container.coverRepository.coverPaths.collectAsState()
    val playerState by container.playbackController.uiState.collectAsState()
    val volumePercent by container.playbackController.volumePercent.collectAsState()
    val isMuted by container.playbackController.isMuted.collectAsState()
    val syncState by container.progressSyncManager.state.collectAsState()

    var destination by remember { mutableStateOf(DesktopDestination.LIBRARY) }
    var selectedCollectionId by remember { mutableStateOf<Long?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var chaptersPanelOpen by remember { mutableStateOf(true) }
    var isLibraryLoading by remember { mutableStateOf(false) }
    var libraryErrorMessage by remember { mutableStateOf<String?>(null) }
    var cacheUsedBytes by remember { mutableLongStateOf(container.diskCache.currentCacheSizeBytes()) }
    var isTestingConnection by remember { mutableStateOf(false) }
    var testConnectionMessage by remember { mutableStateOf<String?>(null) }
    var testConnectionSucceeded by remember { mutableStateOf<Boolean?>(null) }
    val searchFocusRequester = remember { FocusRequester() }

    LaunchedEffect(settings) {
        container.latestSettings = settings
        container.diskCache.reconfigureLimit(settings.maxCacheSizeMb)
    }

    fun refreshLibraryAndSync() {
        if (!container.latestSettings.hasCredentials || isLibraryLoading) return
        scope.launch {
            isLibraryLoading = true
            libraryErrorMessage = null
            val result = container.webDavClient.listAllAudiobooks(container.latestSettings)
            result.onSuccess { books ->
                container.libraryBookStore.replaceCachedBooks(books)
                container.coverRepository.prefetchMissingCovers(books)
                if (container.latestSettings.progressSyncEnabled) {
                    container.syncProgressWithWebDav(pushIfDirty = true)
                }
            }.onFailure { err ->
                libraryErrorMessage = err.message ?: "Could not refresh library."
            }
            cacheUsedBytes = withContext(Dispatchers.IO) { container.diskCache.currentCacheSizeBytes() }
            isLibraryLoading = false
        }
    }

    // Seed covers & run initial sync on startup
    LaunchedEffect(settings.hasCredentials) {
        if (allBooks.isNotEmpty()) {
            container.coverRepository.seedFromDisk(allBooks)
        }
        if (settings.hasCredentials) {
            refreshLibraryAndSync()
        }
    }

    val syncStatusText = remember(syncState, settings.progressSyncEnabled) {
        when {
            !settings.progressSyncEnabled -> "Sync disabled"
            syncState is SyncState.Syncing -> "Syncing..."
            syncState is SyncState.Synced -> {
                val time = SimpleDateFormat("HH:mm", Locale.US).format(Date((syncState as SyncState.Synced).atMs))
                "Synced $time"
            }
            syncState is SyncState.Failed -> {
                val reason = (syncState as SyncState.Failed).reason
                if (reason.contains("423")) "Sync locked — click to retry"
                else "Sync failed — click to retry"
            }
            else -> "WebDAV sync ready"
        }
    }

    // System Tray icon (allows minimizing to tray while audio continues playing)
    val trayState = rememberTrayState()
    Tray(
        state = trayState,
        icon = appIcon,
        tooltip = if (playerState.activeBookId.isNotEmpty()) {
            "Audiobook Streamer — ${playerState.activeBookTitle}"
        } else {
            "Audiobook Streamer"
        },
        onAction = { isWindowVisible = true },
        menu = {
            Item(if (isWindowVisible) "Hide Window" else "Show Window") {
                isWindowVisible = !isWindowVisible
            }
            if (playerState.activeBookId.isNotEmpty()) {
                Item(if (playerState.isPlaying) "Pause" else "Play") {
                    container.playbackController.togglePlayPause()
                }
                Item("Skip Back (-${settings.skipBackSeconds}s)") {
                    container.playbackController.skipBackward()
                }
                Item("Skip Forward (+${settings.skipForwardSeconds}s)") {
                    container.playbackController.skipForward()
                }
            }
            Separator()
            Item("Sync Progress Now") {
                scope.launch { container.syncProgressWithWebDav(pushIfDirty = true, forcePull = true) }
            }
            Item("Quit") {
                shutdownAndExit()
            }
        }
    )

    Window(
        onCloseRequest = {
            if (playerState.isPlaying) {
                // Minimize cleanly to System Tray while listening
                isWindowVisible = false
            } else {
                shutdownAndExit()
            }
        },
        visible = isWindowVisible,
        state = windowState,
        title = "Audiobook Streamer",
        icon = appIcon,
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Window false
            when {
                event.isCtrlPressed && event.key == Key.F -> {
                    destination = DesktopDestination.LIBRARY
                    runCatching { searchFocusRequester.requestFocus() }
                    true
                }
                event.isCtrlPressed && event.key == Key.Comma -> {
                    destination = DesktopDestination.SETTINGS
                    true
                }
                event.key == Key.Spacebar && destination != DesktopDestination.SETTINGS && searchQuery.isEmpty() -> {
                    container.playbackController.togglePlayPause()
                    true
                }
                event.isShiftPressed && event.key == Key.DirectionLeft -> {
                    container.playbackController.previousChapter()
                    true
                }
                event.isShiftPressed && event.key == Key.DirectionRight -> {
                    container.playbackController.nextChapter()
                    true
                }
                event.key == Key.DirectionLeft && destination != DesktopDestination.SETTINGS && searchQuery.isEmpty() -> {
                    container.playbackController.skipBackward()
                    true
                }
                event.key == Key.DirectionRight && destination != DesktopDestination.SETTINGS && searchQuery.isEmpty() -> {
                    container.playbackController.skipForward()
                    true
                }
                event.key == Key.DirectionUp && destination != DesktopDestination.SETTINGS && searchQuery.isEmpty() -> {
                    container.playbackController.adjustVolume(+5)
                    true
                }
                event.key == Key.DirectionDown && destination != DesktopDestination.SETTINGS && searchQuery.isEmpty() -> {
                    container.playbackController.adjustVolume(-5)
                    true
                }
                event.key == Key.M && destination != DesktopDestination.SETTINGS && searchQuery.isEmpty() -> {
                    container.playbackController.toggleMute()
                    true
                }
                else -> false
            }
        }
    ) {
        LaunchedEffect(window) {
            window.minimumSize = Dimension(900, 600)
        }

        DesktopAudiobookTheme(appTheme = settings.appTheme) {
            DesktopAppShell(
                destination = destination,
                selectedCollectionId = selectedCollectionId,
                searchQuery = searchQuery,
                searchFocusRequester = searchFocusRequester,
                chaptersPanelOpen = chaptersPanelOpen,
                settings = settings,
                allBooks = allBooks,
                collections = collections,
                lastPlayedBook = lastPlayedBook,
                progressByBookId = progressByBookId,
                coverPathsByBookId = coverPaths,
                playerState = playerState,
                volumePercent = volumePercent,
                isMuted = isMuted,
                cacheUsedBytes = cacheUsedBytes,
                syncStatusText = syncStatusText,
                isLibraryLoading = isLibraryLoading,
                libraryErrorMessage = libraryErrorMessage,
                isTestingConnection = isTestingConnection,
                testConnectionMessage = testConnectionMessage,
                testConnectionSucceeded = testConnectionSucceeded,
                onSelectDestination = {
                    destination = it
                    if (it == DesktopDestination.SETTINGS) {
                        scope.launch {
                            cacheUsedBytes = withContext(Dispatchers.IO) { container.diskCache.currentCacheSizeBytes() }
                        }
                    }
                },
                onSelectCollection = { selectedCollectionId = it },
                onSearchQueryChange = { searchQuery = it },
                onRefreshLibrary = { refreshLibraryAndSync() },
                onOpenBook = { book ->
                    container.playbackController.openBook(book, playWhenReady = true)
                    chaptersPanelOpen = true
                },
                onResumeLastPlayed = { progress ->
                    val matched = allBooks.firstOrNull { it.url == progress.bookId }
                        ?: WebDavItem(
                            name = progress.title,
                            url = progress.bookId,
                            relativePath = progress.relativePath,
                            isDirectory = false,
                            sizeBytes = null
                        )
                    container.playbackController.openBook(matched, playWhenReady = true)
                    chaptersPanelOpen = true
                },
                onCreateCollection = { name, bookIds ->
                    scope.launch { container.collectionStore.createCollection(name, bookIds) }
                },
                onRenameCollection = { id, newName ->
                    scope.launch { container.collectionStore.renameCollection(id, newName) }
                },
                onDeleteCollection = { id ->
                    if (selectedCollectionId == id) selectedCollectionId = null
                    scope.launch { container.collectionStore.deleteCollection(id) }
                },
                onAddBookToCollection = { bookId, colId ->
                    scope.launch { container.collectionStore.addBooksToCollection(colId, listOf(bookId)) }
                },
                onResetBookProgress = { bookId ->
                    scope.launch {
                        container.progressStore.resetProgress(bookId)
                        container.syncProgressWithWebDav(pushIfDirty = true)
                    }
                },
                onTogglePlayPause = { container.playbackController.togglePlayPause() },
                onSeekTo = { pos -> container.playbackController.seekTo(pos) },
                onSkipBack = { container.playbackController.skipBackward() },
                onSkipForward = { container.playbackController.skipForward() },
                onPreviousChapter = { container.playbackController.previousChapter() },
                onNextChapter = { container.playbackController.nextChapter() },
                onSpeedChange = { speed -> container.playbackController.setPlaybackSpeed(speed) },
                onVolumeChange = { vol -> container.playbackController.setVolume(vol) },
                onToggleMute = { container.playbackController.toggleMute() },
                onToggleChaptersPanel = { chaptersPanelOpen = !chaptersPanelOpen },
                onSaveWebDav = { url, user, pass ->
                    scope.launch {
                        container.settingsRepository.saveWebDavSettings(url, user, pass)
                        refreshLibraryAndSync()
                    }
                },
                onTestConnection = { url, user, pass ->
                    scope.launch {
                        isTestingConnection = true
                        testConnectionMessage = null
                        testConnectionSucceeded = null
                        val probeSettings = WebDavSettings(baseUrl = url.trim(), username = user.trim(), password = pass)
                        val res = container.webDavClient.listDirectory(probeSettings)
                        res.onSuccess { items ->
                            testConnectionSucceeded = true
                            testConnectionMessage = "Connected! Found ${items.size} item(s) in root folder."
                        }.onFailure { err ->
                            testConnectionSucceeded = false
                            testConnectionMessage = err.message ?: "Connection failed."
                        }
                        isTestingConnection = false
                    }
                },
                onMaxCacheMbChange = { mb ->
                    scope.launch {
                        container.settingsRepository.saveMaxCacheSizeMb(mb)
                        container.diskCache.reconfigureLimit(mb)
                        cacheUsedBytes = withContext(Dispatchers.IO) { container.diskCache.currentCacheSizeBytes() }
                    }
                },
                onClearCache = {
                    scope.launch {
                        withContext(Dispatchers.IO) { container.diskCache.clearAll() }
                        cacheUsedBytes = 0L
                    }
                },
                onPauseRewindChange = { sec -> scope.launch { container.settingsRepository.savePauseRewindSeconds(sec) } },
                onSkipBackChange = { sec -> scope.launch { container.settingsRepository.saveSkipBackSeconds(sec) } },
                onSkipForwardChange = { sec -> scope.launch { container.settingsRepository.saveSkipForwardSeconds(sec) } },
                onThemeChange = { theme -> scope.launch { container.settingsRepository.saveAppTheme(theme) } },
                onProgressSyncChange = { enabled ->
                    scope.launch {
                        container.settingsRepository.saveProgressSyncEnabled(enabled)
                        if (enabled) container.syncProgressWithWebDav(pushIfDirty = true)
                    }
                },
                onSyncNow = {
                    scope.launch { container.syncProgressWithWebDav(pushIfDirty = true, forcePull = true) }
                }
            )
        }
    }
        }
    } catch (t: Throwable) {
        CoreLogger.e("DesktopMain", "Unhandled top-level exception: ${t.message}", t)
    }
}
