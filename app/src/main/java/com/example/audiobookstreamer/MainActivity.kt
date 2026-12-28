package com.example.audiobookstreamer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
            app.bookCoverRepository,
            app.chapterCacheRepository,
            onSyncProgress = { app.syncProgressWithWebDav(pushIfDirty = true, forcePull = true) }
        )
    }

    private val settingsViewModel by viewModels<SettingsViewModel> {
        SettingsViewModel.Factory(
            app.settingsRepository,
            app.mediaCacheManager,
            app.webDavClient,
            app.progressSyncManager.state,
            syncNowAction = { app.syncProgressWithWebDav(pushIfDirty = true, forcePull = true) }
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

    private val notificationsEnabledState = mutableStateOf(true)

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsEnabledState.value = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
    }

    private var hasPromptedNotificationPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refreshNotificationPermissionState()
        app.appUpdater.checkForUpdatesIfDue()
        setContent {
            val settingsForm by settingsViewModel.formState.collectAsStateWithLifecycle()
            val updateState by app.appUpdater.state.collectAsStateWithLifecycle()
            AudiobookStreamerTheme(appTheme = settingsForm.appTheme) {
                AppShell(
                    libraryViewModel = libraryViewModel,
                    playerViewModel = playerViewModel,
                    settingsViewModel = settingsViewModel,
                    updateState = updateState,
                    currentAppVersion = app.appUpdater.currentVersionName,
                    notificationsEnabled = notificationsEnabledState.value,
                    onCheckForUpdates = { app.appUpdater.checkForUpdates(manual = true) },
                    onOpenUpdateNotice = app.appUpdater::openAvailableNotice,
                    onStartUpdateDownload = app.appUpdater::startDownload,
                    onCancelUpdateDownload = app.appUpdater::cancelDownload,
                    onInstallUpdate = { apkPath ->
                        app.appUpdater.launchInstallerOrPermission(this@MainActivity, apkPath)
                    },
                    onSkipUpdateVersion = app.appUpdater::skipVersion,
                    onDismissUpdateNotice = app.appUpdater::dismissNotice,
                    onOpenNotificationSettings = ::openAppNotificationSettings,
                    onPlaybackInitiated = ::requestNotificationPermissionIfNeeded
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshNotificationPermissionState()
        app.appUpdater.refreshInstallPermissionState()
    }

    override fun onStop() {
        playerViewModel.persistProgressNow()
        super.onStop()
    }

    private fun refreshNotificationPermissionState() {
        notificationsEnabledState.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun openAppNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        startActivity(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (hasPromptedNotificationPermission) return
        hasPromptedNotificationPermission = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            notificationsEnabledState.value = granted
            if (!granted) {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
