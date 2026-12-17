package com.example.audiobookstreamer.desktop.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import com.example.audiobookstreamer.data.model.WebDavSettings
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
    onSaveWebDav: (baseUrl: String, username: String, password: String) -> Unit,
    onTestConnection: (baseUrl: String, username: String, password: String) -> Unit,
    onMaxCacheMbChange: (Int) -> Unit,
    onClearCache: () -> Unit,
    onPauseRewindChange: (Int) -> Unit,
    onSkipBackChange: (Int) -> Unit,
    onSkipForwardChange: (Int) -> Unit,
    onThemeChange: (AppTheme) -> Unit,
    onProgressSyncChange: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var username by remember(settings.username) { mutableStateOf(settings.username) }
    var password by remember(settings.password) { mutableStateOf(settings.password) }
    var showPassword by remember { mutableStateOf(false) }
    var savedBanner by remember { mutableStateOf(false) }
    var cacheSliderMb by remember(settings.maxCacheSizeMb) { mutableFloatStateOf(settings.maxCacheSizeMb.toFloat()) }
    var confirmClearCache by remember { mutableStateOf(false) }

    LaunchedEffect(baseUrl, username, password) {
        savedBanner = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        Column(
            modifier = Modifier.widthIn(max = 760.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. WebDAV Account
            SettingsSectionCard(title = "WebDAV Server", subtitle = "Koofr, Nextcloud, or any standard WebDAV server (password encrypted via Windows DPAPI)") {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("WebDAV URL") },
                    placeholder = { Text(WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username / Email") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("App Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showPassword = !showPassword }) {
                                Text(if (showPassword) "Hide" else "Show", style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            onSaveWebDav(baseUrl, username, password)
                            savedBanner = true
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Save Settings")
                    }
                    OutlinedButton(
                        onClick = { onTestConnection(baseUrl, username, password) },
                        enabled = !isTestingConnection,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (isTestingConnection) "Testing..." else "Test Connection")
                    }
                    if (savedBanner) {
                        Text("Saved", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
                if (testConnectionMessage != null) {
                    Text(
                        text = testConnectionMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (testConnectionSucceeded == true) MaterialTheme.colorScheme.tertiary
                        else MaterialTheme.colorScheme.error
                    )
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
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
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

            // 5. Bounded Disk Cache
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
                Slider(
                    value = cacheSliderMb,
                    onValueChange = { cacheSliderMb = it },
                    onValueChangeFinished = { onMaxCacheMbChange(CacheConfig.snapCacheMb(cacheSliderMb)) },
                    valueRange = CacheConfig.MIN_CACHE_MB.toFloat()..CacheConfig.MAX_CACHE_MB.toFloat(),
                    steps = ((CacheConfig.MAX_CACHE_MB - CacheConfig.MIN_CACHE_MB) / CacheConfig.CACHE_STEP_MB) - 1
                )
            }
        }
        Spacer(Modifier.height(20.dp))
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
