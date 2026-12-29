package com.example.audiobookstreamer.desktop.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.update.AppUpdateState
import com.example.audiobookstreamer.data.update.ReleaseInfo
import com.example.audiobookstreamer.desktop.ui.common.DesktopThinSlider
import com.example.audiobookstreamer.desktop.ui.common.desktopScrollbarStyle
import com.example.audiobookstreamer.desktop.ui.common.handPointer
import com.example.audiobookstreamer.desktop.ui.theme.desktopSwatchColors
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.theme.AppTheme

@Composable
fun DesktopSettingsScreen(
    settings: WebDavSettings,
    cacheUsedBytes: Long,
    syncStatusText: String,
    isTestingConnection: Boolean,
    testConnectionMessage: String?,
    testConnectionSucceeded: Boolean?,
    onUpsertAccount: (WebDavAccount) -> Unit,
    onDeleteAccount: (accountId: String) -> Unit,
    onSetPrimaryAccount: (accountId: String) -> Unit,
    onSetAccountEnabled: (accountId: String, enabled: Boolean) -> Unit,
    onTestConnection: (baseUrl: String, username: String, password: String) -> Unit,
    onClearTestConnectionState: () -> Unit,
    onMaxCacheMbChange: (Int) -> Unit,
    onClearCache: () -> Unit,
    onPauseRewindChange: (Int) -> Unit,
    onSkipBackChange: (Int) -> Unit,
    onSkipForwardChange: (Int) -> Unit,
    onThemeChange: (AppTheme) -> Unit,
    onProgressSyncChange: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    updateState: AppUpdateState = AppUpdateState.Idle,
    currentAppVersion: String = "1.2.0",
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdateNotice: () -> Unit = {},
    onStartUpdateDownload: (ReleaseInfo) -> Unit = {},
    onInstallUpdateAndExit: (String) -> Unit = {},
    downloadDirectoryPath: String = "",
    hasCustomDownloadDirectory: Boolean = false,
    downloadedBookCount: Int = 0,
    downloadedTotalBytes: Long = 0L,
    onChooseDownloadDirectory: () -> Unit = {},
    onOpenDownloadDirectory: () -> Unit = {},
    onResetDownloadDirectory: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var cacheSliderMb by remember(settings.maxCacheSizeMb) { mutableFloatStateOf(settings.maxCacheSizeMb.toFloat()) }
    var confirmClearCache by remember { mutableStateOf(false) }

    var showAccountDialog by remember { mutableStateOf(false) }
    var editingAccountId by remember { mutableStateOf<String?>(null) }
    var editingLabel by remember { mutableStateOf("") }
    var editingUrl by remember { mutableStateOf(WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL) }
    var editingUsername by remember { mutableStateOf("") }
    var editingPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var dialogValidationError by remember { mutableStateOf<String?>(null) }
    var deletingAccount by remember { mutableStateOf<WebDavAccount?>(null) }

    val accounts = settings.effectiveAccounts
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 32.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 820.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            // 1. WebDAV Accounts (Joint Account support)
            SettingsSectionCard(
                title = "WebDAV Accounts",
                subtitle = "Combine multiple WebDAV accounts (e.g. multiple Koofr 10 GB accounts) into one unified library. Passwords stay encrypted via Windows DPAPI."
            ) {
                if (accounts.isEmpty()) {
                    Text(
                        text = "No WebDAV accounts added yet. Click \"Add Account\" to connect your first Koofr, Nextcloud, or WebDAV server.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        accounts.forEach { account ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (account.isPrimary) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = account.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (account.isPrimary) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.primaryContainer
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
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (!account.isPrimary) {
                                        TextButton(onClick = { onSetPrimaryAccount(account.id) }) {
                                            Text("Set Primary")
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            editingAccountId = account.id
                                            editingLabel = account.name
                                            editingUrl = account.baseUrl
                                            editingUsername = account.username
                                            editingPassword = account.password
                                            showPassword = false
                                            dialogValidationError = null
                                            onClearTestConnectionState()
                                            showAccountDialog = true
                                        },
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Edit")
                                    }
                                    TextButton(onClick = { deletingAccount = account }) {
                                        Text("Remove", color = MaterialTheme.colorScheme.error)
                                    }
                                    Switch(
                                        checked = account.enabled,
                                        onCheckedChange = { onSetAccountEnabled(account.id, it) }
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            editingAccountId = null
                            editingLabel = WebDavAccount.defaultLabelFor(
                                WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL,
                                accounts.size
                            )
                            editingUrl = WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL
                            editingUsername = ""
                            editingPassword = ""
                            showPassword = false
                            dialogValidationError = null
                            onClearTestConnectionState()
                            showAccountDialog = true
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (accounts.isEmpty()) "Add Account" else "+ Add Another Account")
                    }
                }
            }

            // 2. Appearance (Exact Android named themes)
            SettingsSectionCard(title = "Appearance", subtitle = "Matches your Android app's warm editorial themes") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AppTheme.entries.forEach { theme ->
                        val selected = settings.appTheme == theme
                        val (bgColor, accentColor) = theme.desktopSwatchColors()
                        val themeInteraction = remember { MutableInteractionSource() }
                        val themeHovered by themeInteraction.collectIsHoveredAsState()
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = when {
                                selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                themeHovered -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.75f)
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = when {
                                    selected -> MaterialTheme.colorScheme.primary
                                    themeHovered -> MaterialTheme.colorScheme.outline
                                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .hoverable(themeInteraction)
                                .handPointer()
                                .clickable { onThemeChange(theme) }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(bgColor),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(accentColor)
                                    )
                                }
                                Column {
                                    Text(theme.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        theme.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Playback Controls
            SettingsSectionCard(title = "Playback & Rewind", subtitle = "Skip intervals and automatic rewind on pause/resume") {
                StepperRow(
                    title = "Auto-rewind on pause & resume",
                    valueLabel = PlaybackRewindConfig.formatPauseRewindLabel(settings.pauseRewindSeconds),
                    onDecrement = { onPauseRewindChange(settings.pauseRewindSeconds - 1) },
                    onIncrement = { onPauseRewindChange(settings.pauseRewindSeconds + 1) },
                    canDecrement = settings.pauseRewindSeconds > PlaybackRewindConfig.MIN_PAUSE_REWIND_SEC,
                    canIncrement = settings.pauseRewindSeconds < PlaybackRewindConfig.MAX_PAUSE_REWIND_SEC
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                StepperRow(
                    title = "Skip backward interval",
                    valueLabel = PlaybackRewindConfig.formatSkipLabel(settings.skipBackSeconds),
                    onDecrement = { onSkipBackChange(settings.skipBackSeconds - PlaybackRewindConfig.SKIP_STEP_SEC) },
                    onIncrement = { onSkipBackChange(settings.skipBackSeconds + PlaybackRewindConfig.SKIP_STEP_SEC) },
                    canDecrement = settings.skipBackSeconds > PlaybackRewindConfig.MIN_SKIP_SEC,
                    canIncrement = settings.skipBackSeconds < PlaybackRewindConfig.MAX_SKIP_SEC
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                StepperRow(
                    title = "Skip forward interval",
                    valueLabel = PlaybackRewindConfig.formatSkipLabel(settings.skipForwardSeconds),
                    onDecrement = { onSkipForwardChange(settings.skipForwardSeconds - PlaybackRewindConfig.SKIP_STEP_SEC) },
                    onIncrement = { onSkipForwardChange(settings.skipForwardSeconds + PlaybackRewindConfig.SKIP_STEP_SEC) },
                    canDecrement = settings.skipForwardSeconds > PlaybackRewindConfig.MIN_SKIP_SEC,
                    canIncrement = settings.skipForwardSeconds < PlaybackRewindConfig.MAX_SKIP_SEC
                )
            }

            // 4. WebDAV Cross-Device Progress Sync
            SettingsSectionCard(
                title = "Cross-Device Progress Sync",
                subtitle = "Syncs playback position and speed between Android & Windows via .audiobook-streamer/progress-sync.json on your WebDAV server"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Sync progress via WebDAV", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = syncStatusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onSyncNow,
                            enabled = settings.progressSyncEnabled && settings.hasCredentials,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Sync Now")
                        }
                        Switch(
                            checked = settings.progressSyncEnabled,
                            onCheckedChange = onProgressSyncChange
                        )
                    }
                }
            }

            // 5. Offline Downloads Directory
            SettingsSectionCard(
                title = "Offline Downloads",
                subtitle = "Downloaded audiobooks play directly from your PC offline. Original files on WebDAV are never modified or deleted."
            ) {
                val downloadedSummary = when (downloadedBookCount) {
                    0 -> "No downloaded audiobooks yet"
                    1 -> "1 audiobook · ${FileSizeFormatter.format(downloadedTotalBytes)}"
                    else -> "$downloadedBookCount audiobooks · ${FileSizeFormatter.format(downloadedTotalBytes)}"
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = downloadDirectoryPath.ifBlank { "Default Music folder" },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = downloadedSummary,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onChooseDownloadDirectory,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Change Folder...")
                    }
                    OutlinedButton(
                        onClick = onOpenDownloadDirectory,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Open Folder")
                    }
                    if (hasCustomDownloadDirectory) {
                        TextButton(onClick = onResetDownloadDirectory) {
                            Text("Reset to Default")
                        }
                    }
                }
            }

            // 6. Bounded Disk Cache
            SettingsSectionCard(
                title = "Bounded Audio Cache",
                subtitle = "Strict LRU disk cache (100–200 MB) in %LOCALAPPDATA%\\AudiobookStreamer\\cache\\audio"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Current usage: ${FileSizeFormatter.format(cacheUsedBytes)} / ${CacheConfig.snapCacheMb(cacheSliderMb)} MB",
                        style = MaterialTheme.typography.bodyMedium.tabular()
                    )
                    OutlinedButton(
                        onClick = { confirmClearCache = true },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Clear Cache")
                    }
                }
                DesktopThinSlider(
                    value = cacheSliderMb,
                    onValueChange = { cacheSliderMb = it },
                    onValueChangeFinished = { onMaxCacheMbChange(CacheConfig.snapCacheMb(cacheSliderMb)) },
                    valueRange = CacheConfig.MIN_CACHE_MB.toFloat()..CacheConfig.MAX_CACHE_MB.toFloat(),
                    steps = ((CacheConfig.MAX_CACHE_MB - CacheConfig.MIN_CACHE_MB) / CacheConfig.CACHE_STEP_MB) - 1,
                    modifier = Modifier.fillMaxWidth().height(26.dp)
                )
            }

            // 6. App Updates
            SettingsSectionCard(
                title = "App Updates",
                subtitle = "Check official GitHub Releases and download verified Windows MSI updates directly in-app."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Installed: v$currentAppVersion",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.Medium
                            ).tabular()
                        )
                        val statusLine = when (updateState) {
                            is AppUpdateState.Checking -> "Checking GitHub Releases..."
                            is AppUpdateState.UpToDate -> "You're on the latest version."
                            is AppUpdateState.Available -> "Version v${updateState.release.versionName} is available (${FileSizeFormatter.format(updateState.release.assetSizeBytes)})."
                            is AppUpdateState.Downloading -> {
                                val pct = (updateState.progressFraction * 100f).toInt().coerceIn(0, 100)
                                "Downloading v${updateState.release.versionName} ($pct%)..."
                            }
                            is AppUpdateState.Verifying -> "Verifying SHA-256 checksum..."
                            is AppUpdateState.ReadyToInstall -> "v${updateState.release.versionName} is verified and ready to install."
                            is AppUpdateState.Error -> updateState.message
                            AppUpdateState.Idle -> "Checks automatically on launch every 12 hours."
                        }
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = when (updateState) {
                                is AppUpdateState.Error -> MaterialTheme.colorScheme.error
                                is AppUpdateState.Available,
                                is AppUpdateState.ReadyToInstall -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (updateState) {
                            is AppUpdateState.Available -> {
                                Button(
                                    onClick = { onStartUpdateDownload(updateState.release) },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Download & Update")
                                }
                                OutlinedButton(
                                    onClick = onOpenUpdateNotice,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Details")
                                }
                            }
                            is AppUpdateState.ReadyToInstall -> {
                                Button(
                                    onClick = { onInstallUpdateAndExit(updateState.installerPath) },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Install & Restart")
                                }
                            }
                            else -> Unit
                        }
                        OutlinedButton(
                            onClick = onCheckForUpdates,
                            enabled = updateState !is AppUpdateState.Checking &&
                                updateState !is AppUpdateState.Downloading &&
                                updateState !is AppUpdateState.Verifying,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (updateState is AppUpdateState.Checking) "Checking..." else "Check for Updates")
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            style = desktopScrollbarStyle(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(end = 4.dp, top = 12.dp, bottom = 12.dp)
        )
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("Clear audio cache?") },
            text = {
                Text("This frees ${FileSizeFormatter.format(cacheUsedBytes)} of cached audio blocks. Your listening progress, collections, chapters, and covers are kept.")
            },
            confirmButton = {
                Button(onClick = {
                    confirmClearCache = false
                    onClearCache()
                }) { Text("Clear Cache") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) { Text("Cancel") }
            }
        )
    }

    if (showAccountDialog) {
        AlertDialog(
            onDismissRequest = { showAccountDialog = false },
            title = { Text(if (editingAccountId == null) "Add WebDAV Account" else "Edit WebDAV Account") },
            text = {
                Column(
                    modifier = Modifier.widthIn(min = 420.dp, max = 500.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = editingLabel,
                        onValueChange = { editingLabel = it; dialogValidationError = null },
                        label = { Text("Account label") },
                        placeholder = { Text("e.g. Koofr 2") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editingUrl,
                        onValueChange = { editingUrl = it; dialogValidationError = null },
                        label = { Text("WebDAV URL") },
                        placeholder = { Text(WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editingUsername,
                        onValueChange = { editingUsername = it; dialogValidationError = null },
                        label = { Text("Username / Email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editingPassword,
                        onValueChange = { editingPassword = it; dialogValidationError = null },
                        label = { Text("App Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showPassword = !showPassword }) {
                                Text(if (showPassword) "Hide" else "Show", style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            dialogValidationError = null
                            onTestConnection(editingUrl, editingUsername, editingPassword)
                        },
                        enabled = !isTestingConnection && editingUrl.isNotBlank() && editingUsername.isNotBlank() && editingPassword.isNotBlank(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (isTestingConnection) "Testing..." else "Test Connection")
                    }
                    val err = dialogValidationError
                    if (err != null) {
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    } else if (testConnectionMessage != null) {
                        Text(
                            text = testConnectionMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (testConnectionSucceeded == true) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmedUrl = editingUrl.trim()
                        val trimmedUser = editingUsername.trim()
                        when {
                            !trimmedUrl.startsWith("https://", ignoreCase = true) &&
                                !trimmedUrl.startsWith("http://", ignoreCase = true) -> {
                                dialogValidationError = "WebDAV URL must start with https:// or http://."
                            }
                            trimmedUser.isBlank() || editingPassword.isBlank() -> {
                                dialogValidationError = "Enter both username and password."
                            }
                            else -> {
                                val candidateKey = WebDavAccount.normalizeIdentityKey(trimmedUrl, trimmedUser)
                                val dup = accounts.firstOrNull {
                                    it.id != editingAccountId &&
                                        WebDavAccount.normalizeIdentityKey(it.baseUrl, it.username) == candidateKey
                                }
                                if (dup != null) {
                                    dialogValidationError = "This account is already added as \"${dup.name}\"."
                                } else {
                                    val existing = accounts.firstOrNull { it.id == editingAccountId }
                                    val resolvedId = existing?.id ?: if (accounts.isEmpty()) {
                                        WebDavAccount.PRIMARY_ID
                                    } else {
                                        WebDavAccount.deterministicId(trimmedUrl, trimmedUser)
                                    }
                                    val resolvedLabel = editingLabel.trim().ifEmpty {
                                        WebDavAccount.defaultLabelFor(trimmedUrl, accounts.size)
                                    }
                                    onUpsertAccount(
                                        WebDavAccount(
                                            id = resolvedId,
                                            name = resolvedLabel,
                                            baseUrl = trimmedUrl,
                                            username = trimmedUser,
                                            password = editingPassword,
                                            enabled = existing?.enabled ?: true,
                                            isPrimary = existing?.isPrimary ?: accounts.isEmpty()
                                        )
                                    )
                                    showAccountDialog = false
                                }
                            }
                        }
                    }
                ) {
                    Text("Save Account")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAccountDialog = false }) { Text("Cancel") }
            }
        )
    }

    val delAcc = deletingAccount
    if (delAcc != null) {
        AlertDialog(
            onDismissRequest = { deletingAccount = null },
            title = { Text("Remove account?") },
            text = {
                Text(
                    "Remove \"${delAcc.name}\" (${delAcc.username}) from this PC? Your files on WebDAV are never deleted.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = {
                    onDeleteAccount(delAcc.id)
                    deletingAccount = null
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { deletingAccount = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
private fun StepperRow(
    title: String,
    valueLabel: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    canDecrement: Boolean,
    canIncrement: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onDecrement,
                enabled = canDecrement,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(width = 40.dp, height = 34.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
            ) { Text("-") }
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.titleSmall.tabular().copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(44.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            OutlinedButton(
                onClick = onIncrement,
                enabled = canIncrement,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(width = 40.dp, height = 34.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
            ) { Text("+") }
        }
    }
}
