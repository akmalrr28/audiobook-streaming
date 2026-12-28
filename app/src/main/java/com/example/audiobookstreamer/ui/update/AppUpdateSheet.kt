package com.example.audiobookstreamer.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.update.AppUpdateState
import com.example.audiobookstreamer.data.update.ReleaseInfo
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.theme.tabular

/**
 * Calm editorial bottom sheet handling the full in-app update lifecycle:
 * release notice -> live APK download -> SHA-256 verification -> native Android install.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    updateState: AppUpdateState,
    currentVersionName: String,
    onStartDownload: (ReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallNow: (String) -> Unit,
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = { if (canDismiss) onDismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (updateState) {
                is AppUpdateState.Available -> {
                    val release = updateState.release
                    UpdateSheetHeader(
                        title = "Update available",
                        currentVersion = currentVersionName,
                        targetVersion = release.versionName,
                        sizeBytes = release.assetSizeBytes
                    )

                    if (release.notes.isNotBlank()) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = release.notes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Button(
                        onClick = { onStartDownload(release) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Download & update")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { onSkipVersion(release) }) {
                            Text("Skip this version")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Later")
                        }
                    }
                }

                is AppUpdateState.Downloading -> {
                    val release = updateState.release
                    val percent = (updateState.progressFraction * 100f).toInt().coerceIn(0, 100)
                    UpdateSheetHeader(
                        title = "Downloading update",
                        currentVersion = currentVersionName,
                        targetVersion = release.versionName,
                        sizeBytes = updateState.totalBytes
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (updateState.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { updateState.progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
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

                    OutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Cancel download")
                    }
                }

                is AppUpdateState.Verifying -> {
                    UpdateSheetHeader(
                        title = "Verifying download",
                        currentVersion = currentVersionName,
                        targetVersion = updateState.release.versionName,
                        sizeBytes = updateState.release.assetSizeBytes
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                    Text(
                        text = "Checking SHA-256 package integrity before installing...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                is AppUpdateState.ReadyToInstall -> {
                    UpdateSheetHeader(
                        title = "Ready to install",
                        currentVersion = currentVersionName,
                        targetVersion = updateState.release.versionName,
                        sizeBytes = updateState.release.assetSizeBytes
                    )
                    Text(
                        text = if (updateState.needsInstallPermission) {
                            "Allow \"Install unknown apps\" for Audiobook Streamer once in Android settings, then return here and tap Install now. Your library and progress stay intact."
                        } else {
                            "Update verified. Install directly over your current app without losing settings or listening progress."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { onInstallNow(updateState.installerPath) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text(
                            if (updateState.needsInstallPermission) "Allow & install" else "Install now"
                        )
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Later")
                    }
                }

                is AppUpdateState.Error -> {
                    Text(
                        text = "Update failed",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = updateState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Close")
                        }
                        val failedRelease = updateState.release
                        if (failedRelease != null) {
                            Button(
                                onClick = { onStartDownload(failedRelease) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Retry")
                            }
                        }
                    }
                }

                else -> Unit
            }
        }
    }
}

@Composable
private fun UpdateSheetHeader(
    title: String,
    currentVersion: String,
    targetVersion: String,
    sizeBytes: Long
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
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
}
