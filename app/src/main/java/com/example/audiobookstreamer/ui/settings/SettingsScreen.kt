package com.example.audiobookstreamer.ui.settings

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.theme.AppTheme
import com.example.audiobookstreamer.ui.theme.swatchColors
import com.example.audiobookstreamer.ui.theme.tabular

/**
 * Settings screen for WebDAV credentials with inline connection testing,
 * setup guidance, and confirmed disk cache controls.
 */
@Composable
fun SettingsScreen(
    formState: SettingsFormState,
    onBaseUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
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
    modifier: Modifier = Modifier
) {
    var passwordVisible by remember { mutableStateOf(false) }
    var showSetupHelp by rememberSaveable { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }

    val usedLabel = if (formState.currentCacheBytes == 0L) {
        "0 B"
    } else {
        FileSizeFormatter.format(formState.currentCacheBytes)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "WebDAV Connection",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = "Your password is encrypted on this device with Android Keystore.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
            label = { Text("Password or app password") },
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
            Text(
                if (showSetupHelp) "Hide setup tips" else "Need help with Koofr or Nextcloud?"
            )
        }

        if (showSetupHelp) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Koofr: Use https://app.koofr.net/dav/Koofr/ and create an App Password under Preferences → Password → App passwords.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Nextcloud: Copy your WebDAV URL from Files → Settings and generate an App Password in Security → Devices & sessions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onTestConnectionClick,
                enabled = !formState.isTestingConnection && !formState.isSaving,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (formState.isTestingConnection) "Testing..." else "Test Connection")
            }

            Button(
                onClick = onSaveClick,
                enabled = !formState.isSaving && !formState.isTestingConnection,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (formState.isSaving) "Saving..." else "Save Settings")
            }
        }

        val feedback = formState.feedbackMessage
        if (feedback != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!formState.isError) {
                    Icon(
                        imageVector = AppIcons.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (formState.isError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Choose a reading theme for your library and player.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                AppTheme.entries.forEach { themeOption ->
                    val isSelected = formState.appTheme == themeOption
                    val (swatchBg, swatchAccent) = themeOption.swatchColors()
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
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
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onAppThemeSelected(themeOption) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = swatchBg,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(swatchAccent)
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text = themeOption.displayName,
                                    style = MaterialTheme.typography.bodyMedium.copy(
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

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Playback Controls",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Rewind slightly when pausing so resuming starts in context, and customize your quick skip buttons.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 1. Auto-rewind on pause (0s..15s, 1s step)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Rewind on pause",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = PlaybackRewindConfig.formatPauseRewindLabel(formState.pauseRewindSeconds),
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = formState.pauseRewindSeconds.toFloat(),
                    onValueChange = { value ->
                        onPauseRewindChange(PlaybackRewindConfig.snapPauseRewindSec(value))
                    },
                    onValueChangeFinished = onPauseRewindCommitted,
                    valueRange = PlaybackRewindConfig.MIN_PAUSE_REWIND_SEC.toFloat()..PlaybackRewindConfig.MAX_PAUSE_REWIND_SEC.toFloat(),
                    steps = PlaybackRewindConfig.MAX_PAUSE_REWIND_SEC - PlaybackRewindConfig.MIN_PAUSE_REWIND_SEC - 1,
                    modifier = Modifier.fillMaxWidth()
                )

                // 2. Quick rewind (5s..60s, 5s step)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Quick rewind",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = PlaybackRewindConfig.formatSkipLabel(formState.skipBackSeconds),
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = formState.skipBackSeconds.toFloat(),
                    onValueChange = { value ->
                        onSkipBackChange(PlaybackRewindConfig.snapSkipSec(value))
                    },
                    onValueChangeFinished = onSkipBackCommitted,
                    valueRange = PlaybackRewindConfig.MIN_SKIP_SEC.toFloat()..PlaybackRewindConfig.MAX_SKIP_SEC.toFloat(),
                    steps = ((PlaybackRewindConfig.MAX_SKIP_SEC - PlaybackRewindConfig.MIN_SKIP_SEC) / PlaybackRewindConfig.SKIP_STEP_SEC) - 1,
                    modifier = Modifier.fillMaxWidth()
                )

                // 3. Quick forward (5s..60s, 5s step)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Quick forward",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = PlaybackRewindConfig.formatSkipLabel(formState.skipForwardSeconds),
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = formState.skipForwardSeconds.toFloat(),
                    onValueChange = { value ->
                        onSkipForwardChange(PlaybackRewindConfig.snapSkipSec(value))
                    },
                    onValueChangeFinished = onSkipForwardCommitted,
                    valueRange = PlaybackRewindConfig.MIN_SKIP_SEC.toFloat()..PlaybackRewindConfig.MAX_SKIP_SEC.toFloat(),
                    steps = ((PlaybackRewindConfig.MAX_SKIP_SEC - PlaybackRewindConfig.MIN_SKIP_SEC) / PlaybackRewindConfig.SKIP_STEP_SEC) - 1,
                    modifier = Modifier.fillMaxWidth()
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

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Storage Cache",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Stores recently streamed audio in app cache and automatically clears older data to stay within your limit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = "Cache used: $usedLabel of ${formState.maxCacheSizeMb} MB",
                    style = MaterialTheme.typography.bodyMedium.tabular()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Cache limit",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "${formState.maxCacheSizeMb} MB",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Slider(
                    value = formState.maxCacheSizeMb.toFloat(),
                    onValueChange = { value ->
                        onMaxCacheSizeChange(CacheConfig.snapCacheMb(value))
                    },
                    onValueChangeFinished = onMaxCacheSizeCommitted,
                    valueRange = CacheConfig.MIN_CACHE_MB.toFloat()..CacheConfig.MAX_CACHE_MB.toFloat(),
                    steps = 9, // 100..200 in 10 MB steps
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "New limits apply when playback is idle or on your next book.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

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
                            style = MaterialTheme.typography.bodyMedium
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
