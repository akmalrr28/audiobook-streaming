package com.example.audiobookstreamer.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.download.DownloadProgress
import com.example.audiobookstreamer.data.download.DownloadStatus
import com.example.audiobookstreamer.data.download.DownloadedBookRecord
import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.data.webdav.UploadProgress
import com.example.audiobookstreamer.data.webdav.UploadStatus
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.BookCoverThumbnail
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter
import com.example.audiobookstreamer.ui.theme.EditorialSerifFontFamily
import com.example.audiobookstreamer.ui.theme.LocalIsDarkTheme
import com.example.audiobookstreamer.ui.theme.editorialBookTitleStyle
import com.example.audiobookstreamer.ui.theme.tabular

/**
 * Distilled flat .m4b audiobook library with local-only custom collections and inline multi-select.
 * WebDAV folders are scanned transparently in the background and never clutter the UI.
 */
@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    onOpenBook: (WebDavItem) -> Unit,
    onResumeLastPlayed: (BookProgressEntity) -> Unit,
    onSelectCollection: (Long?) -> Unit,
    onStartCreateCollection: () -> Unit,
    onStartEditCollection: (Long) -> Unit,
    onLongPressBook: (String) -> Unit,
    onToggleBookSelection: (String) -> Unit,
    onExitSelectionMode: () -> Unit,
    onRenameCollection: (Long, String) -> Unit,
    onDeleteCollection: (Long) -> Unit,
    onAddBookToCollection: (String) -> Unit = {},
    onRemoveBookFromCollection: (Long, String) -> Unit = { _, _ -> },
    onResetBookProgress: (String) -> Unit = {},
    onMarkBookAsFinished: (WebDavItem) -> Unit = {},
    onLoadBookProperties: (String) -> Unit = {},
    onDownloadBook: (WebDavItem) -> Unit = {},
    onCancelBookDownload: (String) -> Unit = {},
    onDeleteLocalDownload: (String) -> Unit = {},
    activeUploads: List<UploadProgress> = emptyList(),
    onCancelUpload: (String) -> Unit = {},
    onDismissFailedUpload: (String) -> Unit = {},
    onDeleteBookFromWebDav: (book: WebDavItem, alsoDeleteLocal: Boolean) -> Unit = { _, _ -> },
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    bottomContentPadding: Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    var renamingCollection by remember { mutableStateOf<BookCollection?>(null) }
    var deletingCollection by remember { mutableStateOf<BookCollection?>(null) }
    var propertiesBook by remember { mutableStateOf<WebDavItem?>(null) }
    var resettingProgressBook by remember { mutableStateOf<WebDavItem?>(null) }
    var removingDownloadBook by remember { mutableStateOf<WebDavItem?>(null) }
    var deletingWebDavBook by remember { mutableStateOf<WebDavItem?>(null) }
    var alsoDeleteLocalOnWebDavDelete by remember { mutableStateOf(false) }

    BackHandler(enabled = uiState.isSelectionMode) {
        onExitSelectionMode()
    }
    BackHandler(enabled = !uiState.isSelectionMode && uiState.selectedCollectionId != null) {
        onSelectCollection(null)
    }

    val lastPlayed = uiState.lastPlayedBook
    val visibleBooks = uiState.visibleBooks
    val activeCollection = uiState.activeCollection
    val haptic = LocalHapticFeedback.current

    Column(modifier = modifier.fillMaxSize()) {
        if (uiState.isLoading && uiState.allBooks.isNotEmpty()) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }

        when {
            uiState.errorType == LibraryErrorType.MISSING_CREDENTIALS -> {
                LibraryWelcomeSetupState(
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.fillMaxSize()
                )
            }

            uiState.isLoading && uiState.allBooks.isEmpty() -> {
                if (lastPlayed != null) {
                    ResumeHeroCard(
                        book = lastPlayed,
                        chapterLabel = uiState.lastPlayedChapterLabel,
                        coverPath = uiState.coverPathsByBookId[lastPlayed.bookId],
                        onResume = { onResumeLastPlayed(lastPlayed) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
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
                            text = "Scanning your library…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            uiState.errorMessage != null && uiState.allBooks.isEmpty() -> {
                if (lastPlayed != null) {
                    ResumeHeroCard(
                        book = lastPlayed,
                        chapterLabel = uiState.lastPlayedChapterLabel,
                        coverPath = uiState.coverPathsByBookId[lastPlayed.bookId],
                        onResume = { onResumeLastPlayed(lastPlayed) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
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

            uiState.allBooks.isEmpty() -> {
                if (lastPlayed != null) {
                    ResumeHeroCard(
                        book = lastPlayed,
                        chapterLabel = uiState.lastPlayedChapterLabel,
                        coverPath = uiState.coverPathsByBookId[lastPlayed.bookId],
                        onResume = { onResumeLastPlayed(lastPlayed) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
                LibraryEmptyState(
                    title = "No audiobooks found",
                    subtitle = "No supported audiobooks (.m4b, .m4a, .mp4, .mp3) were found in your WebDAV storage.",
                    actionLabel = "Refresh",
                    onAction = onRefresh,
                    modifier = Modifier.fillMaxSize()
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomContentPadding)
                ) {
                    // Smoothly collapse/expand non-selection header chrome so book rows glide
                    // into place instead of snapping upward under the user's finger on long-press.
                    item(key = "library_top_chrome") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AnimatedVisibility(
                                visible = !uiState.isSelectionMode,
                                enter = expandVertically(
                                    animationSpec = tween(220, easing = FastOutSlowInEasing)
                                ) + fadeIn(tween(180)),
                                exit = shrinkVertically(
                                    animationSpec = tween(190, easing = FastOutSlowInEasing)
                                ) + fadeOut(tween(120))
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    val bannerError = uiState.errorMessage ?: uiState.partialAccountWarning
                                    if (bannerError != null) {
                                        SyncErrorInlineBanner(
                                            message = bannerError,
                                            onRetry = onRefresh,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                        )
                                    }

                                    if (activeUploads.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            activeUploads.forEach { upload ->
                                                ActiveUploadCard(
                                                    upload = upload,
                                                    onCancel = { onCancelUpload(upload.uploadId) },
                                                    onDismissFailed = { onDismissFailedUpload(upload.uploadId) }
                                                )
                                            }
                                        }
                                    }

                                    if (activeCollection == null && lastPlayed != null) {
                                        ResumeHeroCard(
                                            book = lastPlayed,
                                            chapterLabel = uiState.lastPlayedChapterLabel,
                                            coverPath = uiState.coverPathsByBookId[lastPlayed.bookId],
                                            onResume = { onResumeLastPlayed(lastPlayed) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)
                                        )
                                    }

                                    CollectionFilterRow(
                                        collections = uiState.collections,
                                        selectedCollectionId = uiState.selectedCollectionId,
                                        countForCollection = uiState::visibleCountFor,
                                        onSelectCollection = onSelectCollection,
                                        onCreateCollection = onStartCreateCollection,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                                    )

                                    if (activeCollection != null) {
                                        CollectionActionStrip(
                                            bookCount = visibleBooks.size,
                                            onEditBooks = { onStartEditCollection(activeCollection.id) },
                                            onRename = { renamingCollection = activeCollection },
                                            onDelete = { deletingCollection = activeCollection }
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = uiState.isSelectionMode,
                                enter = expandVertically(
                                    animationSpec = tween(200, easing = FastOutSlowInEasing)
                                ) + fadeIn(tween(180)),
                                exit = shrinkVertically(
                                    animationSpec = tween(150, easing = FastOutSlowInEasing)
                                ) + fadeOut(tween(110))
                            ) {
                                val hintText = when (uiState.selectionPurpose) {
                                    SelectionPurpose.EDIT_COLLECTION -> {
                                        val editingName = uiState.collections
                                            .firstOrNull { it.id == uiState.editingCollectionId }
                                            ?.name
                                        if (editingName != null) {
                                            "Choose audiobooks for \"$editingName\"."
                                        } else {
                                            "Choose audiobooks for this collection."
                                        }
                                    }
                                    SelectionPurpose.CREATE_COLLECTION ->
                                        "Select audiobooks to group into a new collection."
                                    SelectionPurpose.ADD_TO_COLLECTION ->
                                        "Select audiobooks to add to a collection."
                                    SelectionPurpose.NONE -> ""
                                }
                                if (hintText.isNotEmpty()) {
                                    Text(
                                        text = hintText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (visibleBooks.isEmpty() && activeCollection != null && !uiState.isSelectionMode) {
                        item(key = "empty_collection") {
                            LibraryEmptyState(
                                title = "No audiobooks in \"${activeCollection.name}\"",
                                subtitle = "Pick books from your library to organize them here.",
                                actionLabel = "Select audiobooks",
                                onAction = { onStartEditCollection(activeCollection.id) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 48.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = visibleBooks,
                            key = { _, book -> book.bookId }
                        ) { index, book ->
                            Column(
                                modifier = Modifier.animateItem(
                                    fadeInSpec = tween(180),
                                    placementSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        dampingRatio = Spring.DampingRatioNoBouncy
                                    ),
                                    fadeOutSpec = tween(130)
                                )
                            ) {
                                val bookProgress = uiState.progressByBookId[book.bookId]
                                val downloadedRecord = uiState.downloadedBooksById[book.bookId]
                                val activeDownload = uiState.activeDownloadsById[book.bookId]
                                AudiobookRow(
                                    item = book,
                                    progress = bookProgress,
                                    coverPath = uiState.coverPathsByBookId[book.bookId],
                                    downloadedRecord = downloadedRecord,
                                    activeDownload = activeDownload,
                                    isSelectionMode = uiState.isSelectionMode,
                                    isSelected = book.bookId in uiState.selectedBookIds,
                                    activeCollectionName = activeCollection?.name,
                                    onClick = {
                                        if (uiState.isSelectionMode) {
                                            onToggleBookSelection(book.bookId)
                                        } else {
                                            onOpenBook(book)
                                        }
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (uiState.isSelectionMode) {
                                            onToggleBookSelection(book.bookId)
                                        } else {
                                            onLongPressBook(book.bookId)
                                        }
                                    },
                                    onOpenProperties = {
                                        onLoadBookProperties(book.bookId)
                                        propertiesBook = book
                                    },
                                    onDownloadBook = { onDownloadBook(book) },
                                    onCancelDownload = { onCancelBookDownload(book.bookId) },
                                    onRemoveLocalDownload = { removingDownloadBook = book },
                                    onDeleteFromWebDav = {
                                        alsoDeleteLocalOnWebDavDelete = false
                                        deletingWebDavBook = book
                                    },
                                    onAddToCollection = { onAddBookToCollection(book.bookId) },
                                    onRemoveFromCollection = activeCollection?.let { col ->
                                        { onRemoveBookFromCollection(col.id, book.bookId) }
                                    },
                                    onMarkAsFinished = { onMarkBookAsFinished(book) },
                                    onResetProgress = { resettingProgressBook = book }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renamingCollection?.let { collection ->
        CollectionNameDialog(
            title = "Rename collection",
            confirmLabel = "Rename",
            initialName = collection.name,
            onDismiss = { renamingCollection = null },
            onConfirm = { updatedName ->
                onRenameCollection(collection.id, updatedName)
                renamingCollection = null
            }
        )
    }

    deletingCollection?.let { collection ->
        DeleteCollectionDialog(
            collectionName = collection.name,
            onDismiss = { deletingCollection = null },
            onConfirmDelete = {
                onDeleteCollection(collection.id)
                deletingCollection = null
            }
        )
    }

    propertiesBook?.let { book ->
        BookPropertiesDialog(
            book = book,
            account = uiState.accountsById[book.accountId],
            progress = uiState.progressByBookId[book.bookId],
            chapterCount = uiState.chapterCountByBookId[book.bookId],
            downloadedRecord = uiState.downloadedBooksById[book.bookId],
            onDismiss = { propertiesBook = null }
        )
    }

    removingDownloadBook?.let { book ->
        AlertDialog(
            onDismissRequest = { removingDownloadBook = null },
            title = { Text("Remove local download?") },
            text = {
                Text(
                    "Deletes only the downloaded copy of \"${BookTitleFormatter.format(book.name)}\" on this device. Your original file on WebDAV is never deleted.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteLocalDownload(book.bookId)
                        removingDownloadBook = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { removingDownloadBook = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deletingWebDavBook?.let { book ->
        val accountName = uiState.accountsById[book.accountId]?.name ?: WebDavAccount.DEFAULT_PRIMARY_NAME
        val hasLocalCopy = book.bookId in uiState.downloadedBooksById
        AlertDialog(
            onDismissRequest = { deletingWebDavBook = null },
            title = { Text("Delete from WebDAV?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Permanently delete \"${BookTitleFormatter.format(book.name)}\" from $accountName? This cannot be undone.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (hasLocalCopy) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { alsoDeleteLocalOnWebDavDelete = !alsoDeleteLocalOnWebDavDelete }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Checkbox(
                                checked = alsoDeleteLocalOnWebDavDelete,
                                onCheckedChange = { alsoDeleteLocalOnWebDavDelete = it }
                            )
                            Text(
                                text = "Also remove local copy from this device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteBookFromWebDav(book, alsoDeleteLocalOnWebDavDelete)
                        deletingWebDavBook = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingWebDavBook = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    resettingProgressBook?.let { book ->
        AlertDialog(
            onDismissRequest = { resettingProgressBook = null },
            title = { Text("Reset progress?") },
            text = {
                Text(
                    "Start \"${BookTitleFormatter.format(book.name)}\" back from 00:00?",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onResetBookProgress(book.bookId)
                        resettingProgressBook = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { resettingProgressBook = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun CollectionFilterRow(
    collections: List<BookCollection>,
    selectedCollectionId: Long?,
    countForCollection: (BookCollection) -> Int,
    onSelectCollection: (Long?) -> Unit,
    onCreateCollection: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "chip_all") {
            FilterChip(
                selected = selectedCollectionId == null,
                onClick = { onSelectCollection(null) },
                label = {
                    Text(
                        text = "All",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
        items(collections, key = { it.id }) { collection ->
            val count = countForCollection(collection)
            val label = if (count > 0) "${collection.name} ($count)" else collection.name
            FilterChip(
                selected = selectedCollectionId == collection.id,
                onClick = { onSelectCollection(collection.id) },
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp)
                    )
                }
            )
        }
        item(key = "chip_new_collection") {
            AssistChip(
                onClick = onCreateCollection,
                leadingIcon = {
                    Icon(
                        imageVector = AppIcons.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                label = {
                    Text(
                        text = "Collection",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

@Composable
private fun CollectionActionStrip(
    bookCount: Int,
    onEditBooks: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val countLabel = if (bookCount == 1) "1 audiobook" else "$bookCount audiobooks"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = countLabel,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onEditBooks,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Edit books")
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.MoreVert,
                        contentDescription = "Collection options"
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Delete",
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AudiobookRow(
    item: WebDavItem,
    progress: BookProgressEntity?,
    coverPath: String?,
    downloadedRecord: DownloadedBookRecord?,
    activeDownload: DownloadProgress?,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    activeCollectionName: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpenProperties: () -> Unit,
    onDownloadBook: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveLocalDownload: () -> Unit,
    onDeleteFromWebDav: () -> Unit,
    onAddToCollection: () -> Unit,
    onRemoveFromCollection: (() -> Unit)?,
    onMarkAsFinished: () -> Unit,
    onResetProgress: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val displayTitle = BookTitleFormatter.format(item.name)
    val hasProgress = progress != null && progress.positionMs > 0L
    val progressFraction = if (hasProgress && progress.durationMs > 0L) {
        ResumePositionCalculator.computeProgressFraction(progress.positionMs, progress.durationMs)
    } else {
        null
    }

    val rowBackground by animateColorAsState(
        targetValue = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "rowSelectionBackground"
    )
    val percentInt = progressFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val isDark = LocalIsDarkTheme.current

    // Constant horizontal geometry (68dp cover slot, 16dp gap, unified right content block)
    // prevents any text/progress horizontal jump when morphing into or out of selection mode.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(rowBackground)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(start = 10.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SelectionCoverBadge(
            coverPath = coverPath,
            title = displayTitle,
            isSelectionMode = isSelectionMode,
            isSelected = isSelected
        )

        Box(modifier = Modifier.weight(1f)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = EditorialSerifFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.5.sp,
                        lineHeight = 23.sp,
                        letterSpacing = if (isDark) (-0.05).sp else (-0.15).sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 28.dp)
                )

                val metaParts = buildList {
                    if (progress != null && progress.positionMs > 0L) {
                        add(TimeFormatter.formatMs(progress.positionMs))
                    }
                    val sizeLabel = FileSizeFormatter.format(item.sizeBytes)
                    if (sizeLabel.isNotEmpty()) add(sizeLabel)
                }
                if (metaParts.isNotEmpty() || percentInt != null || downloadedRecord != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        if (downloadedRecord != null) {
                            OfflineBadge(isDark = isDark)
                        }
                        Text(
                            text = metaParts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (percentInt != null) {
                            Text(
                                text = "$percentInt%",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold
                                ).tabular(),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }

                if (activeDownload != null && activeDownload.status == DownloadStatus.DOWNLOADING) {
                    val dlPct = (activeDownload.progressFraction * 100f).toInt().coerceIn(0, 100)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (activeDownload.totalBytes > 0L) {
                                "Downloading $dlPct% · ${FileSizeFormatter.format(activeDownload.downloadedBytes)} / ${FileSizeFormatter.format(activeDownload.totalBytes)}"
                            } else {
                                "Downloading ${FileSizeFormatter.format(activeDownload.downloadedBytes)}..."
                            },
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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
                } else if (activeDownload != null && activeDownload.status == DownloadStatus.FAILED) {
                    Text(
                        text = activeDownload.errorMessage ?: "Download failed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (progressFraction != null) {
                    LinearProgressIndicator(
                        progress = { progressFraction },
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
            }

            // Anchored inline with the first title line so metadata and progress bar span the
            // full content width while preserving an unclipped 48x48dp Android touch target.
            androidx.compose.animation.AnimatedVisibility(
                visible = !isSelectionMode,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(100)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 16.dp, y = (-14).dp)
            ) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.MoreVert,
                            contentDescription = "Book options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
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
                                    text = { Text("Remove local download", color = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        menuExpanded = false
                                        onRemoveLocalDownload()
                                    }
                                )
                            }
                            else -> {
                                DropdownMenuItem(
                                    text = { Text("Download to device") },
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
                                onAddToCollection()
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
                        if (hasProgress) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Reset progress",
                                        color = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onResetProgress()
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Delete from WebDAV",
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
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
}

@Composable
private fun OfflineBadge(
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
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
            modifier = Modifier.padding(start = 6.dp, end = 7.5.dp, top = 2.dp, bottom = 2.dp)
        ) {
            Icon(
                imageVector = AppIcons.OfflineReady,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(11.5.dp)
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
private fun ActiveUploadCard(
    upload: UploadProgress,
    onCancel: () -> Unit,
    onDismissFailed: () -> Unit
) {
    val cleanTitle = BookTitleFormatter.format(upload.fileName)
    val isFailed = upload.status == UploadStatus.FAILED
    val pct = (upload.progressFraction * 100f).toInt().coerceIn(0, 100)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isFailed) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFailed) "Upload failed · $cleanTitle" else "Uploading $cleanTitle",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isFailed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isFailed) {
                            upload.errorMessage ?: "Upload failed."
                        } else if (upload.totalBytes > 0L) {
                            "To ${upload.accountName} · $pct% (${FileSizeFormatter.format(upload.uploadedBytes)} / ${FileSizeFormatter.format(upload.totalBytes)})"
                        } else {
                            "To ${upload.accountName} · ${FileSizeFormatter.format(upload.uploadedBytes)}"
                        },
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = if (isFailed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = if (isFailed) onDismissFailed else onCancel) {
                    Text(if (isFailed) "Dismiss" else "Cancel")
                }
            }
            if (!isFailed) {
                LinearProgressIndicator(
                    progress = { upload.progressFraction },
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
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
private fun BookPropertiesDialog(
    book: WebDavItem,
    account: WebDavAccount?,
    progress: BookProgressEntity?,
    chapterCount: Int?,
    downloadedRecord: DownloadedBookRecord?,
    onDismiss: () -> Unit
) {
    val displayTitle = BookTitleFormatter.format(book.name)
    val formatExt = book.name.substringAfterLast('.', "").uppercase().ifBlank { "AUDIO" }
    val sizeText = FileSizeFormatter.format(book.sizeBytes).ifBlank { "Unknown" }
    val accountSummary = when {
        account != null && account.username.isNotBlank() -> "${account.name} (${account.username})"
        account != null -> account.name
        else -> WebDavAccount.DEFAULT_PRIMARY_NAME
    }
    val hostText = account?.hostLabel?.takeIf { it.isNotBlank() }
    val progressSummary = when {
        progress == null || (progress.positionMs <= 0L && progress.durationMs <= 0L) -> "Not started"
        progress.durationMs > 0L -> {
            val pct = (ResumePositionCalculator.computeProgressFraction(progress.positionMs, progress.durationMs) * 100)
                .toInt()
                .coerceIn(0, 100)
            val speed = PlaybackSpeedConfig.formatSpeed(progress.playbackSpeed)
            "${TimeFormatter.formatMs(progress.positionMs)} / ${TimeFormatter.formatMs(progress.durationMs)} ($pct%) · $speed"
        }
        else -> "${TimeFormatter.formatMs(progress.positionMs)} · ${PlaybackSpeedConfig.formatSpeed(progress.playbackSpeed)}"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Properties",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PropertyDetailRow(label = "Title", value = displayTitle)
                PropertyDetailRow(label = "File", value = book.name)
                PropertyDetailRow(
                    label = "Account",
                    value = if (hostText != null) "$accountSummary\n$hostText" else accountSummary
                )
                PropertyDetailRow(
                    label = "Path",
                    value = book.relativePath.ifBlank { "/" }
                )
                PropertyDetailRow(label = "Format & Size", value = "$formatExt · $sizeText")
                PropertyDetailRow(
                    label = "Local copy",
                    value = if (downloadedRecord != null) {
                        "Downloaded (${FileSizeFormatter.format(downloadedRecord.sizeBytes)}) · Plays offline"
                    } else {
                        "Streaming from WebDAV"
                    }
                )
                PropertyDetailRow(label = "Progress", value = progressSummary)
                if (chapterCount != null && chapterCount > 0) {
                    PropertyDetailRow(label = "Chapters", value = "$chapterCount chapters")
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
private fun PropertyDetailRow(
    label: String,
    value: String
) {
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

/**
 * Tactile 68dp borderless audiobook cover art with soft elevation that morphs smoothly
 * in place during multi-select mode.
 */
@Composable
private fun SelectionCoverBadge(
    coverPath: String?,
    title: String,
    isSelectionMode: Boolean,
    isSelected: Boolean
) {
    val coverScale by animateFloatAsState(
        targetValue = if (isSelectionMode && !isSelected) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "coverSelectionScale"
    )
    val scrimColor by animateColorAsState(
        targetValue = when {
            !isSelectionMode -> Color.Transparent
            isSelected -> Color.Black.copy(alpha = 0.34f)
            else -> Color.Black.copy(alpha = 0.20f)
        },
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "coverSelectionScrim"
    )

    Box(
        modifier = Modifier
            .size(68.dp)
            .graphicsLayer {
                scaleX = coverScale
                scaleY = coverScale
            },
        contentAlignment = Alignment.Center
    ) {
        BookCoverThumbnail(
            coverPath = coverPath,
            contentDescription = title,
            size = 68.dp,
            cornerRadius = 12.dp,
            fallbackIconSize = 26.dp,
            shadowElevation = if (isSelectionMode && isSelected) 2.dp else 5.dp
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(12.dp))
                .background(scrimColor),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = isSelectionMode,
                enter = fadeIn(tween(150)) + scaleIn(tween(170, easing = FastOutSlowInEasing), initialScale = 0.72f),
                exit = fadeOut(tween(110)) + scaleOut(tween(120), targetScale = 0.76f)
            ) {
                val indicatorBg by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Black.copy(alpha = 0.35f)
                    },
                    animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing),
                    label = "selectionIndicatorBg"
                )
                Surface(
                    color = indicatorBg,
                    shape = RoundedCornerShape(14.dp),
                    border = if (isSelected) null else BorderStroke(1.75.dp, Color.White.copy(alpha = 0.9f)),
                    modifier = Modifier.size(26.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AnimatedContent(
                            targetState = isSelected,
                            transitionSpec = {
                                (fadeIn(tween(140)) + scaleIn(tween(150), initialScale = 0.7f))
                                    .togetherWith(fadeOut(tween(90)))
                            },
                            label = "selectionCheckIcon"
                        ) { checked ->
                            if (checked) {
                                Icon(
                                    imageVector = AppIcons.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Spacer(modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResumeHeroCard(
    book: BookProgressEntity,
    chapterLabel: String?,
    coverPath: String?,
    onResume: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayTitle = BookTitleFormatter.format(book.title)
    val fraction = ResumePositionCalculator.computeProgressFraction(book.positionMs, book.durationMs)
    val percentInt = (fraction * 100).toInt().coerceIn(0, 100)
    val timeSummary = if (book.durationMs > 0L) {
        "${TimeFormatter.formatMs(book.positionMs)} / ${TimeFormatter.formatMs(book.durationMs)}"
    } else {
        TimeFormatter.formatMs(book.positionMs)
    }

    val cardShape = RoundedCornerShape(22.dp)
    val gradientBrush = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )

    Surface(
        shape = cardShape,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
        ),
        shadowElevation = 4.dp,
        modifier = modifier
            .clip(cardShape)
            .clickable(onClick = onResume)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradientBrush)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Editorial eyebrow + tabular percentage badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "CONTINUE LISTENING",
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 0.9.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                )
                if (book.durationMs > 0L) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "$percentInt%",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ).tabular(),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // Hero cover + book title, active chapter, and elapsed time
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                BookCoverThumbnail(
                    coverPath = coverPath,
                    contentDescription = displayTitle,
                    size = 90.dp,
                    cornerRadius = 14.dp,
                    fallbackContainerColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
                    fallbackIconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    fallbackIconSize = 32.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f)
                    ),
                    shadowElevation = 6.dp
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = displayTitle,
                        style = editorialBookTitleStyle(LocalIsDarkTheme.current),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!chapterLabel.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Chapters,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = chapterLabel,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = FontWeight.Medium
                                ).tabular(),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = timeSummary,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Bottom footer: progress bar + tactile Resume pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (book.durationMs > 0L) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                        trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f),
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                Button(
                    onClick = onResume,
                    shape = RoundedCornerShape(22.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Play,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Resume")
                }
            }
        }
    }
}

@Composable
private fun SyncErrorInlineBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Retry",
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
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
                    text = "Sign in to Koofr, Nextcloud, or any WebDAV server to stream your DRM-free audiobooks without filling your phone storage.",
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
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}
