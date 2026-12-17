package com.example.audiobookstreamer.desktop.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.desktop.ui.common.DesktopBookCoverArtwork
import com.example.audiobookstreamer.desktop.ui.common.DesktopIcons
import com.example.audiobookstreamer.desktop.ui.theme.DesktopEditorialSerifFontFamily
import com.example.audiobookstreamer.desktop.ui.theme.LocalDesktopIsDarkTheme
import com.example.audiobookstreamer.desktop.ui.theme.desktopEditorialBookTitleStyle
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter

/**
 * Desktop Library canvas with editorial Resume Hero Card, instant search, borderless book rows
 * with Newsreader titles, progress bars, and collection management actions.
 */
@Composable
fun DesktopLibraryScreen(
    allBooks: List<WebDavItem>,
    visibleBooks: List<WebDavItem>,
    collections: List<BookCollection>,
    activeCollection: BookCollection?,
    searchQuery: String,
    searchFocusRequester: FocusRequester,
    lastPlayedBook: BookProgress?,
    progressByBookId: Map<String, BookProgress>,
    coverPathsByBookId: Map<String, String>,
    activePlayingBookId: String,
    hasCredentials: Boolean,
    isLoading: Boolean,
    errorMessage: String?,
    onSearchQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBook: (WebDavItem) -> Unit,
    onResumeLastPlayed: (BookProgress) -> Unit,
    onAddBookToCollection: (bookId: String, collectionId: Long) -> Unit,
    onCreateCollectionWithBook: (name: String, bookId: String) -> Unit,
    onResetBookProgress: (bookId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalDesktopIsDarkTheme.current
    var newCollectionDialogForBook by remember { mutableStateOf<WebDavItem?>(null) }
    var newCollectionName by remember { mutableStateOf("") }

    val filteredBooks = remember(visibleBooks, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) visibleBooks
        else visibleBooks.filter {
            BookTitleFormatter.format(it.name).contains(q, ignoreCase = true) ||
                it.relativePath.contains(q, ignoreCase = true)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 20.dp)
    ) {
        // Header Row: Editorial title + Search + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = activeCollection?.name ?: "Library",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${filteredBooks.size} audiobook${if (filteredBooks.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Search books (Ctrl+F)", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(DesktopIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchQueryChange("") }, modifier = Modifier.size(24.dp)) {
                            Icon(DesktopIcons.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .widthIn(min = 240.dp, max = 320.dp)
                    .focusRequester(searchFocusRequester)
            )

            OutlinedButton(
                onClick = onRefresh,
                enabled = !isLoading && hasCredentials,
                shape = RoundedCornerShape(10.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(DesktopIcons.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(if (isLoading) "Syncing..." else "Refresh")
            }
        }

        Spacer(Modifier.height(18.dp))

        when {
            !hasCredentials -> {
                DesktopOnboardingCard(onOpenSettings = onOpenSettings)
            }
            errorMessage != null && allBooks.isEmpty() -> {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Couldn't reach WebDAV", style = MaterialTheme.typography.titleMedium)
                            Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onOpenSettings) { Text("Settings") }
                            Button(onClick = onRefresh) { Text("Try again") }
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (errorMessage != null) {
                        item(key = "inline_error") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                            ) {
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }

                    // Editorial Resume Hero Card (only on All Books root view without active search)
                    if (lastPlayedBook != null && activeCollection == null && searchQuery.isBlank()) {
                        item(key = "resume_hero") {
                            DesktopResumeHeroCard(
                                progress = lastPlayedBook,
                                coverPath = coverPathsByBookId[lastPlayedBook.bookId],
                                isDark = isDark,
                                onResume = { onResumeLastPlayed(lastPlayedBook) }
                            )
                            Spacer(Modifier.height(18.dp))
                        }
                    }

                    if (filteredBooks.isEmpty()) {
                        item(key = "empty_state") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isLoading) "Scanning your WebDAV folders..."
                                    else if (searchQuery.isNotBlank()) "No books match \"$searchQuery\"."
                                    else "No audiobooks found in this view.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        items(filteredBooks, key = { it.url }) { book ->
                            val progress = progressByBookId[book.url]
                            val coverPath = coverPathsByBookId[book.url]
                            val isActive = book.url == activePlayingBookId
                            DesktopBookRow(
                                book = book,
                                progress = progress,
                                coverPath = coverPath,
                                isActive = isActive,
                                collections = collections,
                                onPlay = { onOpenBook(book) },
                                onAddToCollection = { colId -> onAddBookToCollection(book.url, colId) },
                                onCreateNewCollection = {
                                    newCollectionName = ""
                                    newCollectionDialogForBook = book
                                },
                                onResetProgress = { onResetBookProgress(book.url) }
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                modifier = Modifier.padding(start = 78.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    val targetBook = newCollectionDialogForBook
    if (targetBook != null) {
        AlertDialog(
            onDismissRequest = { newCollectionDialogForBook = null },
            title = { Text("New Collection") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Add \"${BookTitleFormatter.format(targetBook.name)}\" to a new local collection:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = newCollectionName,
                        onValueChange = { newCollectionName = it },
                        label = { Text("Collection name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newCollectionName.isNotBlank()) {
                            onCreateCollectionWithBook(newCollectionName.trim(), targetBook.url)
                            newCollectionDialogForBook = null
                        }
                    },
                    enabled = newCollectionName.isNotBlank()
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { newCollectionDialogForBook = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun DesktopResumeHeroCard(
    progress: BookProgress,
    coverPath: String?,
    isDark: Boolean,
    onResume: () -> Unit
) {
    val fraction = if (progress.durationMs > 0L) {
        (progress.positionMs.toFloat() / progress.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val pct = (fraction * 100f).toInt()
    val remainingMs = (progress.durationMs - progress.positionMs).coerceAtLeast(0L)

    val gradient = Brush.horizontalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.50f else 0.65f),
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onResume)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            DesktopBookCoverArtwork(
                coverPath = coverPath,
                contentDescription = progress.title,
                size = 92.dp,
                cornerRadius = 10.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "CONTINUE LISTENING",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = BookTitleFormatter.format(progress.title),
                    style = desktopEditorialBookTitleStyle(isDark),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        strokeCap = StrokeCap.Round,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.width(180.dp).height(5.dp)
                    )
                    val meta = if (progress.durationMs > 0L) {
                        "$pct% · ${TimeFormatter.formatMs(remainingMs)} left"
                    } else {
                        TimeFormatter.formatMs(progress.positionMs)
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Button(
                onClick = onResume,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Icon(DesktopIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Resume")
            }
        }
    }
}

@Composable
private fun DesktopBookRow(
    book: WebDavItem,
    progress: BookProgress?,
    coverPath: String?,
    isActive: Boolean,
    collections: List<BookCollection>,
    onPlay: () -> Unit,
    onAddToCollection: (Long) -> Unit,
    onCreateNewCollection: () -> Unit,
    onResetProgress: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val fraction = if (progress != null && progress.durationMs > 0L) {
        (progress.positionMs.toFloat() / progress.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                else MaterialTheme.colorScheme.background
            )
            .clickable(onClick = onPlay)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        DesktopBookCoverArtwork(
            coverPath = coverPath,
            contentDescription = book.name,
            size = 56.dp,
            cornerRadius = 8.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = BookTitleFormatter.format(book.name),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = DesktopEditorialSerifFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val metaParts = buildList {
                book.sizeBytes?.let { add(FileSizeFormatter.format(it)) }
                val folder = book.relativePath.substringBeforeLast('/', "")
                if (folder.isNotBlank()) add(folder)
                if (progress != null && progress.positionMs > 0L) {
                    val posText = if (progress.durationMs > 0L) {
                        "${(fraction * 100f).toInt()}% (${TimeFormatter.formatMs(progress.positionMs)})"
                    } else {
                        TimeFormatter.formatMs(progress.positionMs)
                    }
                    add(posText)
                }
            }
            Text(
                text = metaParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (fraction > 0.005f) {
                LinearProgressIndicator(
                    progress = { fraction },
                    strokeCap = StrokeCap.Round,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.width(160.dp).height(3.dp)
                )
            }
        }

        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    DesktopIcons.MoreVert,
                    contentDescription = "Book options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Play now") },
                    onClick = {
                        menuExpanded = false
                        onPlay()
                    }
                )
                collections.forEach { col ->
                    DropdownMenuItem(
                        text = { Text("Add to \"${col.name}\"") },
                        onClick = {
                            menuExpanded = false
                            onAddToCollection(col.id)
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("New collection...") },
                    onClick = {
                        menuExpanded = false
                        onCreateNewCollection()
                    }
                )
                if (progress != null && progress.positionMs > 0L) {
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Reset progress") },
                        onClick = {
                            menuExpanded = false
                            onResetProgress()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopOnboardingCard(onOpenSettings: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp)
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Connect your WebDAV library",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Stream DRM-free .m4b, .m4a, .mp4, and .mp3 audiobooks directly from Koofr, Nextcloud, or your own WebDAV server without downloading full files. Your credentials stay encrypted locally with Windows DPAPI.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Button(onClick = onOpenSettings, shape = RoundedCornerShape(10.dp)) {
                Text("Open Settings")
            }
        }
    }
}
