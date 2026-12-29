package com.example.audiobookstreamer.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.update.AppUpdateState
import com.example.audiobookstreamer.data.update.ReleaseInfo
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.theme.AppTheme
import com.example.audiobookstreamer.ui.theme.swatchColors
import com.example.audiobookstreamer.ui.theme.tabular
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Focused sub-pages inside the Settings tab so each category stays calm and uncluttered.
 */
enum class SettingsSection(val title: String) {
    WEBDAV("WebDAV Accounts"),
    APPEARANCE("Appearance"),
    PLAYBACK("Playback"),
    STORAGE("Storage & Cache"),
    UPDATES("App Updates")
}

/**
 * Distilled Settings hub with progressive disclosure: 4 clean summary rows leading to
 * focused sub-pages for WebDAV Connection, Appearance, Playback, and Storage & Cache.
 */
@Composable
fun SettingsScreen(
    formState: SettingsFormState,
    activeSection: SettingsSection?,
    onSelectSection: (SettingsSection?) -> Unit,
    onAccountNameChange: (String) -> Unit = {},
    onBaseUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onOpenAddAccount: () -> Unit = {},
    onOpenEditAccount: (WebDavAccount) -> Unit = {},
    onDismissAccountDialog: () -> Unit = {},
    onSetAccountEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onSetPrimaryAccount: (String) -> Unit = {},
    onDeleteAccount: (String) -> Unit = {},
    onTestConnectionClick: () -> Unit,
    onSaveClick: () -> Unit,
    onMaxCacheSizeChange: (Int) -> Unit,
    onMaxCacheSizeCommitted: () -> Unit,
    onWifiPreloadChange: (Boolean) -> Unit,
    onAppThemeSelected: (AppTheme) -> Unit = {},
    onPauseRewindChange: (Int) -> Unit = {},
    onPauseRewindCommitted: () -> Unit = {},
    onSkipBackChange: (Int) -> Unit = {},
    onSkipBackCommitted: () -> Unit = {},
    onSkipForwardChange: (Int) -> Unit = {},
    onSkipForwardCommitted: () -> Unit = {},
    onClearCacheClick: () -> Unit,
    onProgressSyncChange: (Boolean) -> Unit = {},
    onSyncNowClick: () -> Unit = {},
    updateState: AppUpdateState = AppUpdateState.Idle,
    currentAppVersion: String = "1.2.0",
    notificationsEnabled: Boolean = true,
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdateNotice: () -> Unit = {},
    onStartUpdateDownload: (ReleaseInfo) -> Unit = {},
    onInstallUpdate: (String) -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    downloadDirectoryLabel: String = "App storage / Audiobooks (default)",
    hasCustomDownloadDirectory: Boolean = false,
    downloadedBookCount: Int = 0,
    downloadedTotalBytes: Long = 0L,
    onPickDownloadDirectory: () -> Unit = {},
    onResetDownloadDirectory: () -> Unit = {},
    bottomContentPadding: Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = activeSection != null) {
        onSelectSection(null)
    }

    AnimatedContent(
        targetState = activeSection,
        transitionSpec = {
            if (targetState != null) {
                (slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 5 } + fadeIn(tween(180)))
                    .togetherWith(
                        slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -it / 8 } + fadeOut(tween(120))
                    )
            } else {
                (slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 6 } + fadeIn(tween(180)))
                    .togetherWith(
                        slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { it / 5 } + fadeOut(tween(120))
                    )
            }
        },
        label = "settingsSectionTransition",
        modifier = modifier.fillMaxSize()
    ) { section ->
        when (section) {
            null -> SettingsHub(
                formState = formState,
                updateState = updateState,
                currentAppVersion = currentAppVersion,
                notificationsEnabled = notificationsEnabled,
                onOpenNotificationSettings = onOpenNotificationSettings,
                bottomContentPadding = bottomContentPadding,
                onSelectSection = onSelectSection
            )
            SettingsSection.WEBDAV -> WebDavSettingsPage(
                formState = formState,
                bottomContentPadding = bottomContentPadding,
                onAccountNameChange = onAccountNameChange,
                onBaseUrlChange = onBaseUrlChange,
                onUsernameChange = onUsernameChange,
                onPasswordChange = onPasswordChange,
                onOpenAddAccount = onOpenAddAccount,
                onOpenEditAccount = onOpenEditAccount,
                onDismissAccountDialog = onDismissAccountDialog,
                onSetAccountEnabled = onSetAccountEnabled,
                onSetPrimaryAccount = onSetPrimaryAccount,
                onDeleteAccount = onDeleteAccount,
                onTestConnectionClick = onTestConnectionClick,
                onSaveClick = onSaveClick,
                onProgressSyncChange = onProgressSyncChange,
                onSyncNowClick = onSyncNowClick
            )
            SettingsSection.APPEARANCE -> AppearanceSettingsPage(
                selectedTheme = formState.appTheme,
                bottomContentPadding = bottomContentPadding,
                onSelectTheme = onAppThemeSelected
            )
            SettingsSection.PLAYBACK -> PlaybackSettingsPage(
                formState = formState,
                bottomContentPadding = bottomContentPadding,
                onPauseRewindChange = onPauseRewindChange,
                onPauseRewindCommitted = onPauseRewindCommitted,
                onSkipBackChange = onSkipBackChange,
                onSkipBackCommitted = onSkipBackCommitted,
                onSkipForwardChange = onSkipForwardChange,
                onSkipForwardCommitted = onSkipForwardCommitted
            )
            SettingsSection.STORAGE -> StorageSettingsPage(
                formState = formState,
                downloadDirectoryLabel = downloadDirectoryLabel,
                hasCustomDownloadDirectory = hasCustomDownloadDirectory,
                downloadedBookCount = downloadedBookCount,
                downloadedTotalBytes = downloadedTotalBytes,
                onPickDownloadDirectory = onPickDownloadDirectory,
                onResetDownloadDirectory = onResetDownloadDirectory,
                bottomContentPadding = bottomContentPadding,
                onMaxCacheSizeChange = onMaxCacheSizeChange,
                onMaxCacheSizeCommitted = onMaxCacheSizeCommitted,
                onWifiPreloadChange = onWifiPreloadChange,
                onClearCacheClick = onClearCacheClick
            )
            SettingsSection.UPDATES -> UpdatesSettingsPage(
                updateState = updateState,
                currentAppVersion = currentAppVersion,
                bottomContentPadding = bottomContentPadding,
                onCheckForUpdates = onCheckForUpdates,
                onOpenUpdateNotice = onOpenUpdateNotice,
                onStartUpdateDownload = onStartUpdateDownload,
                onInstallUpdate = onInstallUpdate
            )
        }
    }
}

@Composable
private fun SettingsHub(
    formState: SettingsFormState,
    updateState: AppUpdateState,
    currentAppVersion: String,
    notificationsEnabled: Boolean,
    onOpenNotificationSettings: () -> Unit,
    bottomContentPadding: Dp,
    onSelectSection: (SettingsSection) -> Unit
) {
    val activeCount = remember(formState.accounts) {
        formState.accounts.count { it.enabled && it.hasCredentials }
    }
    val hostSummary = remember(formState.accounts, activeCount) {
        when {
            activeCount == 0 -> "Not connected yet"
            activeCount == 1 -> {
                val acc = formState.accounts.first { it.enabled && it.hasCredentials }
                val host = acc.baseUrl.trim().toHttpUrlOrNull()?.host
                if (!host.isNullOrBlank()) "$host · Connected" else "1 account connected"
            }
            else -> "$activeCount accounts connected"
        }
    }
    val hasMissingCreds = activeCount == 0
    val playbackSummary = remember(
        formState.pauseRewindSeconds,
        formState.skipBackSeconds,
        formState.skipForwardSeconds
    ) {
        val pauseText = if (formState.pauseRewindSeconds == 0) {
            "Pause off"
        } else {
            "Pause −${formState.pauseRewindSeconds}s"
        }
        "$pauseText · Rewind ${formState.skipBackSeconds}s · Forward ${formState.skipForwardSeconds}s"
    }
    val usedLabel = if (formState.currentCacheBytes == 0L) {
        "0 B"
    } else {
        FileSizeFormatter.format(formState.currentCacheBytes)
    }
    val storageSummary = "$usedLabel of ${formState.maxCacheSizeMb} MB used"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp, bottom = bottomContentPadding)
    ) {
        SettingsMenuRow(
            icon = AppIcons.Cloud,
            title = SettingsSection.WEBDAV.title,
            summary = hostSummary,
            highlightSummary = hasMissingCreds,
            onClick = { onSelectSection(SettingsSection.WEBDAV) }
        )
        SettingsHubDivider()

        SettingsMenuRow(
            icon = AppIcons.Palette,
            title = SettingsSection.APPEARANCE.title,
            summary = formState.appTheme.displayName,
            trailingSwatch = formState.appTheme,
            onClick = { onSelectSection(SettingsSection.APPEARANCE) }
        )
        SettingsHubDivider()

        SettingsMenuRow(
            icon = AppIcons.Headphones,
            title = SettingsSection.PLAYBACK.title,
            summary = playbackSummary,
            tabularSummary = true,
            onClick = { onSelectSection(SettingsSection.PLAYBACK) }
        )
        SettingsHubDivider()

        SettingsMenuRow(
            icon = AppIcons.Storage,
            title = SettingsSection.STORAGE.title,
            summary = storageSummary,
            tabularSummary = true,
            onClick = { onSelectSection(SettingsSection.STORAGE) }
        )
        SettingsHubDivider()

        val (updatesSummary, highlightUpdate) = when (updateState) {
            is AppUpdateState.Available -> "v${updateState.release.versionName} available" to true
            is AppUpdateState.Downloading -> "Downloading v${updateState.release.versionName}..." to true
            is AppUpdateState.Verifying -> "Verifying update..." to true
            is AppUpdateState.ReadyToInstall -> "v${updateState.release.versionName} ready to install" to true
            is AppUpdateState.Checking -> "Checking for updates..." to false
            is AppUpdateState.UpToDate -> "v$currentAppVersion · Up to date" to false
            is AppUpdateState.Error -> "v$currentAppVersion · Check failed" to false
            AppUpdateState.Idle -> "v$currentAppVersion · GitHub Releases" to false
        }
        SettingsMenuRow(
            icon = AppIcons.SystemUpdate,
            title = SettingsSection.UPDATES.title,
            summary = updatesSummary,
            highlightSummary = highlightUpdate,
            tabularSummary = true,
            onClick = { onSelectSection(SettingsSection.UPDATES) }
        )

        if (!notificationsEnabled) {
            SettingsHubDivider()
            SettingsMenuRow(
                icon = AppIcons.Headphones,
                title = "Playback notifications",
                summary = "Off in Android settings · Tap to enable",
                highlightSummary = true,
                onClick = onOpenNotificationSettings
            )
        }
    }
}

@Composable
private fun SettingsHubDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        modifier = Modifier.padding(start = 68.dp, end = 16.dp)
    )
}

@Composable
private fun SettingsMenuRow(
    icon: ImageVector,
    title: String,
    summary: String,
    highlightSummary: Boolean = false,
    tabularSummary: Boolean = false,
    trailingSwatch: AppTheme? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = summary,
                style = if (tabularSummary) {
                    MaterialTheme.typography.bodySmall.tabular()
                } else {
                    MaterialTheme.typography.bodySmall
                },
                color = if (highlightSummary) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (trailingSwatch != null) {
            ThemeSwatchDot(theme = trailingSwatch, sizeDp = 20)
        }

        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun WebDavSettingsPage(
    formState: SettingsFormState,
    bottomContentPadding: Dp,
    onAccountNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onOpenAddAccount: () -> Unit,
    onOpenEditAccount: (WebDavAccount) -> Unit,
    onDismissAccountDialog: () -> Unit,
    onSetAccountEnabled: (String, Boolean) -> Unit,
    onSetPrimaryAccount: (String) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onTestConnectionClick: () -> Unit,
    onSaveClick: () -> Unit,
    onProgressSyncChange: (Boolean) -> Unit,
    onSyncNowClick: () -> Unit
) {
    var deletingAccount by remember { mutableStateOf<WebDavAccount?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Connect one or more WebDAV accounts (e.g. multiple Koofr 10 GB accounts) into one unified library. Passwords stay encrypted locally with Android Keystore.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (formState.accounts.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "No WebDAV accounts yet",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Add your first Koofr, Nextcloud, or WebDAV account to start streaming.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            formState.accounts.forEach { account ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = if (account.isPrimary) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = account.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (account.isPrimary) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = "Primary · Sync",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${account.username} · ${account.hostLabel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = account.enabled,
                                onCheckedChange = { onSetAccountEnabled(account.id, it) }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onOpenEditAccount(account) },
                                modifier = Modifier.heightIn(min = 36.dp)
                            ) {
                                Text("Edit")
                            }
                            if (!account.isPrimary) {
                                TextButton(
                                    onClick = { onSetPrimaryAccount(account.id) }
                                ) {
                                    Text("Set Primary")
                                }
                            }
                            TextButton(
                                onClick = { deletingAccount = account }
                            ) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = onOpenAddAccount,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (formState.accounts.isEmpty()) "Add WebDAV Account" else "Add Another Account")
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        val primaryName = formState.primaryAccount?.name ?: "Primary account"
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Sync progress via WebDAV",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Syncs progress for all accounts with Windows via $primaryName (.audiobook-streamer/progress-sync.json).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = formState.progressSyncEnabled,
                onCheckedChange = onProgressSyncChange
            )
        }

        OutlinedButton(
            onClick = onSyncNowClick,
            enabled = formState.progressSyncEnabled &&
                !formState.isSyncingProgress &&
                formState.hasAnyActiveAccount,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (formState.isSyncingProgress) "Syncing..." else "Sync Progress Now")
        }

        val syncMsg = formState.syncFeedbackMessage
        if (syncMsg != null) {
            Text(
                text = syncMsg,
                style = MaterialTheme.typography.bodySmall,
                color = if (formState.isSyncError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }
    }

    if (formState.showAccountDialog) {
        AccountEditorDialog(
            formState = formState,
            onAccountNameChange = onAccountNameChange,
            onBaseUrlChange = onBaseUrlChange,
            onUsernameChange = onUsernameChange,
            onPasswordChange = onPasswordChange,
            onTestConnectionClick = onTestConnectionClick,
            onSaveClick = onSaveClick,
            onDismiss = onDismissAccountDialog
        )
    }

    deletingAccount?.let { account ->
        AlertDialog(
            onDismissRequest = { deletingAccount = null },
            title = { Text("Remove account?") },
            text = {
                Text(
                    "Remove \"${account.name}\" (${account.username}) from this device? Your files on WebDAV are never deleted.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteAccount(account.id)
                        deletingAccount = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingAccount = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun AccountEditorDialog(
    formState: SettingsFormState,
    onAccountNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTestConnectionClick: () -> Unit,
    onSaveClick: () -> Unit,
    onDismiss: () -> Unit
) {
    var passwordVisible by remember { mutableStateOf(false) }
    var showSetupHelp by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (formState.editingAccountId == null) "Add WebDAV Account" else "Edit WebDAV Account")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = formState.editingAccountName,
                    onValueChange = onAccountNameChange,
                    label = { Text("Account label") },
                    placeholder = { Text("e.g. Koofr 2") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = formState.baseUrl,
                    onValueChange = onBaseUrlChange,
                    label = { Text("WebDAV URL") },
                    placeholder = { Text("https://app.koofr.net/dav/Koofr/") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = formState.username,
                    onValueChange = onUsernameChange,
                    label = { Text("Username or email") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = formState.password,
                    onValueChange = onPasswordChange,
                    label = { Text("App password") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { passwordVisible = !passwordVisible }) {
                            Text(if (passwordVisible) "Hide" else "Show")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = { showSetupHelp = !showSetupHelp },
                    modifier = Modifier.align(Alignment.Start)
                ) {
                    Text(if (showSetupHelp) "Hide setup tips" else "Koofr / Nextcloud tips")
                }
                if (showSetupHelp) {
                    Text(
                        text = "Koofr: https://app.koofr.net/dav/Koofr/ with an App Password from Preferences → Password → App passwords.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onTestConnectionClick,
                    enabled = !formState.isTestingConnection && !formState.isSaving,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (formState.isTestingConnection) "Testing..." else "Test Connection")
                }
                val feedback = formState.feedbackMessage
                if (feedback != null) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (formState.isError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSaveClick,
                enabled = !formState.isSaving && !formState.isTestingConnection
            ) {
                Text(if (formState.isSaving) "Saving..." else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun AppearanceSettingsPage(
    selectedTheme: AppTheme,
    bottomContentPadding: Dp,
    onSelectTheme: (AppTheme) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Choose a reading theme for your library and player.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        AppTheme.entries.forEach { themeOption ->
            val isSelected = selectedTheme == themeOption
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 0.75.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelectTheme(themeOption) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ThemeSwatchDot(theme = themeOption, sizeDp = 30)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = themeOption.displayName,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = themeOption.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = AppIcons.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackSettingsPage(
    formState: SettingsFormState,
    bottomContentPadding: Dp,
    onPauseRewindChange: (Int) -> Unit,
    onPauseRewindCommitted: () -> Unit,
    onSkipBackChange: (Int) -> Unit,
    onSkipBackCommitted: () -> Unit,
    onSkipForwardChange: (Int) -> Unit,
    onSkipForwardCommitted: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = "Rewind slightly when pausing or resuming a stopped session, and customize your quick skip buttons.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        IntervalStepperSetting(
            label = "Rewind on pause",
            subtitle = "0s (Off) to ${PlaybackRewindConfig.MAX_PAUSE_REWIND_SEC}s",
            value = formState.pauseRewindSeconds,
            minValue = PlaybackRewindConfig.MIN_PAUSE_REWIND_SEC,
            maxValue = PlaybackRewindConfig.MAX_PAUSE_REWIND_SEC,
            step = 1,
            presets = listOf(0, 2, 3, 5, 10),
            formatValue = PlaybackRewindConfig::formatPauseRewindLabel,
            onValueSelected = { sec ->
                onPauseRewindChange(sec)
                onPauseRewindCommitted()
            }
        )

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )

        IntervalStepperSetting(
            label = "Quick rewind",
            subtitle = "${PlaybackRewindConfig.MIN_SKIP_SEC}s to ${PlaybackRewindConfig.MAX_SKIP_SEC}s",
            value = formState.skipBackSeconds,
            minValue = PlaybackRewindConfig.MIN_SKIP_SEC,
            maxValue = PlaybackRewindConfig.MAX_SKIP_SEC,
            step = PlaybackRewindConfig.SKIP_STEP_SEC,
            presets = listOf(10, 15, 30, 45, 60),
            formatValue = PlaybackRewindConfig::formatSkipLabel,
            onValueSelected = { sec ->
                onSkipBackChange(sec)
                onSkipBackCommitted()
            }
        )

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )

        IntervalStepperSetting(
            label = "Quick forward",
            subtitle = "${PlaybackRewindConfig.MIN_SKIP_SEC}s to ${PlaybackRewindConfig.MAX_SKIP_SEC}s",
            value = formState.skipForwardSeconds,
            minValue = PlaybackRewindConfig.MIN_SKIP_SEC,
            maxValue = PlaybackRewindConfig.MAX_SKIP_SEC,
            step = PlaybackRewindConfig.SKIP_STEP_SEC,
            presets = listOf(10, 15, 30, 45, 60),
            formatValue = PlaybackRewindConfig::formatSkipLabel,
            onValueSelected = { sec ->
                onSkipForwardChange(sec)
                onSkipForwardCommitted()
            }
        )

        val playbackMsg = formState.playbackFeedbackMessage
        if (playbackMsg != null) {
            Text(
                text = playbackMsg,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun IntervalStepperSetting(
    label: String,
    subtitle: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    step: Int,
    presets: List<Int>,
    formatValue: (Int) -> String,
    onValueSelected: (Int) -> Unit
) {
    val canDecrease = value > minValue
    val canIncrease = value < maxValue

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Open borderless stepper: −  15s  +
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canDecrease) {
                            onValueSelected((value - step).coerceAtLeast(minValue))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "−",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (canDecrease) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
                        }
                    )
                }

                Text(
                    text = formatValue(value),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold
                    ).tabular(),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canIncrease) {
                            onValueSelected((value + step).coerceAtMost(maxValue))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "+",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (canIncrease) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
                        }
                    )
                }
            }
        }

        // Open preset row with editorial underline indicator for the active value
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            presets.forEach { preset ->
                val isSelected = value == preset
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onValueSelected(preset) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = formatValue(preset),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        ).tabular(),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .width(24.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.Transparent
                                }
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageSettingsPage(
    formState: SettingsFormState,
    downloadDirectoryLabel: String,
    hasCustomDownloadDirectory: Boolean,
    downloadedBookCount: Int,
    downloadedTotalBytes: Long,
    onPickDownloadDirectory: () -> Unit,
    onResetDownloadDirectory: () -> Unit,
    bottomContentPadding: Dp,
    onMaxCacheSizeChange: (Int) -> Unit,
    onMaxCacheSizeCommitted: () -> Unit,
    onWifiPreloadChange: (Boolean) -> Unit,
    onClearCacheClick: () -> Unit
) {
    var showClearCacheDialog by remember { mutableStateOf(false) }
    val usedLabel = if (formState.currentCacheBytes == 0L) {
        "0 B"
    } else {
        FileSizeFormatter.format(formState.currentCacheBytes)
    }
    val downloadedSummary = when (downloadedBookCount) {
        0 -> "No downloaded audiobooks yet"
        1 -> "1 audiobook · ${FileSizeFormatter.format(downloadedTotalBytes)}"
        else -> "$downloadedBookCount audiobooks · ${FileSizeFormatter.format(downloadedTotalBytes)}"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Offline downloads",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Downloaded audiobooks play directly from your device offline. Original files on your WebDAV server are never modified or deleted.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Download directory",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = downloadDirectoryLabel,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Medium
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = downloadedSummary,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onPickDownloadDirectory,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Change folder")
                }
                if (hasCustomDownloadDirectory) {
                    TextButton(onClick = onResetDownloadDirectory) {
                        Text("Reset default")
                    }
                }
            }
        }

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )

        Text(
            text = "Streaming cache",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "Recently streamed audio is cached locally and automatically trimmed to stay within your limit.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Cache used",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "$usedLabel / ${formState.maxCacheSizeMb} MB",
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        SliderSettingBlock(
            label = "Cache limit",
            valueLabel = "${formState.maxCacheSizeMb} MB",
            helper = "New limits apply when playback is idle or on your next book.",
            value = formState.maxCacheSizeMb.toFloat(),
            valueRange = CacheConfig.MIN_CACHE_MB.toFloat()..CacheConfig.MAX_CACHE_MB.toFloat(),
            steps = 9,
            onValueChange = { onMaxCacheSizeChange(CacheConfig.snapCacheMb(it)) },
            onValueChangeFinished = onMaxCacheSizeCommitted
        )

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Preload on Wi-Fi",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Quietly caches your latest book's header and resume point on Wi-Fi for faster starts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = formState.wifiPreloadEnabled,
                onCheckedChange = onWifiPreloadChange
            )
        }

        OutlinedButton(
            onClick = { showClearCacheDialog = true },
            enabled = !formState.isClearingCache,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (formState.isClearingCache) "Clearing cache..." else "Clear Cache")
        }

        val cacheMsg = formState.cacheFeedbackMessage
        if (cacheMsg != null) {
            Text(
                text = cacheMsg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }

    if (showClearCacheDialog) {
        val consequenceText = if (formState.currentCacheBytes > 0L) {
            "This deletes $usedLabel of cached audio and stops active playback. Books will stream from your server again."
        } else {
            "This stops active playback and resets the local audio cache."
        }
        AlertDialog(
            onDismissRequest = { showClearCacheDialog = false },
            title = { Text("Clear cached audio?") },
            text = { Text(consequenceText) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearCacheDialog = false
                        onClearCacheClick()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Clear Cache")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SliderSettingBlock(
    label: String,
    valueLabel: String,
    helper: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = helper,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun UpdatesSettingsPage(
    updateState: AppUpdateState,
    currentAppVersion: String,
    bottomContentPadding: Dp,
    onCheckForUpdates: () -> Unit,
    onOpenUpdateNotice: () -> Unit,
    onStartUpdateDownload: (ReleaseInfo) -> Unit,
    onInstallUpdate: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .padding(bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Installed version",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Audiobook Streamer v$currentAppVersion",
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Medium
                ).tabular(),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Checks official GitHub Releases and downloads verified APK updates directly inside the app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )

        when (updateState) {
            is AppUpdateState.Checking -> {
                Text(
                    text = "Checking GitHub Releases...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            is AppUpdateState.UpToDate -> {
                Text(
                    text = "You're on the latest version (v$currentAppVersion).",
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            is AppUpdateState.Available -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Version v${updateState.release.versionName} is available (${FileSizeFormatter.format(updateState.release.assetSizeBytes)}).",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Medium
                        ).tabular(),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (updateState.release.notes.isNotBlank()) {
                        Text(
                            text = updateState.release.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onStartUpdateDownload(updateState.release) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Download & update")
                        }
                        OutlinedButton(onClick = onOpenUpdateNotice) {
                            Text("Details")
                        }
                    }
                }
            }
            is AppUpdateState.Downloading -> {
                val percent = (updateState.progressFraction * 100f).toInt().coerceIn(0, 100)
                Text(
                    text = "Downloading v${updateState.release.versionName} ($percent%)...",
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            is AppUpdateState.Verifying -> {
                Text(
                    text = "Verifying SHA-256 checksum for v${updateState.release.versionName}...",
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            is AppUpdateState.ReadyToInstall -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "v${updateState.release.versionName} is downloaded and verified.",
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Button(
                        onClick = { onInstallUpdate(updateState.installerPath) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (updateState.needsInstallPermission) "Allow & install" else "Install now")
                    }
                }
            }
            is AppUpdateState.Error -> {
                Text(
                    text = updateState.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            AppUpdateState.Idle -> {
                Text(
                    text = "Automatic checks run on launch every 12 hours.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        OutlinedButton(
            onClick = onCheckForUpdates,
            enabled = updateState !is AppUpdateState.Checking &&
                updateState !is AppUpdateState.Downloading &&
                updateState !is AppUpdateState.Verifying,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (updateState is AppUpdateState.Checking) "Checking..." else "Check for updates")
        }
    }
}

@Composable
private fun ThemeSwatchDot(
    theme: AppTheme,
    sizeDp: Int
) {
    val (swatchBg, swatchAccent) = theme.swatchColors()
    Surface(
        shape = CircleShape,
        color = swatchBg,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        modifier = Modifier.size(sizeDp.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size((sizeDp * 0.42f).dp)
                    .clip(CircleShape)
                    .background(swatchAccent)
            )
        }
    }
}
