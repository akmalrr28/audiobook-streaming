package com.example.audiobookstreamer.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.update.AppUpdateState
import com.example.audiobookstreamer.data.update.ReleaseInfo
import com.example.audiobookstreamer.data.upload.PickedAndroidAudiobook
import com.example.audiobookstreamer.data.webdav.UploadProgress
import com.example.audiobookstreamer.data.webdav.WebDavStorageQuota
import com.example.audiobookstreamer.player.PlaybackPositionHelper
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.library.AddToCollectionSheet
import com.example.audiobookstreamer.ui.library.CollectionNameDialog
import com.example.audiobookstreamer.ui.library.LibraryErrorType
import com.example.audiobookstreamer.ui.library.LibraryScreen
import com.example.audiobookstreamer.ui.library.LibraryViewModel
import com.example.audiobookstreamer.ui.library.SelectionPurpose
import com.example.audiobookstreamer.ui.player.MiniPlayerBar
import com.example.audiobookstreamer.ui.player.PlayerScreen
import com.example.audiobookstreamer.ui.player.PlayerViewModel
import com.example.audiobookstreamer.ui.settings.SettingsScreen
import com.example.audiobookstreamer.ui.settings.SettingsSection
import com.example.audiobookstreamer.ui.settings.SettingsViewModel
import com.example.audiobookstreamer.ui.theme.UiSansFontFamily
import com.example.audiobookstreamer.ui.theme.tabular
import com.example.audiobookstreamer.ui.update.AppUpdateSheet
import com.example.audiobookstreamer.ui.upload.UploadAudiobookSheet

private enum class AppTab(val label: String) {
    LIBRARY("Library"),
    SETTINGS("Settings");

    fun selectedIcon(): ImageVector = when (this) {
        LIBRARY -> AppIcons.LibraryFilled
        SETTINGS -> AppIcons.Settings
    }

    fun unselectedIcon(): ImageVector = when (this) {
        LIBRARY -> AppIcons.Library
        SETTINGS -> AppIcons.SettingsOutlined
    }
}

/**
 * Top-level Material 3 shell with 2 primary destinations (Library, Settings),
 * a swipe-to-stop persistent Mini-Player, and a full-screen Now Playing sheet
 * opened by tapping the Mini-Player.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    libraryViewModel: LibraryViewModel,
    playerViewModel: PlayerViewModel,
    settingsViewModel: SettingsViewModel,
    updateState: AppUpdateState = AppUpdateState.Idle,
    currentAppVersion: String = "1.2.0",
    notificationsEnabled: Boolean = true,
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdateNotice: () -> Unit = {},
    onStartUpdateDownload: (ReleaseInfo) -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onInstallUpdate: (String) -> Unit = {},
    onSkipUpdateVersion: (ReleaseInfo) -> Unit = {},
    onDismissUpdateNotice: () -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    downloadDirectoryLabel: String = "App storage / Audiobooks (default)",
    hasCustomDownloadDirectory: Boolean = false,
    downloadedBookCount: Int = 0,
    downloadedTotalBytes: Long = 0L,
    onPickDownloadDirectory: () -> Unit = {},
    onResetDownloadDirectory: () -> Unit = {},
    onDownloadBook: (WebDavItem) -> Unit = {},
    onCancelBookDownload: (String) -> Unit = {},
    onDeleteLocalDownload: (String) -> Unit = {},
    pendingPickedAudiobook: PickedAndroidAudiobook? = null,
    activeUploads: List<UploadProgress> = emptyList(),
    accountQuotas: Map<String, WebDavStorageQuota> = emptyMap(),
    foldersByAccountId: Map<String, List<String>> = emptyMap(),
    onPickLocalAudiobookForUpload: () -> Unit = {},
    onConfirmUploadAudiobook: (PickedAndroidAudiobook, WebDavAccount, String) -> Unit = { _, _, _ -> },
    onDismissUploadSheet: () -> Unit = {},
    onCancelUpload: (String) -> Unit = {},
    onDismissFailedUpload: (String) -> Unit = {},
    onDeleteBookFromWebDav: (book: WebDavItem, alsoDeleteLocal: Boolean) -> Unit = { _, _ -> },
    onPlaybackInitiated: () -> Unit = {}
) {
    var activeTab by rememberSaveable { mutableStateOf(AppTab.LIBRARY) }
    var activeSettingsSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    var showCreateCollectionDialog by remember { mutableStateOf(false) }
    var showAddToCollectionSheet by remember { mutableStateOf(false) }
    var autoLaunchedInstallerPath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(updateState) {
        if (updateState is AppUpdateState.ReadyToInstall &&
            !updateState.needsInstallPermission &&
            autoLaunchedInstallerPath != updateState.installerPath
        ) {
            autoLaunchedInstallerPath = updateState.installerPath
            onInstallUpdate(updateState.installerPath)
        }
    }

    val libraryState by libraryViewModel.uiState.collectAsStateWithLifecycle()
    val settingsForm by settingsViewModel.formState.collectAsStateWithLifecycle()
    val playerState by playerViewModel.playerState.collectAsStateWithLifecycle()
    val lastPlayedBook by playerViewModel.lastPlayedBook.collectAsStateWithLifecycle()
    val savedSettings by playerViewModel.settingsState.collectAsStateWithLifecycle()

    LaunchedEffect(activeTab) {
        if (activeTab == AppTab.SETTINGS) {
            settingsViewModel.refreshCacheSize()
            if (libraryState.isSelectionMode) {
                libraryViewModel.exitSelectionMode()
            }
        } else {
            activeSettingsSection = null
        }
    }

    LaunchedEffect(playerState.activeBookTitle) {
        if (playerState.activeBookTitle.isBlank() && showNowPlaying) {
            showNowPlaying = false
        }
    }

    BackHandler(enabled = !showNowPlaying && activeTab != AppTab.LIBRARY && activeSettingsSection == null) {
        activeTab = AppTab.LIBRARY
    }

    val hasActiveBook = playerState.activeBookTitle.isNotBlank()
    val showMiniPlayer = !showNowPlaying && hasActiveBook

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            val isLibrarySelection = activeTab == AppTab.LIBRARY && libraryState.isSelectionMode
            val topBarContainerColor by animateColorAsState(
                targetValue = if (isLibrarySelection) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.surface
                },
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                label = "topBarContainerColor"
            )

            Scaffold(
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = topBarContainerColor
                        ),
                        title = {
                            val titleText = if (isLibrarySelection) {
                                val count = libraryState.selectedBookIds.size
                                if (count == 0) "Select audiobooks" else "$count selected"
                            } else {
                                when (activeTab) {
                                    AppTab.LIBRARY -> "Library"
                                    AppTab.SETTINGS -> activeSettingsSection?.title ?: "Settings"
                                }
                            }
                            AnimatedContent(
                                targetState = titleText,
                                transitionSpec = {
                                    (fadeIn(tween(170, easing = FastOutSlowInEasing)) +
                                        slideInVertically(tween(170, easing = FastOutSlowInEasing)) { it / 4 })
                                        .togetherWith(
                                            fadeOut(tween(110)) +
                                                slideOutVertically(tween(110)) { -it / 4 }
                                        )
                                },
                                label = "topBarTitleTransition"
                            ) { label ->
                                val titleStyle = if (isLibrarySelection) {
                                    MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = UiSansFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 19.sp
                                    ).tabular()
                                } else {
                                    MaterialTheme.typography.titleLarge
                                }
                                Text(
                                    text = label,
                                    style = titleStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        navigationIcon = {
                            val showSettingsBack = activeTab == AppTab.SETTINGS && activeSettingsSection != null
                            AnimatedVisibility(
                                visible = isLibrarySelection || showSettingsBack,
                                enter = fadeIn(tween(160)),
                                exit = fadeOut(tween(110))
                            ) {
                                IconButton(
                                    onClick = {
                                        if (isLibrarySelection) {
                                            libraryViewModel.exitSelectionMode()
                                        } else {
                                            activeSettingsSection = null
                                        }
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isLibrarySelection) AppIcons.Close else AppIcons.ArrowUpward,
                                        contentDescription = if (isLibrarySelection) "Cancel selection" else "Back to Settings"
                                    )
                                }
                            }
                        },
                        actions = {
                            AnimatedContent(
                                targetState = isLibrarySelection,
                                transitionSpec = {
                                    fadeIn(tween(160)).togetherWith(fadeOut(tween(110)))
                                },
                                label = "topBarActionsTransition"
                            ) { inSelection ->
                                if (inSelection) {
                                    val selectedCount = libraryState.selectedBookIds.size
                                    when (libraryState.selectionPurpose) {
                                        SelectionPurpose.EDIT_COLLECTION -> {
                                            TextButton(
                                                onClick = libraryViewModel::saveEditedCollectionSelection
                                            ) {
                                                Text("Save")
                                            }
                                        }
                                        SelectionPurpose.CREATE_COLLECTION -> {
                                            TextButton(
                                                onClick = { showCreateCollectionDialog = true },
                                                enabled = selectedCount > 0
                                            ) {
                                                Text("Next")
                                            }
                                        }
                                        SelectionPurpose.ADD_TO_COLLECTION -> {
                                            TextButton(
                                                onClick = {
                                                    if (libraryState.collections.isNotEmpty()) {
                                                        showAddToCollectionSheet = true
                                                    } else {
                                                        showCreateCollectionDialog = true
                                                    }
                                                },
                                                enabled = selectedCount > 0
                                            ) {
                                                Text("Add")
                                            }
                                        }
                                        SelectionPurpose.NONE -> Unit
                                    }
                                } else if (activeTab == AppTab.LIBRARY &&
                                    libraryState.errorType != LibraryErrorType.MISSING_CREDENTIALS
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (settingsForm.hasAnyActiveAccount) {
                                            IconButton(
                                                onClick = onPickLocalAudiobookForUpload,
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = AppIcons.Add,
                                                    contentDescription = "Add local audiobook"
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = libraryViewModel::refresh,
                                            enabled = !libraryState.isLoading,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.Refresh,
                                                contentDescription = "Refresh library"
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    )
                }
            ) { innerPadding ->
                val navBarBottom = innerPadding.calculateBottomPadding()
                val floatingBottomPadding = when {
                    useRail -> 24.dp + navBarBottom
                    showMiniPlayer -> 180.dp + navBarBottom
                    else -> 96.dp + navBarBottom
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = innerPadding.calculateTopPadding())
                ) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (useRail) {
                            NavigationRail(modifier = Modifier.fillMaxHeight()) {
                                AppTab.entries.forEach { tab ->
                                    NavigationRailItem(
                                        selected = activeTab == tab,
                                        onClick = { activeTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = if (activeTab == tab) tab.selectedIcon() else tab.unselectedIcon(),
                                                contentDescription = tab.label
                                            )
                                        },
                                        label = { Text(tab.label) }
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            val contentModifier = Modifier.weight(1f)
                            when (activeTab) {
                                AppTab.LIBRARY -> LibraryScreen(
                                    uiState = libraryState,
                                    onOpenBook = { book ->
                                        onPlaybackInitiated()
                                        playerViewModel.openBook(book)
                                    },
                                    onResumeLastPlayed = { book ->
                                        onPlaybackInitiated()
                                        playerViewModel.resumeBook(book)
                                    },
                                    onSelectCollection = libraryViewModel::selectCollection,
                                    onStartCreateCollection = libraryViewModel::startCreateCollectionSelection,
                                    onStartEditCollection = libraryViewModel::startEditCollectionSelection,
                                    onLongPressBook = libraryViewModel::startAddSelectionWithBook,
                                    onToggleBookSelection = libraryViewModel::toggleBookSelection,
                                    onExitSelectionMode = libraryViewModel::exitSelectionMode,
                                    onRenameCollection = libraryViewModel::renameCollection,
                                    onDeleteCollection = libraryViewModel::deleteCollection,
                                    onAddBookToCollection = { bookId ->
                                        libraryViewModel.startAddSelectionWithBook(bookId)
                                        if (libraryState.collections.isNotEmpty()) {
                                            showAddToCollectionSheet = true
                                        } else {
                                            showCreateCollectionDialog = true
                                        }
                                    },
                                    onRemoveBookFromCollection = libraryViewModel::removeBookFromCollection,
                                    onResetBookProgress = libraryViewModel::resetBookProgress,
                                    onMarkBookAsFinished = libraryViewModel::markBookAsFinished,
                                    onLoadBookProperties = libraryViewModel::loadChapterCountForProperties,
                                    onDownloadBook = onDownloadBook,
                                    onCancelBookDownload = onCancelBookDownload,
                                    onDeleteLocalDownload = onDeleteLocalDownload,
                                    activeUploads = activeUploads,
                                    onCancelUpload = onCancelUpload,
                                    onDismissFailedUpload = onDismissFailedUpload,
                                    onDeleteBookFromWebDav = onDeleteBookFromWebDav,
                                    onRefresh = libraryViewModel::refresh,
                                    onOpenSettings = {
                                        activeTab = AppTab.SETTINGS
                                        activeSettingsSection = SettingsSection.WEBDAV
                                    },
                                    bottomContentPadding = floatingBottomPadding,
                                    modifier = contentModifier
                                )

                                AppTab.SETTINGS -> SettingsScreen(
                                    formState = settingsForm,
                                    activeSection = activeSettingsSection,
                                    onSelectSection = { activeSettingsSection = it },
                                    onAccountNameChange = settingsViewModel::onAccountNameChange,
                                    onBaseUrlChange = settingsViewModel::onBaseUrlChange,
                                    onUsernameChange = settingsViewModel::onUsernameChange,
                                    onPasswordChange = settingsViewModel::onPasswordChange,
                                    onOpenAddAccount = settingsViewModel::openAddAccountDialog,
                                    onOpenEditAccount = settingsViewModel::openEditAccountDialog,
                                    onDismissAccountDialog = settingsViewModel::dismissAccountDialog,
                                    onSetAccountEnabled = settingsViewModel::setAccountEnabled,
                                    onSetPrimaryAccount = settingsViewModel::setPrimaryAccount,
                                    onDeleteAccount = settingsViewModel::deleteAccount,
                                    onTestConnectionClick = settingsViewModel::testConnection,
                                    onSaveClick = settingsViewModel::saveSettings,
                                    onMaxCacheSizeChange = settingsViewModel::onMaxCacheSizeChange,
                                    onMaxCacheSizeCommitted = settingsViewModel::persistMaxCacheSize,
                                    onWifiPreloadChange = settingsViewModel::onWifiPreloadChange,
                                    onAppThemeSelected = settingsViewModel::onAppThemeSelected,
                                    onPauseRewindChange = settingsViewModel::onPauseRewindChange,
                                    onPauseRewindCommitted = settingsViewModel::persistPauseRewind,
                                    onSkipBackChange = settingsViewModel::onSkipBackChange,
                                    onSkipBackCommitted = settingsViewModel::persistSkipBack,
                                    onSkipForwardChange = settingsViewModel::onSkipForwardChange,
                                    onSkipForwardCommitted = settingsViewModel::persistSkipForward,
                                    onClearCacheClick = {
                                        settingsViewModel.clearCache {
                                            playerViewModel.clearPlaybackCache()
                                        }
                                    },
                                    onProgressSyncChange = settingsViewModel::onProgressSyncChange,
                                    onSyncNowClick = settingsViewModel::syncProgressNow,
                                    updateState = updateState,
                                    currentAppVersion = currentAppVersion,
                                    notificationsEnabled = notificationsEnabled,
                                    onCheckForUpdates = onCheckForUpdates,
                                    onOpenUpdateNotice = onOpenUpdateNotice,
                                    onStartUpdateDownload = onStartUpdateDownload,
                                    onInstallUpdate = onInstallUpdate,
                                    onOpenNotificationSettings = onOpenNotificationSettings,
                                    downloadDirectoryLabel = downloadDirectoryLabel,
                                    hasCustomDownloadDirectory = hasCustomDownloadDirectory,
                                    downloadedBookCount = downloadedBookCount,
                                    downloadedTotalBytes = downloadedTotalBytes,
                                    onPickDownloadDirectory = onPickDownloadDirectory,
                                    onResetDownloadDirectory = onResetDownloadDirectory,
                                    bottomContentPadding = floatingBottomPadding,
                                    modifier = contentModifier
                                )
                            }

                            if (useRail) {
                                AnimatedVisibility(
                                    visible = showMiniPlayer,
                                    enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
                                    exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(150))
                                ) {
                                    MiniPlayerBar(
                                        playerState = playerState,
                                        onOpenPlayer = { showNowPlaying = true },
                                        onTogglePlayPause = {
                                            onPlaybackInitiated()
                                            playerViewModel.togglePlayPause()
                                        },
                                        onStopPlayback = {
                                            playerViewModel.stopPlayback()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Unified morphing floating island: seamlessly expands to embed Mini-Player
                    if (!useRail) {
                        val navDestinations = remember {
                            AppTab.entries.map { tab ->
                                BottomNavDestination(
                                    id = tab.name,
                                    label = tab.label,
                                    selectedIcon = tab.selectedIcon(),
                                    unselectedIcon = tab.unselectedIcon()
                                )
                            }
                        }
                        AudiobookBottomBar(
                            destinations = navDestinations,
                            selectedIndex = AppTab.entries.indexOf(activeTab),
                            onSelectIndex = { idx ->
                                activeTab = AppTab.entries[idx]
                            },
                            showMiniPlayer = showMiniPlayer,
                            miniPlayerContent = {
                                MiniPlayerBar(
                                    playerState = playerState,
                                    onOpenPlayer = { showNowPlaying = true },
                                    onTogglePlayPause = {
                                        onPlaybackInitiated()
                                        playerViewModel.togglePlayPause()
                                    },
                                    onStopPlayback = {
                                        playerViewModel.stopPlayback()
                                    },
                                    embeddedInDock = true
                                )
                            },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }
        }

        // Full-screen Now Playing surface opened from the Mini-Player
        AnimatedVisibility(
            visible = showNowPlaying && hasActiveBook,
            enter = slideInVertically(tween(240)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(150))
        ) {
            BackHandler(enabled = showNowPlaying) {
                showNowPlaying = false
            }

            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                text = "Now Playing",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = { showNowPlaying = false },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.CollapseDown,
                                    contentDescription = "Minimize player"
                                )
                            }
                        }
                    )
                }
            ) { innerPadding ->
                PlayerScreen(
                    hasCredentials = savedSettings.hasCredentials,
                    playerState = playerState,
                    lastPlayedBook = lastPlayedBook,
                    onResumeLastPlayed = { book ->
                        onPlaybackInitiated()
                        playerViewModel.resumeBook(book)
                    },
                    onRetry = {
                        onPlaybackInitiated()
                        playerViewModel.retryCurrentBook()
                    },
                    onTogglePlayPause = {
                        onPlaybackInitiated()
                        playerViewModel.togglePlayPause()
                    },
                    onSkipBack = {
                        playerViewModel.skipBy(-(savedSettings.skipBackSeconds * 1_000L))
                    },
                    onSkipForward = {
                        playerViewModel.skipBy(savedSettings.skipForwardSeconds * 1_000L)
                    },
                    skipBackSeconds = savedSettings.skipBackSeconds,
                    skipForwardSeconds = savedSettings.skipForwardSeconds,
                    onSeekTo = playerViewModel::seekTo,
                    onPreviousChapter = playerViewModel::previousChapter,
                    onNextChapter = playerViewModel::nextChapter,
                    onPlaybackSpeedChange = playerViewModel::setPlaybackSpeed,
                    onOpenLibrary = {
                        showNowPlaying = false
                        activeTab = AppTab.LIBRARY
                    },
                    onOpenSettings = {
                        showNowPlaying = false
                        activeTab = AppTab.SETTINGS
                        activeSettingsSection = SettingsSection.WEBDAV
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }

        if (showCreateCollectionDialog) {
            val selectedCount = libraryState.selectedBookIds.size
            CollectionNameDialog(
                title = "New collection",
                confirmLabel = "Create",
                supportingNote = if (selectedCount == 1) {
                    "1 audiobook selected. Stored on this device only."
                } else {
                    "$selectedCount audiobooks selected. Stored on this device only."
                },
                onDismiss = { showCreateCollectionDialog = false },
                onConfirm = { name ->
                    libraryViewModel.createCollectionFromSelection(name)
                    showCreateCollectionDialog = false
                }
            )
        }

        if (showAddToCollectionSheet) {
            AddToCollectionSheet(
                selectedCount = libraryState.selectedBookIds.size,
                collections = libraryState.collections,
                countForCollection = libraryState::visibleCountFor,
                onCreateNewCollection = {
                    showAddToCollectionSheet = false
                    showCreateCollectionDialog = true
                },
                onSelectCollection = { collectionId ->
                    libraryViewModel.addSelectionToExistingCollection(collectionId)
                    showAddToCollectionSheet = false
                },
                onDismiss = { showAddToCollectionSheet = false }
            )
        }

        AppUpdateSheet(
            updateState = updateState,
            currentVersionName = currentAppVersion,
            onStartDownload = onStartUpdateDownload,
            onCancelDownload = onCancelUpdateDownload,
            onInstallNow = onInstallUpdate,
            onSkipVersion = onSkipUpdateVersion,
            onDismiss = onDismissUpdateNotice
        )

        pendingPickedAudiobook?.let { picked ->
            UploadAudiobookSheet(
                picked = picked,
                accounts = settingsForm.accounts,
                quotasByAccountId = accountQuotas,
                foldersByAccountId = foldersByAccountId,
                onConfirmUpload = { account, folder ->
                    onConfirmUploadAudiobook(picked, account, folder)
                },
                onDismiss = onDismissUploadSheet
            )
        }
    }
}
