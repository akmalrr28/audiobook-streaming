package com.example.audiobookstreamer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.audiobookstreamer.data.db.AppDatabase
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.webdav.WebDavClient
import com.example.audiobookstreamer.ui.library.LibraryViewModel
import com.example.audiobookstreamer.ui.navigation.AppShell
import com.example.audiobookstreamer.ui.player.PlayerViewModel
import com.example.audiobookstreamer.ui.settings.SettingsViewModel
import com.example.audiobookstreamer.ui.theme.AudiobookStreamerTheme

/** Single-activity entry point for the Audiobook Streamer app. */
class MainActivity : ComponentActivity() {

    private val settingsRepository by lazy {
        SettingsRepository(applicationContext)
    }

    private val progressRepository by lazy {
        val db = AppDatabase.getInstance(applicationContext)
        ProgressRepository(db.bookProgressDao())
    }

    private val webDavClient by lazy {
        WebDavClient()
    }

    private val libraryViewModel by viewModels<LibraryViewModel> {
        LibraryViewModel.Factory(settingsRepository, webDavClient, progressRepository)
    }

    private val settingsViewModel by viewModels<SettingsViewModel> {
        SettingsViewModel.Factory(settingsRepository)
    }

    private val playerViewModel by viewModels<PlayerViewModel> {
        PlayerViewModel.Factory(applicationContext, settingsRepository, progressRepository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AudiobookStreamerTheme {
                AppShell(
                    libraryViewModel = libraryViewModel,
                    playerViewModel = playerViewModel,
                    settingsViewModel = settingsViewModel
                )
            }
        }
    }

    override fun onStop() {
        playerViewModel.persistProgressNow()
        super.onStop()
    }
}
