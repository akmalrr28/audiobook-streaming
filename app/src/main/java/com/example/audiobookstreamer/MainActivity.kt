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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.audiobookstreamer.data.upload.PickedAndroidAudiobook
import com.example.audiobookstreamer.ui.library.LibraryViewModel
import com.example.audiobookstreamer.ui.navigation.AppShell
import com.example.audiobookstreamer.ui.player.PlayerViewModel
import com.example.audiobookstreamer.ui.settings.SettingsViewModel
import com.example.audiobookstreamer.ui.theme.AudiobookStreamerTheme
import kotlinx.coroutines.launch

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
            app.bookDownloadManager,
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

    private val pendingPickedAudiobookState = mutableStateOf<PickedAndroidAudiobook?>(null)
    private val pickErrorMessageState = mutableStateOf<String?>(null)

    private val pickDownloadDirectoryLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            lifecycleScope.launch {
                app.bookDownloadManager.setCustomDownloadTree(treeUri)
            }
        }
    }

    private val pickLocalAudiobookLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val inspected = app.bookUploadManager.inspectPickedUri(uri)
            inspected.fold(
                onSuccess = { picked ->
                    pendingPickedAudiobookState.value = picked
                    app.bookUploadManager.loadAccountsUploadMetadata(app.latestSettings.enabledAccounts)
                },
                onFailure = { err ->
                    pickErrorMessageState.value = err.message ?: "Unsupported file selected."
                }
            )
        }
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
            val downloadDirPair by app.settingsRepository.downloadDirectoryFlow.collectAsStateWithLifecycle(
                initialValue = "" to ""
            )
            val downloadedBooks by app.bookDownloadManager.downloadedBooks.collectAsStateWithLifecycle()
            val activeUploadsMap by app.bookUploadManager.activeUploads.collectAsStateWithLifecycle()
            val accountQuotas by app.bookUploadManager.accountQuotas.collectAsStateWithLifecycle()
            val foldersByAccountId by app.bookUploadManager.foldersByAccountId.collectAsStateWithLifecycle()
            val (customTreeUri, customLabel) = downloadDirPair
            val hasCustomDir = customTreeUri.isNotBlank()
            val displayDirLabel = if (hasCustomDir) {
                customLabel.ifBlank { customTreeUri }
            } else {
                app.bookDownloadManager.defaultDirectoryLabel
            }
            val downloadedCount = downloadedBooks.size
            val downloadedBytes = downloadedBooks.values.sumOf { it.sizeBytes }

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
                    downloadDirectoryLabel = displayDirLabel,
                    hasCustomDownloadDirectory = hasCustomDir,
                    downloadedBookCount = downloadedCount,
                    downloadedTotalBytes = downloadedBytes,
                    onPickDownloadDirectory = { pickDownloadDirectoryLauncher.launch(null) },
                    onResetDownloadDirectory = {
                        lifecycleScope.launch {
                            app.bookDownloadManager.resetDownloadDirectoryToDefault()
                        }
                    },
                    onDownloadBook = { book ->
                        requestNotificationPermissionIfNeeded()
                        app.bookDownloadManager.downloadBook(book)
                    },
                    onCancelBookDownload = app.bookDownloadManager::cancelDownload,
                    onDeleteLocalDownload = app.bookDownloadManager::deleteLocalDownload,
                    pendingPickedAudiobook = pendingPickedAudiobookState.value,
                    activeUploads = activeUploadsMap.values.toList(),
                    accountQuotas = accountQuotas,
                    foldersByAccountId = foldersByAccountId,
                    onPickLocalAudiobookForUpload = {
                        pickLocalAudiobookLauncher.launch(arrayOf("audio/*", "application/octet-stream"))
                    },
                    onConfirmUploadAudiobook = { picked, account, folder ->
                        pendingPickedAudiobookState.value = null
                        requestNotificationPermissionIfNeeded()
                        app.bookUploadManager.startUpload(
                            picked = picked,
                            account = account,
                            remoteFolder = folder
                        )
                    },
                    onDismissUploadSheet = { pendingPickedAudiobookState.value = null },
                    onCancelUpload = app.bookUploadManager::cancelUpload,
                    onDismissFailedUpload = app.bookUploadManager::dismissFailedUpload,
                    onDeleteBookFromWebDav = { book, alsoDeleteLocal ->
                        val acc = app.latestSettings.findAccount(book.accountId)
                            ?: app.latestSettings.primaryAccount
                        if (acc != null) {
                            app.bookUploadManager.deleteFromWebDav(
                                book = book,
                                account = acc,
                                alsoDeleteLocal = alsoDeleteLocal
                            )
                        }
                    },
                    onPlaybackInitiated = ::requestNotificationPermissionIfNeeded
                )

                val pickErr = pickErrorMessageState.value
                if (pickErr != null) {
                    AlertDialog(
                        onDismissRequest = { pickErrorMessageState.value = null },
                        title = { Text("Can't upload file") },
                        text = { Text(pickErr) },
                        confirmButton = {
                            TextButton(onClick = { pickErrorMessageState.value = null }) {
                                Text("OK")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshNotificationPermissionState()
        app.appUpdater.refreshInstallPermissionState()
        app.bookDownloadManager.rescanLastCatalog()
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
