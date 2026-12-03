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
import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter

/**
 * WebDAV folder and .m4b audiobook browser screen with last-played shortcut and progress indicators.
 */
@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    onOpenFolder: (WebDavItem) -> Unit,
    onOpenBook: (WebDavItem) -> Unit,
    onResumeLastPlayed: (BookProgressEntity) -> Unit,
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

        val lastPlayed = uiState.lastPlayedBook

        when {
            uiState.isLoading && uiState.items.isEmpty() -> {
                if (lastPlayed != null) {
                    LastPlayedCard(
                        book = lastPlayed,
                        onResume = { onResumeLastPlayed(lastPlayed) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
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
                if (lastPlayed != null) {
                    LastPlayedCard(
                        book = lastPlayed,
                        onResume = { onResumeLastPlayed(lastPlayed) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
                LibraryErrorState(
                    message = uiState.errorMessage,
                    errorType = uiState.errorType,
                    onRetry = onRefresh,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.fillMaxSize()
                )
            }

            uiState.items.isEmpty() -> {
                if (lastPlayed != null) {
                    LastPlayedCard(
                        book = lastPlayed,
                        onResume = { onResumeLastPlayed(lastPlayed) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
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
                    if (lastPlayed != null) {
                        item(key = "last_played") {
                            LastPlayedCard(
                                book = lastPlayed,
                                onResume = { onResumeLastPlayed(lastPlayed) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp)
                            )
                        }
                    }
                    items(
                        items = uiState.items,
                        key = { it.url }
                    ) { item ->
                        WebDavItemRow(
                            item = item,
                            progress = uiState.progressByBookId[item.url],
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
private fun LastPlayedCard(
    book: BookProgressEntity,
    onResume: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fraction = ResumePositionCalculator.computeProgressFraction(book.positionMs, book.durationMs)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        ),
        modifier = modifier.clickable(onClick = onResume)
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
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Terakhir diputar",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val timeSummary = if (book.durationMs > 0L) {
                        "${TimeFormatter.formatMs(book.positionMs)} / ${TimeFormatter.formatMs(book.durationMs)}"
                    } else {
                        TimeFormatter.formatMs(book.positionMs)
                    }
                    Text(
                        text = timeSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Button(onClick = onResume) {
                    Text("Lanjutkan")
                }
            }

            if (book.durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth()
                )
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
    progress: BookProgressEntity?,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                    val metaParts = buildList {
                        val sizeLabel = FileSizeFormatter.format(item.sizeBytes)
                        if (!item.isDirectory && sizeLabel.isNotEmpty()) {
                            add(sizeLabel)
                        }
                        if (!item.isDirectory && progress != null && progress.positionMs > 0L) {
                            val posText = TimeFormatter.formatMs(progress.positionMs)
                            if (progress.durationMs > 0L) {
                                val pct = (ResumePositionCalculator.computeProgressFraction(
                                    progress.positionMs,
                                    progress.durationMs
                                ) * 100).toInt()
                                add("Progres $posText ($pct%)")
                            } else {
                                add("Progres $posText")
                            }
                        }
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!item.isDirectory && progress != null && progress.positionMs > 0L && progress.durationMs > 0L) {
                LinearProgressIndicator(
                    progress = {
                        ResumePositionCalculator.computeProgressFraction(
                            progress.positionMs,
                            progress.durationMs
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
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
