package com.example.audiobookstreamer.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audiobookstreamer.player.PlaybackPositionHelper
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.library.LibraryScreen
import com.example.audiobookstreamer.ui.library.LibraryViewModel
import com.example.audiobookstreamer.ui.player.MiniPlayerBar
import com.example.audiobookstreamer.ui.player.PlayerScreen
import com.example.audiobookstreamer.ui.player.PlayerViewModel
import com.example.audiobookstreamer.ui.settings.SettingsScreen
import com.example.audiobookstreamer.ui.settings.SettingsViewModel

private enum class AppTab(val label: String) {
    LIBRARY("Library"),
    SETTINGS("Settings");

    fun icon(): ImageVector = when (this) {
        LIBRARY -> AppIcons.Library
        SETTINGS -> AppIcons.Settings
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
    onPlaybackInitiated: () -> Unit = {}
) {
    var activeTab by rememberSaveable { mutableStateOf(AppTab.LIBRARY) }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }

    val libraryState by libraryViewModel.uiState.collectAsStateWithLifecycle()
    val settingsForm by settingsViewModel.formState.collectAsStateWithLifecycle()
    val playerState by playerViewModel.playerState.collectAsStateWithLifecycle()
    val lastPlayedBook by playerViewModel.lastPlayedBook.collectAsStateWithLifecycle()
    val savedSettings by playerViewModel.settingsState.collectAsStateWithLifecycle()

    LaunchedEffect(activeTab) {
        if (activeTab == AppTab.SETTINGS) {
            settingsViewModel.refreshCacheSize()
        }
    }

    LaunchedEffect(playerState.activeBookTitle) {
        if (playerState.activeBookTitle.isBlank() && showNowPlaying) {
            showNowPlaying = false
        }
    }

    BackHandler(enabled = !showNowPlaying && activeTab != AppTab.LIBRARY) {
        activeTab = AppTab.LIBRARY
    }

    val hasActiveBook = playerState.activeBookTitle.isNotBlank()
    val showMiniPlayer = !showNowPlaying && hasActiveBook

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                when (activeTab) {
                                    AppTab.LIBRARY -> "Library"
                                    AppTab.SETTINGS -> "Settings"
                                }
                            )
                        }
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        Column {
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
                            NavigationBar {
                                AppTab.entries.forEach { tab ->
                                    NavigationBarItem(
                                        selected = activeTab == tab,
                                        onClick = { activeTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = tab.icon(),
                                                contentDescription = tab.label
                                            )
                                        },
                                        label = { Text(tab.label) }
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(modifier = Modifier.fillMaxHeight()) {
                            AppTab.entries.forEach { tab ->
                                NavigationRailItem(
                                    selected = activeTab == tab,
                                    onClick = { activeTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = tab.icon(),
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
                                onOpenFolder = libraryViewModel::openFolder,
                                onOpenBook = { book ->
                                    onPlaybackInitiated()
                                    playerViewModel.openBook(book)
                                },
                                onResumeLastPlayed = { book ->
                                    onPlaybackInitiated()
                                    playerViewModel.resumeBook(book)
                                },
                                onNavigateUp = libraryViewModel::navigateUp,
                                onRefresh = libraryViewModel::refresh,
                                onOpenSettings = { activeTab = AppTab.SETTINGS },
                                modifier = contentModifier
                            )

                            AppTab.SETTINGS -> SettingsScreen(
                                formState = settingsForm,
                                onBaseUrlChange = settingsViewModel::onBaseUrlChange,
                                onUsernameChange = settingsViewModel::onUsernameChange,
                                onPasswordChange = settingsViewModel::onPasswordChange,
                                onTestConnectionClick = settingsViewModel::testConnection,
                                onSaveClick = settingsViewModel::saveSettings,
                                onMaxCacheSizeChange = settingsViewModel::onMaxCacheSizeChange,
                                onMaxCacheSizeCommitted = settingsViewModel::persistMaxCacheSize,
                                onWifiPreloadChange = settingsViewModel::onWifiPreloadChange,
                                onClearCacheClick = {
                                    settingsViewModel.clearCache {
                                        playerViewModel.clearPlaybackCache()
                                    }
                                },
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
                        title = { Text("Now Playing") },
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
                        playerViewModel.skipBy(PlaybackPositionHelper.SKIP_BACK_MS)
                    },
                    onSkipForward = {
                        playerViewModel.skipBy(PlaybackPositionHelper.SKIP_FORWARD_MS)
                    },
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
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }
    }
}
