package com.example.audiobookstreamer.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audiobookstreamer.ui.library.LibraryScreen
import com.example.audiobookstreamer.ui.library.LibraryViewModel
import com.example.audiobookstreamer.ui.player.PlayerScreen
import com.example.audiobookstreamer.ui.player.PlayerViewModel
import com.example.audiobookstreamer.ui.settings.SettingsScreen
import com.example.audiobookstreamer.ui.settings.SettingsViewModel

private enum class AppTab(val label: String) {
    LIBRARY("Pustaka"),
    PLAYER("Pemutar"),
    SETTINGS("Pengaturan")
}

/**
 * Top-level Material 3 shell switching between library browser, player, and settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    libraryViewModel: LibraryViewModel,
    playerViewModel: PlayerViewModel,
    settingsViewModel: SettingsViewModel
) {
    var activeTab by rememberSaveable { mutableStateOf(AppTab.LIBRARY) }

    val libraryState by libraryViewModel.uiState.collectAsStateWithLifecycle()
    val settingsForm by settingsViewModel.formState.collectAsStateWithLifecycle()
    val playerState by playerViewModel.playerState.collectAsStateWithLifecycle()
    val lastPlayedBook by playerViewModel.lastPlayedBook.collectAsStateWithLifecycle()
    val savedSettings by playerViewModel.settingsState.collectAsStateWithLifecycle()
    val filePathInput by playerViewModel.filePathInput.collectAsStateWithLifecycle()

    LaunchedEffect(activeTab) {
        if (activeTab == AppTab.SETTINGS) {
            settingsViewModel.refreshCacheSize()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Audiobook Streamer") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            PrimaryTabRow(selectedTabIndex = activeTab.ordinal) {
                AppTab.entries.forEach { tab ->
                    Tab(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        text = { Text(tab.label) }
                    )
                }
            }

            when (activeTab) {
                AppTab.LIBRARY -> LibraryScreen(
                    uiState = libraryState,
                    onOpenFolder = libraryViewModel::openFolder,
                    onOpenBook = { book ->
                        playerViewModel.openBook(book)
                        activeTab = AppTab.PLAYER
                    },
                    onResumeLastPlayed = { book ->
                        playerViewModel.resumeBook(book)
                        activeTab = AppTab.PLAYER
                    },
                    onNavigateUp = libraryViewModel::navigateUp,
                    onRefresh = libraryViewModel::refresh,
                    onOpenSettings = { activeTab = AppTab.SETTINGS },
                    modifier = Modifier.weight(1f)
                )

                AppTab.PLAYER -> PlayerScreen(
                    filePathInput = filePathInput,
                    hasCredentials = savedSettings.hasCredentials,
                    playerState = playerState,
                    lastPlayedBook = lastPlayedBook,
                    onFilePathChange = playerViewModel::onFilePathChange,
                    onStartStreaming = playerViewModel::startStreaming,
                    onResumeLastPlayed = playerViewModel::resumeBook,
                    onTogglePlayPause = playerViewModel::togglePlayPause,
                    onSeekTo = playerViewModel::seekTo,
                    onPreviousChapter = playerViewModel::previousChapter,
                    onNextChapter = playerViewModel::nextChapter,
                    onPlaybackSpeedChange = playerViewModel::setPlaybackSpeed,
                    onOpenSettings = { activeTab = AppTab.SETTINGS },
                    modifier = Modifier.weight(1f)
                )

                AppTab.SETTINGS -> SettingsScreen(
                    formState = settingsForm,
                    onBaseUrlChange = settingsViewModel::onBaseUrlChange,
                    onUsernameChange = settingsViewModel::onUsernameChange,
                    onPasswordChange = settingsViewModel::onPasswordChange,
                    onSaveClick = settingsViewModel::saveSettings,
                    onMaxCacheSizeChange = settingsViewModel::onMaxCacheSizeChange,
                    onMaxCacheSizeCommitted = settingsViewModel::persistMaxCacheSize,
                    onClearCacheClick = {
                        settingsViewModel.clearCache {
                            playerViewModel.clearPlaybackCache()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
