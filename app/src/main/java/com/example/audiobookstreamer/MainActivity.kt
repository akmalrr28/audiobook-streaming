package com.example.audiobookstreamer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.example.audiobookstreamer.ui.library.LibraryViewModel
import com.example.audiobookstreamer.ui.navigation.AppShell
import com.example.audiobookstreamer.ui.player.PlayerViewModel
import com.example.audiobookstreamer.ui.settings.SettingsViewModel
import com.example.audiobookstreamer.ui.theme.AudiobookStreamerTheme

/** Single-activity entry point for the Audiobook Streamer app. */
class MainActivity : ComponentActivity() {

    private val app by lazy {
        application as AudiobookApplication
    }

    private val libraryViewModel by viewModels<LibraryViewModel> {
        LibraryViewModel.Factory(
            app.settingsRepository,
            app.webDavClient,
            app.progressRepository,
            app.libraryCollectionRepository,
            app.bookCoverRepository
        )
    }

    private val settingsViewModel by viewModels<SettingsViewModel> {
        SettingsViewModel.Factory(
            app.settingsRepository,
            app.mediaCacheManager,
            app.webDavClient
        )
    }

    private val playerViewModel by viewModels<PlayerViewModel> {
        PlayerViewModel.Factory(
            applicationContext,
            app.settingsRepository,
            app.progressRepository,
            app.mediaCacheManager,
            app.playbackStateStore
        )
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Playback works even if notification permission is denied; system simply hides notifications on Android 13+.
    }

    private var hasPromptedNotificationPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AudiobookStreamerTheme {
                AppShell(
                    libraryViewModel = libraryViewModel,
                    playerViewModel = playerViewModel,
                    settingsViewModel = settingsViewModel,
                    onPlaybackInitiated = ::requestNotificationPermissionIfNeeded
                )
            }
        }
    }

    override fun onStop() {
        playerViewModel.persistProgressNow()
        super.onStop()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (hasPromptedNotificationPermission) return
        hasPromptedNotificationPermission = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
