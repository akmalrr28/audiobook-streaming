package com.example.audiobookstreamer.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
    PLAYER("Player"),
    SETTINGS("Settings");

    fun icon(): ImageVector = when (this) {
        LIBRARY -> AppIcons.Library
        PLAYER -> AppIcons.Headphones
        SETTINGS -> AppIcons.Settings
    }
}

/**
 * Top-level Material 3 shell with adaptive bottom NavigationBar / NavigationRail,
 * persistent Mini-Player, and Back-to-Library navigation.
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

    BackHandler(enabled = activeTab != AppTab.LIBRARY) {
        activeTab = AppTab.LIBRARY
    }

    val showMiniPlayer = activeTab != AppTab.PLAYER && playerState.activeBookTitle.isNotBlank()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (activeTab) {
                                AppTab.LIBRARY -> "Library"
                                AppTab.PLAYER -> "Now Playing"
                                AppTab.SETTINGS -> "Settings"
                            }
                        )
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    Column {
                        if (showMiniPlayer) {
                            MiniPlayerBar(
                                playerState = playerState,
                                onOpenPlayer = { activeTab = AppTab.PLAYER },
                                onTogglePlayPause = {
                                    onPlaybackInitiated()
                                    playerViewModel.togglePlayPause()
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
                                activeTab = AppTab.PLAYER
                            },
                            onResumeLastPlayed = { book ->
                                onPlaybackInitiated()
                                playerViewModel.resumeBook(book)
                                activeTab = AppTab.PLAYER
                            },
                            onNavigateUp = libraryViewModel::navigateUp,
                            onRefresh = libraryViewModel::refresh,
                            onOpenSettings = { activeTab = AppTab.SETTINGS },
                            modifier = contentModifier
                        )

                        AppTab.PLAYER -> PlayerScreen(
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
                            onOpenLibrary = { activeTab = AppTab.LIBRARY },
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
                            onClearCacheClick = {
                                settingsViewModel.clearCache {
                                    playerViewModel.clearPlaybackCache()
                                }
                            },
                            modifier = contentModifier
                        )
                    }

                    if (useRail && showMiniPlayer) {
                        MiniPlayerBar(
                            playerState = playerState,
                            onOpenPlayer = { activeTab = AppTab.PLAYER },
                            onTogglePlayPause = {
                                onPlaybackInitiated()
                                playerViewModel.togglePlayPause()
                            }
                        )
                    }
                }
            }
        }
    }
}
