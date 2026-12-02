package com.example.audiobookstreamer.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.ui.common.FileSizeFormatter

/**
 * WebDAV folder and .m4b audiobook browser screen.
 */
@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    onOpenFolder: (WebDavItem) -> Unit,
    onOpenBook: (WebDavItem) -> Unit,
    onNavigateUp: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = uiState.canNavigateUp) {
        onNavigateUp()
    }

    Column(
        modifier = modifier.fillMaxSize()
    ) {
        LibraryHeaderBar(
            currentPathLabel = uiState.currentPathLabel,
            canNavigateUp = uiState.canNavigateUp,
            isLoading = uiState.isLoading,
            onNavigateUp = onNavigateUp,
            onRefresh = onRefresh
        )

        if (uiState.isLoading && uiState.items.isNotEmpty()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        when {
            uiState.isLoading && uiState.items.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Memuat daftar folder...",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            uiState.errorMessage != null -> {
                LibraryErrorState(
                    message = uiState.errorMessage,
                    errorType = uiState.errorType,
                    onRetry = onRefresh,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.fillMaxSize()
                )
            }

            uiState.items.isEmpty() -> {
                LibraryEmptyState(
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize()
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = uiState.items,
                        key = { it.url }
                    ) { item ->
                        WebDavItemRow(
                            item = item,
                            onClick = {
                                if (item.isDirectory) {
                                    onOpenFolder(item)
                                } else {
                                    onOpenBook(item)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryHeaderBar(
    currentPathLabel: String,
    canNavigateUp: Boolean,
    isLoading: Boolean,
    onNavigateUp: () -> Unit,
    onRefresh: () -> Unit
) {
    Surface(
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (canNavigateUp) {
                OutlinedButton(onClick = onNavigateUp) {
                    Text("Naik")
                }
            }
            Text(
                text = currentPathLabel,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRefresh,
                enabled = !isLoading
            ) {
                Text("Muat Ulang")
            }
        }
    }
}

@Composable
private fun WebDavItemRow(
    item: WebDavItem,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = if (item.isDirectory) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    text = if (item.isDirectory) "FOLDER" else "M4B",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.isDirectory) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val sizeLabel = FileSizeFormatter.format(item.sizeBytes)
                if (!item.isDirectory && sizeLabel.isNotEmpty()) {
                    Text(
                        text = sizeLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryErrorState(
    message: String,
    errorType: LibraryErrorType,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (errorType == LibraryErrorType.MISSING_CREDENTIALS ||
                        errorType == LibraryErrorType.UNAUTHORIZED
                    ) {
                        Button(onClick = onOpenSettings) {
                            Text("Buka Pengaturan")
                        }
                    }
                    if (errorType != LibraryErrorType.MISSING_CREDENTIALS) {
                        OutlinedButton(onClick = onRetry) {
                            Text("Coba Lagi")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryEmptyState(
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Folder ini kosong",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Tidak ada sub-folder atau file .m4b di folder ini.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = onRefresh) {
                Text("Muat Ulang")
            }
        }
    }
}
