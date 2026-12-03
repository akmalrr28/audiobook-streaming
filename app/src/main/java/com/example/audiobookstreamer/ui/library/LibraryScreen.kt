package com.example.audiobookstreamer.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter

/**
 * WebDAV folder and .m4b audiobook browser screen with calm first-run onboarding,
 * continue-listening shortcut, and clean per-book progress indicators.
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
        if (uiState.errorType != LibraryErrorType.MISSING_CREDENTIALS) {
            LibraryHeaderBar(
                currentPathLabel = uiState.currentPathLabel,
                canNavigateUp = uiState.canNavigateUp,
                isLoading = uiState.isLoading,
                onNavigateUp = onNavigateUp,
                onRefresh = onRefresh
            )
        }

        if (uiState.isLoading && uiState.items.isNotEmpty()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        val lastPlayed = uiState.lastPlayedBook

        when {
            uiState.errorType == LibraryErrorType.MISSING_CREDENTIALS -> {
                LibraryWelcomeSetupState(
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.fillMaxSize()
                )
            }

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
                            text = "Loading folder...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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
private fun LibraryWelcomeSetupState(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Cloud,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Text(
                    text = "Connect your WebDAV library",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "Sign in to Koofr, Nextcloud, or any WebDAV server to browse and stream your DRM-free .m4b audiobooks without filling your phone storage.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Set Up WebDAV")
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
                        text = "Continue listening",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = BookTitleFormatter.format(book.title),
                        style = MaterialTheme.typography.titleMedium,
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
                    Icon(
                        imageVector = AppIcons.Play,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Resume")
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
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (canNavigateUp) {
                IconButton(
                    onClick = onNavigateUp,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.ArrowUpward,
                        contentDescription = "Go up a folder"
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = currentPathLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onRefresh,
                enabled = !isLoading,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Refresh,
                    contentDescription = "Refresh folder"
                )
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
    val displayTitle = if (item.isDirectory) item.name else BookTitleFormatter.format(item.name)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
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
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (item.isDirectory) AppIcons.Folder else AppIcons.Headphones,
                            contentDescription = if (item.isDirectory) "Folder" else "Audiobook",
                            tint = if (item.isDirectory) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = displayTitle,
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
                                add("$posText ($pct%)")
                            } else {
                                add(posText)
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
                    if (errorType == LibraryErrorType.UNAUTHORIZED ||
                        errorType == LibraryErrorType.OTHER
                    ) {
                        Button(onClick = onOpenSettings) {
                            Text("Open Settings")
                        }
                    }
                    OutlinedButton(onClick = onRetry) {
                        Text("Try again")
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
                text = "No audiobooks here",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "This folder has no subfolders or .m4b files.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = onRefresh) {
                Text("Refresh")
            }
        }
    }
}
