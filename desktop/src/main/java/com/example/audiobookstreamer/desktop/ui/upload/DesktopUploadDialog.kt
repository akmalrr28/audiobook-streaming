package com.example.audiobookstreamer.desktop.ui.upload

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.webdav.WebDavStorageQuota
import com.example.audiobookstreamer.desktop.ui.common.DesktopIcons
import com.example.audiobookstreamer.desktop.ui.common.handPointer
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import java.io.File

/**
 * Editorial Desktop dialog for uploading a local audiobook file to any configured WebDAV account,
 * showing live per-account free storage quota and destination subfolder selection.
 */
@Composable
fun DesktopUploadDialog(
    file: File,
    accounts: List<WebDavAccount>,
    quotasByAccountId: Map<String, WebDavStorageQuota>,
    foldersByAccountId: Map<String, List<String>>,
    onConfirmUpload: (account: WebDavAccount, remoteFolder: String) -> Unit,
    onDismiss: () -> Unit
) {
    val enabledAccounts = remember(accounts) {
        accounts.filter { it.enabled && it.hasCredentials }
    }
    if (enabledAccounts.isEmpty()) return

    val fileSizeBytes = remember(file) { file.length() }

    var selectedAccountId by remember(file.absolutePath, enabledAccounts) {
        mutableStateOf(
            enabledAccounts.firstOrNull { it.isPrimary }?.id ?: enabledAccounts.first().id
        )
    }
    var hasUserChosenAccount by remember(file.absolutePath) { mutableStateOf(false) }

    // If the default selected account doesn't have enough space, automatically switch to one
    // that does (unless the user already manually picked an account).
    LaunchedEffect(quotasByAccountId) {
        if (hasUserChosenAccount || fileSizeBytes <= 0L) return@LaunchedEffect
        val curQuota = quotasByAccountId[selectedAccountId]
        if (curQuota != null && !curQuota.isLoading && !curQuota.hasSpaceFor(fileSizeBytes)) {
            val fitting = enabledAccounts.firstOrNull { acc ->
                val q = quotasByAccountId[acc.id]
                q != null && !q.isLoading && q.hasSpaceFor(fileSizeBytes)
            }
            if (fitting != null) {
                selectedAccountId = fitting.id
            }
        }
    }

    val selectedAccount = enabledAccounts.firstOrNull { it.id == selectedAccountId } ?: enabledAccounts.first()
    val selectedQuota = quotasByAccountId[selectedAccount.id]
    val insufficientSpace = selectedQuota != null &&
        !selectedQuota.isLoading &&
        fileSizeBytes > 0L &&
        !selectedQuota.hasSpaceFor(fileSizeBytes)

    val availableFolders = foldersByAccountId[selectedAccount.id] ?: listOf("")
    var selectedFolder by remember(selectedAccount.id) { mutableStateOf("") }
    var customSubfolder by remember(selectedAccount.id) { mutableStateOf("") }

    val effectiveFolder = customSubfolder.trim().ifBlank { selectedFolder }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Upload audiobook",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = buildString {
                        append(BookTitleFormatter.format(file.name))
                        if (fileSizeBytes > 0L) {
                            append(" · ")
                            append(FileSizeFormatter.format(fileSizeBytes))
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .widthIn(min = 420.dp, max = 500.dp)
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                )

                // 1. Target WebDAV account selector with live free-space quota
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (enabledAccounts.size > 1) "Choose WebDAV account" else "WebDAV account",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    enabledAccounts.forEach { account ->
                        val isSelected = account.id == selectedAccount.id
                        val quota = quotasByAccountId[account.id]
                        val tooFull = quota != null &&
                            !quota.isLoading &&
                            fileSizeBytes > 0L &&
                            !quota.hasSpaceFor(fileSizeBytes)

                        val availBytes = quota?.availableBytes
                        val totalBytes = quota?.totalBytes
                        val quotaLabel = when {
                            quota == null || quota.isLoading -> "Checking free space..."
                            availBytes != null && totalBytes != null -> {
                                val freeStr = FileSizeFormatter.format(availBytes)
                                val totalStr = FileSizeFormatter.format(totalBytes)
                                if (tooFull) "$freeStr free of $totalStr · Not enough space"
                                else "$freeStr free of $totalStr"
                            }
                            availBytes != null -> {
                                val freeStr = FileSizeFormatter.format(availBytes)
                                if (tooFull) "$freeStr free · Not enough space" else "$freeStr free"
                            }
                            else -> account.hostLabel.ifBlank { account.username }
                        }

                        val shape = RoundedCornerShape(12.dp)
                        Surface(
                            shape = shape,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = when {
                                    tooFull && isSelected -> MaterialTheme.colorScheme.error
                                    isSelected -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .handPointer()
                                .clickable {
                                    hasUserChosenAccount = true
                                    selectedAccountId = account.id
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = {
                                        hasUserChosenAccount = true
                                        selectedAccountId = account.id
                                    }
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (account.isPrimary) "${account.name} · Primary" else account.name,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = quotaLabel,
                                        style = MaterialTheme.typography.bodySmall.tabular(),
                                        color = if (tooFull) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Destination folder inside the selected account
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Destination folder",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableFolders.forEach { folder ->
                            val label = if (folder.isEmpty()) "Root (/)" else folder
                            val isPicked = customSubfolder.isBlank() && selectedFolder == folder
                            FilterChip(
                                selected = isPicked,
                                onClick = {
                                    selectedFolder = folder
                                    customSubfolder = ""
                                },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.handPointer()
                            )
                        }
                    }

                    OutlinedTextField(
                        value = customSubfolder,
                        onValueChange = { customSubfolder = it },
                        label = { Text("Or enter folder path (optional)") },
                        placeholder = { Text("e.g. Sci-Fi/Red Rising") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(
                    text = "Your original file stays on this PC and plays offline right away. Removing the local copy later will switch playback to streaming from ${selectedAccount.name}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmUpload(selectedAccount, effectiveFolder) },
                enabled = !insufficientSpace,
                modifier = Modifier.handPointer(!insufficientSpace)
            ) {
                Icon(
                    imageVector = DesktopIcons.CloudSync,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (insufficientSpace) {
                        "Not enough space"
                    } else {
                        "Upload to ${selectedAccount.name}"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.handPointer()
            ) {
                Text("Cancel")
            }
        }
    )
}
