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
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.sync.SyncState
import com.example.audiobookstreamer.desktop.data.SavedWindowState
import com.example.audiobookstreamer.desktop.os.WindowsMediaKeyBridge
import com.example.audiobookstreamer.desktop.os.WindowsSmtcBridge
import com.example.audiobookstreamer.desktop.ui.common.DesktopAppIcon
import com.example.audiobookstreamer.desktop.ui.navigation.DesktopAppShell
import com.example.audiobookstreamer.desktop.ui.navigation.DesktopDestination
import com.example.audiobookstreamer.desktop.ui.theme.DesktopAudiobookTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.filechooser.FileNameExtensionFilter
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

            val smtcBridge = remember(container) {
                WindowsSmtcBridge(
                    onPlay = { container.playbackController.play() },
                    onPause = { container.playbackController.pause() },
                    onStop = { container.playbackController.stopAndClear() },
                    onNext = {
                        if (container.playbackController.uiState.value.chapters.size > 1) {
                            container.playbackController.nextChapter()
                        } else {
                            container.playbackController.skipForward()
                        }
                    },
                    onPrevious = {
                        if (container.playbackController.uiState.value.chapters.size > 1) {
                            container.playbackController.previousChapter()
                        } else {
                            container.playbackController.skipBackward()
                        }
                    },
                    onRewind = { container.playbackController.skipBackward() },
                    onFastForward = { container.playbackController.skipForward() },
                    onSeekTo = { posMs -> container.playbackController.seekTo(posMs) }
                )
            }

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
                    runCatching { smtcBridge.close() }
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

    // Native Windows 10/11 System Media Transport Controls (Volume OSD, Quick Settings,
    // Lock Screen, and Bluetooth/keyboard media controls even when minimized to tray).
    // Falls back to Win32 RegisterHotKey only if SMTC is unavailable.
    DisposableEffect(container) {
        val smtcActive = smtcBridge.start()
        val fallbackHotkeys = if (!smtcActive) {
            WindowsMediaKeyBridge(
                onPlayPause = { container.playbackController.togglePlayPause() },
                onNext = {
                    if (container.playbackController.uiState.value.chapters.size > 1) {
                        container.playbackController.nextChapter()
                    } else {
                        container.playbackController.skipForward()
                    }
                },
                onPrevious = {
                    if (container.playbackController.uiState.value.chapters.size > 1) {
                        container.playbackController.previousChapter()
                    } else {
                        container.playbackController.skipBackward()
                    }
                },
                onStop = { container.playbackController.stopAndClear() }
            ).also { it.start() }
        } else {
            null
        }
        onDispose {
            fallbackHotkeys?.close()
            smtcBridge.close()
        }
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
    val updateState by container.appUpdater.state.collectAsState()
    val downloadedBooks by container.bookDownloadManager.downloadedBooks.collectAsState()
    val activeDownloads by container.bookDownloadManager.activeDownloads.collectAsState()
    val downloadDirectory by container.bookDownloadManager.downloadDirectory.collectAsState()
    val hasCustomDownloadDirectory by container.bookDownloadManager.hasCustomDirectory.collectAsState()
    val activeUploadsMap by container.bookUploadManager.activeUploads.collectAsState()
    val uploadQuotas by container.bookUploadManager.accountQuotas.collectAsState()
    val uploadFolders by container.bookUploadManager.foldersByAccountId.collectAsState()
    var pendingUploadFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(container) {
        container.appUpdater.checkForUpdatesIfDue()
    }

    LaunchedEffect(playerState) {
        smtcBridge.updateState(playerState)
    }

    LaunchedEffect(allBooks) {
        if (allBooks.isNotEmpty()) {
            container.bookDownloadManager.rescanLocalDownloads(allBooks)
        }
    }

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
    var chapterCountByBookId by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    val searchFocusRequester = remember { FocusRequester() }

    LaunchedEffect(settings) {
        container.diskCache.reconfigureLimit(settings.maxCacheSizeMb)
    }

    fun refreshLibraryAndSync() {
        container.bookDownloadManager.rescanLastCatalog()
        val enabledAccounts = container.latestSettings.enabledAccounts
        if (enabledAccounts.isEmpty()) {
            scope.launch { container.libraryBookStore.clearCachedBooks() }
            libraryErrorMessage = null
            return
        }
        if (isLibraryLoading) return
        scope.launch {
            isLibraryLoading = true
            libraryErrorMessage = null
            val result = container.webDavClient.listAllAudiobooksAcrossAccounts(enabledAccounts)
            result.onSuccess { scan ->
                container.libraryBookStore.replaceCachedBooks(scan.books)
                container.coverRepository.prefetchMissingCovers(scan.books)
                if (scan.accountErrors.isNotEmpty()) {
                    libraryErrorMessage = "Couldn't refresh: ${scan.accountErrors.keys.joinToString(", ")}"
                }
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

    // Seed covers & run initial sync on startup or whenever enabled accounts change
    val accountsSignature = remember(settings.effectiveAccounts) {
        settings.effectiveAccounts.map { listOf(it.id, it.baseUrl, it.username, it.password, it.enabled) }
    }
    LaunchedEffect(accountsSignature) {
        if (allBooks.isNotEmpty()) {
            container.coverRepository.seedFromDisk(allBooks)
        }
        if (settings.hasCredentials) {
            refreshLibraryAndSync()
        } else {
            container.libraryBookStore.clearCachedBooks()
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
                chapterCountByBookId = chapterCountByBookId,
                downloadedBooksById = downloadedBooks,
                activeDownloadsById = activeDownloads,
                downloadDirectoryPath = downloadDirectory.absolutePath,
                hasCustomDownloadDirectory = hasCustomDownloadDirectory,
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
                    val matched = allBooks.firstOrNull { it.bookId == progress.bookId }
                        ?: WebDavItem(
                            name = progress.title,
                            url = BookIdentity.extractRemoteUrl(progress.bookId),
                            relativePath = progress.relativePath,
                            isDirectory = false,
                            sizeBytes = null,
                            accountId = BookIdentity.extractAccountId(progress.bookId),
                            bookId = progress.bookId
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
                onRemoveBookFromCollection = { bookId, colId ->
                    scope.launch { container.collectionStore.removeBookFromCollection(colId, bookId) }
                },
                onMarkBookAsFinished = { book ->
                    scope.launch {
                        val existing = container.progressStore.getProgress(book.bookId)
                        val chapters = container.chapterStore.getChapters(book.bookId)
                        val chaptersEndMs = chapters.maxOfOrNull { it.endMs } ?: 0L
                        val resolvedDur = maxOf(existing?.durationMs ?: 0L, chaptersEndMs).coerceAtLeast(1_000L)
                        container.progressStore.upsert(
                            BookProgress(
                                bookId = book.bookId,
                                title = existing?.title?.takeIf { it.isNotBlank() } ?: book.name,
                                relativePath = existing?.relativePath?.takeIf { it.isNotBlank() } ?: book.relativePath,
                                positionMs = resolvedDur,
                                durationMs = resolvedDur,
                                lastPlayedAt = System.currentTimeMillis(),
                                playbackSpeed = existing?.playbackSpeed ?: 1.0f
                            )
                        )
                        container.syncProgressWithWebDav(pushIfDirty = true)
                    }
                },
                onResetBookProgress = { bookId ->
                    scope.launch {
                        container.progressStore.resetProgress(bookId)
                        container.syncProgressWithWebDav(pushIfDirty = true)
                    }
                },
                onLoadBookProperties = { bookId ->
                    if (bookId !in chapterCountByBookId) {
                        scope.launch {
                            val count = container.chapterStore.getChapters(bookId).size
                            chapterCountByBookId = chapterCountByBookId + (bookId to count)
                        }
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
                onUpsertAccount = { account ->
                    scope.launch {
                        container.settingsRepository.upsertAccount(account)
                    }
                },
                onDeleteAccount = { accountId ->
                    scope.launch {
                        container.settingsRepository.deleteAccount(accountId)
                    }
                },
                onSetPrimaryAccount = { accountId ->
                    scope.launch {
                        container.settingsRepository.setPrimaryAccount(accountId)
                    }
                },
                onSetAccountEnabled = { accountId, enabled ->
                    scope.launch {
                        container.settingsRepository.setAccountEnabled(accountId, enabled)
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
                onClearTestConnectionState = {
                    testConnectionMessage = null
                    testConnectionSucceeded = null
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
                },
                updateState = updateState,
                currentAppVersion = container.appUpdater.currentVersionName,
                onCheckForUpdates = { container.appUpdater.checkForUpdates(manual = true) },
                onOpenUpdateNotice = container.appUpdater::openAvailableNotice,
                onStartUpdateDownload = container.appUpdater::startDownload,
                onCancelUpdateDownload = container.appUpdater::cancelDownload,
                onInstallUpdateAndExit = { msiPath ->
                    container.appUpdater.launchMsiInstallerAndExit(msiPath) {
                        shutdownAndExit()
                    }
                },
                onSkipUpdateVersion = container.appUpdater::skipVersion,
                onDismissUpdateNotice = container.appUpdater::dismissNotice,
                onDownloadBook = container.bookDownloadManager::downloadBook,
                onCancelBookDownload = container.bookDownloadManager::cancelDownload,
                onDeleteLocalDownload = container.bookDownloadManager::deleteLocalDownload,
                onRevealLocalDownload = container.bookDownloadManager::revealBookInExplorer,
                onChooseDownloadDirectory = {
                    val currentDir = container.bookDownloadManager.downloadDirectory.value
                    SwingUtilities.invokeLater {
                        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
                        val chooser = JFileChooser(currentDir.takeIf { it.isDirectory }).apply {
                            dialogTitle = "Choose Audiobook Download Folder"
                            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                            isAcceptAllFileFilterUsed = false
                        }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            chooser.selectedFile?.let { picked ->
                                container.bookDownloadManager.setDownloadDirectory(picked)
                            }
                        }
                    }
                },
                onOpenDownloadDirectory = container.bookDownloadManager::openDownloadDirectoryInExplorer,
                onResetDownloadDirectory = { container.bookDownloadManager.setDownloadDirectory(null) },
                pendingUploadFile = pendingUploadFile,
                activeUploads = activeUploadsMap.values.toList(),
                uploadQuotasByAccountId = uploadQuotas,
                uploadFoldersByAccountId = uploadFolders,
                onPickLocalAudiobookForUpload = {
                    val startDir = container.bookDownloadManager.downloadDirectory.value
                    SwingUtilities.invokeLater {
                        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
                        val chooser = JFileChooser(startDir.takeIf { it.isDirectory }).apply {
                            dialogTitle = "Choose Local Audiobook to Upload"
                            fileSelectionMode = JFileChooser.FILES_ONLY
                            isAcceptAllFileFilterUsed = false
                            fileFilter = FileNameExtensionFilter(
                                "Audiobooks (*.m4b, *.m4a, *.mp4, *.mp3)",
                                "m4b", "m4a", "mp4", "mp3"
                            )
                        }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            chooser.selectedFile?.takeIf { it.isFile }?.let { picked ->
                                pendingUploadFile = picked
                                container.bookUploadManager.loadAccountsUploadMetadata(
                                    container.latestSettings.enabledAccounts
                                )
                            }
                        }
                    }
                },
                onConfirmUploadAudiobook = { account, remoteFolder ->
                    val file = pendingUploadFile
                    pendingUploadFile = null
                    if (file != null) {
                        container.bookUploadManager.startUpload(file, account, remoteFolder)
                    }
                },
                onDismissUploadDialog = { pendingUploadFile = null },
                onCancelUpload = container.bookUploadManager::cancelUpload,
                onDismissFailedUpload = container.bookUploadManager::dismissFailedUpload,
                onDeleteBookFromWebDav = { book, alsoDeleteLocal ->
                    val account = container.latestSettings.effectiveAccounts
                        .firstOrNull { it.id == book.accountId }
                        ?: container.latestSettings.primaryAccount
                    if (account != null) {
                        if (playerState.activeBookId == book.bookId) {
                            container.playbackController.stopAndClear()
                        }
                        container.bookUploadManager.deleteFromWebDav(
                            book = book,
                            account = account,
                            alsoDeleteLocal = alsoDeleteLocal,
                            onError = { err -> libraryErrorMessage = err }
                        )
                    } else {
                        libraryErrorMessage = "No WebDAV account found for this audiobook."
                    }
                }
            )
        }
    }
        }
    } catch (t: Throwable) {
        CoreLogger.e("DesktopMain", "Unhandled top-level exception: ${t.message}", t)
    }
}
