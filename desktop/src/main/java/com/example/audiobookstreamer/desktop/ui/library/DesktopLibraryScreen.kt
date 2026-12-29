package com.example.audiobookstreamer.desktop.ui.library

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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audiobookstreamer.data.download.DownloadProgress
import com.example.audiobookstreamer.data.download.DownloadStatus
import com.example.audiobookstreamer.data.download.DownloadedBookRecord
import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.webdav.UploadProgress
import com.example.audiobookstreamer.data.webdav.UploadStatus
import com.example.audiobookstreamer.desktop.ui.common.DesktopBookCoverArtwork
import com.example.audiobookstreamer.desktop.ui.common.DesktopIcons
import com.example.audiobookstreamer.desktop.ui.common.desktopScrollbarStyle
import com.example.audiobookstreamer.desktop.ui.common.handPointer
import com.example.audiobookstreamer.desktop.ui.theme.DesktopEditorialSerifFontFamily
import com.example.audiobookstreamer.desktop.ui.theme.LocalDesktopIsDarkTheme
import com.example.audiobookstreamer.desktop.ui.theme.desktopEditorialBookTitleStyle
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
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
    accountsById: Map<String, WebDavAccount>,
    collections: List<BookCollection>,
    activeCollection: BookCollection?,
    searchQuery: String,
    searchFocusRequester: FocusRequester,
    lastPlayedBook: BookProgress?,
    progressByBookId: Map<String, BookProgress>,
    coverPathsByBookId: Map<String, String>,
    chapterCountByBookId: Map<String, Int>,
    downloadedBooksById: Map<String, DownloadedBookRecord> = emptyMap(),
    activeDownloadsById: Map<String, DownloadProgress> = emptyMap(),
    activeUploads: List<UploadProgress> = emptyList(),
    activePlayingBookId: String,
    hasCredentials: Boolean,
    isLoading: Boolean,
    errorMessage: String?,
    onSearchQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onUploadLocalAudiobook: () -> Unit = {},
    onCancelUpload: (String) -> Unit = {},
    onDismissFailedUpload: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenBook: (WebDavItem) -> Unit,
    onResumeLastPlayed: (BookProgress) -> Unit,
    onAddBookToCollection: (bookId: String, collectionId: Long) -> Unit,
    onRemoveBookFromCollection: (bookId: String, collectionId: Long) -> Unit,
    onCreateCollectionWithBook: (name: String, bookId: String) -> Unit,
    onMarkBookAsFinished: (WebDavItem) -> Unit,
    onResetBookProgress: (bookId: String) -> Unit,
    onLoadBookProperties: (bookId: String) -> Unit,
    onDownloadBook: (WebDavItem) -> Unit = {},
    onCancelBookDownload: (bookId: String) -> Unit = {},
    onDeleteLocalDownload: (bookId: String) -> Unit = {},
    onRevealLocalDownload: (bookId: String) -> Unit = {},
    onDeleteBookFromWebDav: (WebDavItem, Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val isDark = LocalDesktopIsDarkTheme.current
    var addToCollectionDialogForBook by remember { mutableStateOf<WebDavItem?>(null) }
    var newCollectionDialogForBook by remember { mutableStateOf<WebDavItem?>(null) }
    var newCollectionName by remember { mutableStateOf("") }
    var propertiesDialogForBook by remember { mutableStateOf<WebDavItem?>(null) }
    var resetProgressDialogForBook by remember { mutableStateOf<WebDavItem?>(null) }
    var removeDownloadDialogForBook by remember { mutableStateOf<WebDavItem?>(null) }
    var deleteFromWebDavDialogForBook by remember { mutableStateOf<WebDavItem?>(null) }
    var alsoDeleteLocalCopy by remember { mutableStateOf(false) }

    val filteredBooks = remember(visibleBooks, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) visibleBooks
        else visibleBooks.filter {
            BookTitleFormatter.format(it.name).contains(q, ignoreCase = true) ||
                it.relativePath.contains(q, ignoreCase = true)
        }
    }

    val listState = rememberLazyListState()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 1040.dp)
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 22.dp)
        ) {
            // Header Row: Editorial title + compact 40dp Search + aligned 40dp Refresh
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeCollection?.name ?: "Library",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${filteredBooks.size} audiobook${if (filteredBooks.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DesktopSearchField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    focusRequester = searchFocusRequester,
                    modifier = Modifier.widthIn(min = 220.dp, max = 300.dp)
                )

                OutlinedButton(
                    onClick = onUploadLocalAudiobook,
                    enabled = hasCredentials,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .handPointer(hasCredentials)
                ) {
                    Icon(DesktopIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Upload",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !isLoading && hasCredentials,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .handPointer(!isLoading && hasCredentials)
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(DesktopIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (isLoading) "Syncing..." else "Refresh",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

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
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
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

                        if (activeUploads.isNotEmpty()) {
                            items(activeUploads, key = { "upload_${it.uploadId}" }) { upload ->
                                ActiveDesktopUploadCard(
                                    upload = upload,
                                    onCancel = { onCancelUpload(upload.uploadId) },
                                    onDismiss = { onDismissFailedUpload(upload.uploadId) }
                                )
                                Spacer(Modifier.height(10.dp))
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
                                Spacer(Modifier.height(20.dp))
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
                            items(filteredBooks, key = { it.bookId }) { book ->
                                val progress = progressByBookId[book.bookId]
                                val coverPath = coverPathsByBookId[book.bookId]
                                val downloadedRecord = downloadedBooksById[book.bookId]
                                val activeDownload = activeDownloadsById[book.bookId]
                                val isActive = book.bookId == activePlayingBookId
                                DesktopBookRow(
                                    book = book,
                                    progress = progress,
                                    coverPath = coverPath,
                                    downloadedRecord = downloadedRecord,
                                    activeDownload = activeDownload,
                                    isActive = isActive,
                                    activeCollectionName = activeCollection?.name,
                                    onPlay = { onOpenBook(book) },
                                    onOpenProperties = {
                                        onLoadBookProperties(book.bookId)
                                        propertiesDialogForBook = book
                                    },
                                    onDownloadBook = { onDownloadBook(book) },
                                    onCancelDownload = { onCancelBookDownload(book.bookId) },
                                    onRemoveLocalDownload = { removeDownloadDialogForBook = book },
                                    onRevealInFolder = { onRevealLocalDownload(book.bookId) },
                                    onOpenAddToCollection = {
                                        if (collections.isNotEmpty()) {
                                            addToCollectionDialogForBook = book
                                        } else {
                                            newCollectionName = ""
                                            newCollectionDialogForBook = book
                                        }
                                    },
                                    onRemoveFromCollection = activeCollection?.let { col ->
                                        { onRemoveBookFromCollection(book.bookId, col.id) }
                                    },
                                    onMarkAsFinished = { onMarkBookAsFinished(book) },
                                    onResetProgress = { resetProgressDialogForBook = book },
                                    onDeleteFromWebDav = {
                                        alsoDeleteLocalCopy = false
                                        deleteFromWebDavDialogForBook = book
                                    }
                                )
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
                                    modifier = Modifier.padding(start = 80.dp, end = 12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (hasCredentials && filteredBooks.isNotEmpty()) {
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                style = desktopScrollbarStyle(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(end = 4.dp, top = 86.dp, bottom = 12.dp)
            )
        }
    }

    val addColTarget = addToCollectionDialogForBook
    if (addColTarget != null) {
        AlertDialog(
            onDismissRequest = { addToCollectionDialogForBook = null },
            title = { Text("Add to collection") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Choose a collection for \"${BookTitleFormatter.format(addColTarget.name)}\":",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    collections.forEach { col ->
                        val alreadyIn = addColTarget.bookId in col.bookIds
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onAddBookToCollection(addColTarget.bookId, col.id)
                                    addToCollectionDialogForBook = null
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(col.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (alreadyIn) "Added" else "${col.bookIds.size}",
                                    style = MaterialTheme.typography.labelSmall.tabular(),
                                    color = if (alreadyIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    TextButton(
                        onClick = {
                            addToCollectionDialogForBook = null
                            newCollectionName = ""
                            newCollectionDialogForBook = addColTarget
                        }
                    ) {
                        Text("+ New collection...")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addToCollectionDialogForBook = null }) {
                    Text("Close")
                }
            }
        )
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
                            onCreateCollectionWithBook(newCollectionName.trim(), targetBook.bookId)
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

    val propBook = propertiesDialogForBook
    if (propBook != null) {
        DesktopBookPropertiesDialog(
            book = propBook,
            account = accountsById[propBook.accountId],
            progress = progressByBookId[propBook.bookId],
            chapterCount = chapterCountByBookId[propBook.bookId],
            downloadedRecord = downloadedBooksById[propBook.bookId],
            onDismiss = { propertiesDialogForBook = null }
        )
    }

    val removeDlBook = removeDownloadDialogForBook
    if (removeDlBook != null) {
        AlertDialog(
            onDismissRequest = { removeDownloadDialogForBook = null },
            title = { Text("Remove local download?") },
            text = {
                Text(
                    "Deletes only the downloaded copy of \"${BookTitleFormatter.format(removeDlBook.name)}\" on this PC. Your original file on WebDAV is never deleted.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteLocalDownload(removeDlBook.bookId)
                        removeDownloadDialogForBook = null
                    }
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { removeDownloadDialogForBook = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    val delWebDavBook = deleteFromWebDavDialogForBook
    if (delWebDavBook != null) {
        val accountLabel = accountsById[delWebDavBook.accountId]?.name
            ?: WebDavAccount.DEFAULT_PRIMARY_NAME
        val hasLocalCopy = downloadedBooksById[delWebDavBook.bookId] != null
        AlertDialog(
            onDismissRequest = { deleteFromWebDavDialogForBook = null },
            title = { Text("Delete from WebDAV?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Permanently deletes \"${BookTitleFormatter.format(delWebDavBook.name)}\" from $accountLabel. This cannot be undone.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (hasLocalCopy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .handPointer()
                                .clickable { alsoDeleteLocalCopy = !alsoDeleteLocalCopy }
                                .padding(vertical = 4.dp)
                        ) {
                            Checkbox(
                                checked = alsoDeleteLocalCopy,
                                onCheckedChange = { alsoDeleteLocalCopy = it }
                            )
                            Text(
                                text = "Also remove local copy from this PC",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteBookFromWebDav(delWebDavBook, hasLocalCopy && alsoDeleteLocalCopy)
                        deleteFromWebDavDialogForBook = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.handPointer()
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteFromWebDavDialogForBook = null },
                    modifier = Modifier.handPointer()
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    val resetBook = resetProgressDialogForBook
    if (resetBook != null) {
        AlertDialog(
            onDismissRequest = { resetProgressDialogForBook = null },
            title = { Text("Reset progress?") },
            text = {
                Text(
                    "Start \"${BookTitleFormatter.format(resetBook.name)}\" back from 00:00?",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onResetBookProgress(resetBook.bookId)
                        resetProgressDialogForBook = null
                    }
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { resetProgressDialogForBook = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun DesktopSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isFocused) 1.5.dp else 1.dp,
            color = if (isFocused) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            }
        ),
        modifier = modifier.height(40.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = DesktopIcons.Search,
                contentDescription = null,
                tint = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = "Search books",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { isFocused = it.isFocused }
                )
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(24.dp).handPointer()
                ) {
                    Icon(
                        DesktopIcons.Close,
                        contentDescription = "Clear search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            } else if (!isFocused) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Ctrl+F",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopResumeHeroCard(
    progress: BookProgress,
    coverPath: String?,
    isDark: Boolean,
    onResume: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val fraction = if (progress.durationMs > 0L) {
        (progress.positionMs.toFloat() / progress.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val pct = (fraction * 100f).toInt()
    val remainingMs = (progress.durationMs - progress.positionMs).coerceAtLeast(0L)
    val isFinished = progress.durationMs > 0L && (pct >= 100 || remainingMs <= 1000L)

    val gradient = Brush.horizontalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.50f else 0.65f),
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (isHovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .hoverable(interactionSource)
            .handPointer()
            .clickable(onClick = onResume)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            DesktopBookCoverArtwork(
                coverPath = coverPath,
                contentDescription = progress.title,
                size = 88.dp,
                cornerRadius = 10.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(7.dp)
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
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .widthIn(min = 96.dp, max = 180.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                    val meta = when {
                        isFinished -> "Finished · ${TimeFormatter.formatMs(progress.durationMs)}"
                        progress.durationMs > 0L -> "$pct% · ${TimeFormatter.formatMs(remainingMs)} left"
                        else -> TimeFormatter.formatMs(progress.positionMs)
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Button(
                onClick = onResume,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                modifier = Modifier.handPointer()
            ) {
                Icon(DesktopIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isFinished) "Listen again" else "Resume")
            }
        }
    }
}

@Composable
private fun DesktopBookRow(
    book: WebDavItem,
    progress: BookProgress?,
    coverPath: String?,
    downloadedRecord: DownloadedBookRecord?,
    activeDownload: DownloadProgress?,
    isActive: Boolean,
    activeCollectionName: String?,
    onPlay: () -> Unit,
    onOpenProperties: () -> Unit,
    onDownloadBook: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveLocalDownload: () -> Unit,
    onRevealInFolder: () -> Unit,
    onOpenAddToCollection: () -> Unit,
    onRemoveFromCollection: (() -> Unit)?,
    onMarkAsFinished: () -> Unit,
    onResetProgress: () -> Unit,
    onDeleteFromWebDav: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val rowInteraction = remember { MutableInteractionSource() }
    val isHovered by rowInteraction.collectIsHoveredAsState()

    val hasKnownDuration = progress != null && progress.durationMs > 0L
    val hasStarted = progress != null && progress.positionMs > 0L
    val fraction = if (hasKnownDuration) {
        (progress.positionMs.toFloat() / progress.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val percentInt = if (hasKnownDuration) (fraction * 100f).toInt().coerceIn(0, 100) else null

    val rowBg = when {
        isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        isHovered || menuExpanded -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.background
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .hoverable(rowInteraction)
            .handPointer()
            .background(rowBg)
            .clickable(onClick = onPlay)
            .padding(start = 10.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        DesktopBookCoverArtwork(
            coverPath = coverPath,
            contentDescription = book.name,
            size = 56.dp,
            cornerRadius = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = BookTitleFormatter.format(book.name),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = DesktopEditorialSerifFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.5.sp,
                    lineHeight = 22.sp
                ),
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val metaParts = buildList {
                if (hasStarted) {
                    add(TimeFormatter.formatMs(progress.positionMs))
                }
                book.sizeBytes?.let { add(FileSizeFormatter.format(it)) }
                val folder = book.relativePath.substringBeforeLast('/', "")
                if (folder.isNotBlank()) add(folder)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (downloadedRecord != null) {
                    DesktopOfflineBadge()
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (activeDownload != null && activeDownload.status == DownloadStatus.FAILED) {
                Text(
                    text = activeDownload.errorMessage ?: "Download failed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Right-aligned structured progress & action cluster — keeps progress and ⋮ united
        // on a consistent scannable column across wide desktop monitors.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.width(148.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                when {
                    activeDownload != null && activeDownload.status == DownloadStatus.DOWNLOADING -> {
                        val dlPct = (activeDownload.progressFraction * 100f).toInt().coerceIn(0, 100)
                        Text(
                            text = "Downloading $dlPct%",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ).tabular(),
                            color = MaterialTheme.colorScheme.primary
                        )
                        LinearProgressIndicator(
                            progress = { activeDownload.progressFraction },
                            strokeCap = StrokeCap.Round,
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }
                    percentInt != null && hasStarted -> {
                        Text(
                            text = "$percentInt%",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ).tabular(),
                            color = MaterialTheme.colorScheme.primary
                        )
                        LinearProgressIndicator(
                            progress = { fraction },
                            strokeCap = StrokeCap.Round,
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }
                    percentInt != null -> {
                        Text(
                            text = "0%",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        )
                        LinearProgressIndicator(
                            progress = { 0f },
                            strokeCap = StrokeCap.Round,
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }
                    else -> {
                        Text(
                            text = "Not started",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        )
                    }
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(32.dp).handPointer()
                ) {
                    Icon(
                        DesktopIcons.MoreVert,
                        contentDescription = "Book options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = if (isHovered || menuExpanded) 0.95f else 0.55f
                        ),
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    val isDownloading = activeDownload?.status == DownloadStatus.DOWNLOADING
                    when {
                        isDownloading -> {
                            DropdownMenuItem(
                                text = { Text("Cancel download", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuExpanded = false
                                    onCancelDownload()
                                }
                            )
                        }
                        downloadedRecord != null -> {
                            DropdownMenuItem(
                                text = { Text("Show in folder") },
                                onClick = {
                                    menuExpanded = false
                                    onRevealInFolder()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Remove local download", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuExpanded = false
                                    onRemoveLocalDownload()
                                }
                            )
                        }
                        else -> {
                            DropdownMenuItem(
                                text = { Text("Download to PC") },
                                onClick = {
                                    menuExpanded = false
                                    onDownloadBook()
                                }
                            )
                        }
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Properties") },
                        onClick = {
                            menuExpanded = false
                            onOpenProperties()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Add to collection") },
                        onClick = {
                            menuExpanded = false
                            onOpenAddToCollection()
                        }
                    )
                    if (onRemoveFromCollection != null && activeCollectionName != null) {
                        DropdownMenuItem(
                            text = { Text("Remove from \"$activeCollectionName\"") },
                            onClick = {
                                menuExpanded = false
                                onRemoveFromCollection()
                            }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Mark as finished") },
                        onClick = {
                            menuExpanded = false
                            onMarkAsFinished()
                        }
                    )
                    if (progress != null && progress.positionMs > 0L) {
                        DropdownMenuItem(
                            text = { Text("Reset progress", color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                menuExpanded = false
                                onResetProgress()
                            }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Delete from WebDAV", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuExpanded = false
                            onDeleteFromWebDav()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopOfflineBadge(
    modifier: Modifier = Modifier
) {
    val isDark = LocalDesktopIsDarkTheme.current
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(
            alpha = if (isDark) 0.58f else 0.56f
        ),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.tertiary.copy(
                alpha = if (isDark) 0.36f else 0.28f
            )
        ),
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "Available offline"
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 6.5.dp, end = 8.dp, top = 2.dp, bottom = 2.dp)
        ) {
            Icon(
                imageVector = DesktopIcons.OfflineReady,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = "Offline",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    letterSpacing = 0.2.sp
                ),
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ActiveDesktopUploadCard(
    upload: UploadProgress,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val isFailed = upload.status == UploadStatus.FAILED
    val pct = (upload.progressFraction * 100f).toInt().coerceIn(0, 100)
    val errMsg = upload.errorMessage

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isFailed) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isFailed) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = DesktopIcons.CloudSync,
                    contentDescription = null,
                    tint = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (isFailed) {
                            "Upload failed · ${BookTitleFormatter.format(upload.fileName)}"
                        } else {
                            "Uploading to ${upload.accountName} · ${BookTitleFormatter.format(upload.fileName)}"
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isFailed) {
                            errMsg ?: "Couldn't upload file to WebDAV."
                        } else if (upload.totalBytes > 0L) {
                            "${FileSizeFormatter.format(upload.uploadedBytes)} / ${FileSizeFormatter.format(upload.totalBytes)} · $pct%"
                        } else {
                            "Uploading..."
                        },
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = if (isFailed) onDismiss else onCancel,
                    modifier = Modifier.handPointer()
                ) {
                    Text(if (isFailed) "Dismiss" else "Cancel")
                }
            }
            if (!isFailed) {
                LinearProgressIndicator(
                    progress = { upload.progressFraction },
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

@Composable
private fun DesktopBookPropertiesDialog(
    book: WebDavItem,
    account: WebDavAccount?,
    progress: BookProgress?,
    chapterCount: Int?,
    downloadedRecord: DownloadedBookRecord?,
    onDismiss: () -> Unit
) {
    val displayTitle = BookTitleFormatter.format(book.name)
    val formatExt = book.name.substringAfterLast('.', "").uppercase().ifBlank { "AUDIO" }
    val sizeText = book.sizeBytes?.let { FileSizeFormatter.format(it) } ?: "Unknown"
    val accountSummary = when {
        account != null && account.username.isNotBlank() -> "${account.name} (${account.username})"
        account != null -> account.name
        else -> WebDavAccount.DEFAULT_PRIMARY_NAME
    }
    val hostText = account?.hostLabel?.takeIf { it.isNotBlank() }
    val progressSummary = when {
        progress == null || (progress.positionMs <= 0L && progress.durationMs <= 0L) -> "Not started"
        progress.durationMs > 0L -> {
            val pct = ((progress.positionMs.toFloat() / progress.durationMs.toFloat()) * 100f)
                .toInt()
                .coerceIn(0, 100)
            val speed = PlaybackSpeedConfig.formatSpeed(progress.playbackSpeed)
            "${TimeFormatter.formatMs(progress.positionMs)} / ${TimeFormatter.formatMs(progress.durationMs)} ($pct%) · $speed"
        }
        else -> "${TimeFormatter.formatMs(progress.positionMs)} · ${PlaybackSpeedConfig.formatSpeed(progress.playbackSpeed)}"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Properties") },
        text = {
            Column(
                modifier = Modifier.widthIn(min = 340.dp, max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DesktopPropertyRow("Title", displayTitle)
                DesktopPropertyRow("File", book.name)
                DesktopPropertyRow(
                    "Account",
                    if (hostText != null) "$accountSummary\n$hostText" else accountSummary
                )
                DesktopPropertyRow("Path", book.relativePath.ifBlank { "/" })
                DesktopPropertyRow("Format & Size", "$formatExt · $sizeText")
                DesktopPropertyRow(
                    "Local copy",
                    if (downloadedRecord != null) {
                        "Downloaded (${FileSizeFormatter.format(downloadedRecord.sizeBytes)}) · Plays offline\n${downloadedRecord.localLocation}"
                    } else {
                        "Streaming from WebDAV"
                    }
                )
                DesktopPropertyRow("Progress", progressSummary)
                if (chapterCount != null && chapterCount > 0) {
                    DesktopPropertyRow("Chapters", "$chapterCount chapters")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun DesktopPropertyRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = MaterialTheme.colorScheme.onSurface
        )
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
