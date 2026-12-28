package com.example.audiobookstreamer.desktop.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.update.AppUpdateState
import com.example.audiobookstreamer.data.update.ReleaseInfo
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.ui.common.FileSizeFormatter

@Composable
fun DesktopUpdateDialog(
    updateState: AppUpdateState,
    currentVersionName: String,
    onStartDownload: (ReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallAndExit: (String) -> Unit,
    onSkipVersion: (ReleaseInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val shouldShow = when (updateState) {
        is AppUpdateState.Available -> updateState.showNotice
        is AppUpdateState.Downloading,
        is AppUpdateState.Verifying,
        is AppUpdateState.ReadyToInstall -> true
        is AppUpdateState.Error -> updateState.release != null
        else -> false
    }
    if (!shouldShow) return

    val canDismiss = updateState !is AppUpdateState.Downloading && updateState !is AppUpdateState.Verifying

    AlertDialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        title = {
            val titleText = when (updateState) {
                is AppUpdateState.Available -> "Update available"
                is AppUpdateState.Downloading -> "Downloading update"
                is AppUpdateState.Verifying -> "Verifying download"
                is AppUpdateState.ReadyToInstall -> "Ready to install"
                is AppUpdateState.Error -> "Update failed"
                else -> "App Update"
            }
            Text(titleText, style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(
                modifier = Modifier
                    .widthIn(min = 380.dp, max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (updateState) {
                    is AppUpdateState.Available -> {
                        VersionTransitionRow(
                            currentVersion = currentVersionName,
                            targetVersion = updateState.release.versionName,
                            sizeBytes = updateState.release.assetSizeBytes
                        )
                        if (updateState.release.notes.isNotBlank()) {
                            Text(
                                text = updateState.release.notes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is AppUpdateState.Downloading -> {
                        val percent = (updateState.progressFraction * 100f).toInt().coerceIn(0, 100)
                        VersionTransitionRow(
                            currentVersion = currentVersionName,
                            targetVersion = updateState.release.versionName,
                            sizeBytes = updateState.totalBytes
                        )
                        if (updateState.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { updateState.progressFraction },
                                modifier = Modifier.fillMaxWidth().height(6.dp)
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(6.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (updateState.totalBytes > 0L) {
                                    "${FileSizeFormatter.format(updateState.downloadedBytes)} / ${FileSizeFormatter.format(updateState.totalBytes)}"
                                } else {
                                    FileSizeFormatter.format(updateState.downloadedBytes)
                                },
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (updateState.totalBytes > 0L) {
                                Text(
                                    text = "$percent%",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ).tabular(),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    is AppUpdateState.Verifying -> {
                        VersionTransitionRow(
                            currentVersion = currentVersionName,
                            targetVersion = updateState.release.versionName,
                            sizeBytes = updateState.release.assetSizeBytes
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp))
                        Text(
                            text = "Checking SHA-256 integrity before launching installer...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is AppUpdateState.ReadyToInstall -> {
                        VersionTransitionRow(
                            currentVersion = currentVersionName,
                            targetVersion = updateState.release.versionName,
                            sizeBytes = updateState.release.assetSizeBytes
                        )
                        Text(
                            text = "Installer verified. Audiobook Streamer will close and start the Windows installer to upgrade in place while keeping your accounts, progress, and cache.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is AppUpdateState.Error -> {
                        Text(
                            text = updateState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (updateState) {
                is AppUpdateState.Available -> {
                    Button(onClick = { onStartDownload(updateState.release) }) {
                        Text("Download & Update")
                    }
                }
                is AppUpdateState.Downloading -> {
                    OutlinedButton(onClick = onCancelDownload) {
                        Text("Cancel")
                    }
                }
                is AppUpdateState.ReadyToInstall -> {
                    Button(onClick = { onInstallAndExit(updateState.installerPath) }) {
                        Text("Install & Restart")
                    }
                }
                is AppUpdateState.Error -> {
                    val failedRelease = updateState.release
                    if (failedRelease != null) {
                        Button(onClick = { onStartDownload(failedRelease) }) {
                            Text("Retry")
                        }
                    } else {
                        Button(onClick = onDismiss) {
                            Text("Close")
                        }
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            when (updateState) {
                is AppUpdateState.Available -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onSkipVersion(updateState.release) }) {
                            Text("Skip version")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Later")
                        }
                    }
                }
                is AppUpdateState.ReadyToInstall,
                is AppUpdateState.Error -> {
                    TextButton(onClick = onDismiss) {
                        Text("Later")
                    }
                }
                else -> Unit
            }
        }
    )
}

@Composable
private fun VersionTransitionRow(
    currentVersion: String,
    targetVersion: String,
    sizeBytes: Long
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Text(
                text = "v$currentVersion → v$targetVersion",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold
                ).tabular(),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
        if (sizeBytes > 0L) {
            Text(
                text = FileSizeFormatter.format(sizeBytes),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
