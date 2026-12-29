package com.example.audiobookstreamer.desktop.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.download.DownloadProgress
import com.example.audiobookstreamer.data.download.DownloadedBookRecord
import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.update.AppUpdateState
import com.example.audiobookstreamer.data.update.ReleaseInfo
import com.example.audiobookstreamer.data.webdav.UploadProgress
import com.example.audiobookstreamer.data.webdav.WebDavStorageQuota
import com.example.audiobookstreamer.desktop.ui.common.DesktopIcons
import com.example.audiobookstreamer.desktop.ui.common.handPointer
import com.example.audiobookstreamer.desktop.ui.library.DesktopLibraryScreen
import com.example.audiobookstreamer.desktop.ui.player.DesktopChaptersPanel
import com.example.audiobookstreamer.desktop.ui.player.DesktopPlayerDock
import com.example.audiobookstreamer.desktop.ui.settings.DesktopSettingsScreen
import com.example.audiobookstreamer.desktop.ui.theme.DesktopEditorialSerifFontFamily
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.desktop.ui.update.DesktopUpdateDialog
import com.example.audiobookstreamer.desktop.ui.upload.DesktopUploadDialog
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.ui.theme.AppTheme
import java.io.File

enum class DesktopDestination { LIBRARY, SETTINGS }

/**
 * 3-region Windows Desktop shell:
 * - Left navigation & collections sidebar (`228dp`)
 * - Center Library or Settings workspace
 * - Toggleable Right Now Playing / Chapters panel (`320dp`)
 * - Persistent Bottom Now Playing dock (`92dp`)
 */
@Composable
fun DesktopAppShell(
    destination: DesktopDestination,
    selectedCollectionId: Long?,
    searchQuery: String,
    searchFocusRequester: FocusRequester,
    chaptersPanelOpen: Boolean,
    settings: WebDavSettings,
    allBooks: List<WebDavItem>,
    collections: List<BookCollection>,
    lastPlayedBook: BookProgress?,
    progressByBookId: Map<String, BookProgress>,
    coverPathsByBookId: Map<String, String>,
    chapterCountByBookId: Map<String, Int>,
    downloadedBooksById: Map<String, DownloadedBookRecord> = emptyMap(),
    activeDownloadsById: Map<String, DownloadProgress> = emptyMap(),
    downloadDirectoryPath: String = "",
    hasCustomDownloadDirectory: Boolean = false,
    playerState: PlayerUiState,
    volumePercent: Int,
    isMuted: Boolean,
    cacheUsedBytes: Long,
    syncStatusText: String,
    isLibraryLoading: Boolean,
    libraryErrorMessage: String?,
    isTestingConnection: Boolean,
    testConnectionMessage: String?,
    testConnectionSucceeded: Boolean?,
    onSelectDestination: (DesktopDestination) -> Unit,
    onSelectCollection: (Long?) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRefreshLibrary: () -> Unit,
    onOpenBook: (WebDavItem) -> Unit,
    onResumeLastPlayed: (BookProgress) -> Unit,
    onCreateCollection: (String, Collection<String>) -> Unit,
    onRenameCollection: (Long, String) -> Unit,
    onDeleteCollection: (Long) -> Unit,
    onAddBookToCollection: (bookId: String, collectionId: Long) -> Unit,
    onRemoveBookFromCollection: (bookId: String, collectionId: Long) -> Unit,
    onMarkBookAsFinished: (WebDavItem) -> Unit,
    onResetBookProgress: (String) -> Unit,
    onLoadBookProperties: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleChaptersPanel: () -> Unit,
    onUpsertAccount: (WebDavAccount) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onSetPrimaryAccount: (String) -> Unit,
    onSetAccountEnabled: (String, Boolean) -> Unit,
    onTestConnection: (String, String, String) -> Unit,
    onClearTestConnectionState: () -> Unit,
    onMaxCacheMbChange: (Int) -> Unit,
    onClearCache: () -> Unit,
    onPauseRewindChange: (Int) -> Unit,
    onSkipBackChange: (Int) -> Unit,
    onSkipForwardChange: (Int) -> Unit,
    onThemeChange: (AppTheme) -> Unit,
    onProgressSyncChange: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    updateState: AppUpdateState = AppUpdateState.Idle,
    currentAppVersion: String = "1.2.0",
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdateNotice: () -> Unit = {},
    onStartUpdateDownload: (ReleaseInfo) -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onInstallUpdateAndExit: (String) -> Unit = {},
    onSkipUpdateVersion: (ReleaseInfo) -> Unit = {},
    onDismissUpdateNotice: () -> Unit = {},
    onDownloadBook: (WebDavItem) -> Unit = {},
    onCancelBookDownload: (String) -> Unit = {},
    onDeleteLocalDownload: (String) -> Unit = {},
    onRevealLocalDownload: (String) -> Unit = {},
    onChooseDownloadDirectory: () -> Unit = {},
    onOpenDownloadDirectory: () -> Unit = {},
    onResetDownloadDirectory: () -> Unit = {},
    pendingUploadFile: File? = null,
    activeUploads: List<UploadProgress> = emptyList(),
    uploadQuotasByAccountId: Map<String, WebDavStorageQuota> = emptyMap(),
    uploadFoldersByAccountId: Map<String, List<String>> = emptyMap(),
    onPickLocalAudiobookForUpload: () -> Unit = {},
    onConfirmUploadAudiobook: (WebDavAccount, String) -> Unit = { _, _ -> },
    onDismissUploadDialog: () -> Unit = {},
    onCancelUpload: (String) -> Unit = {},
    onDismissFailedUpload: (String) -> Unit = {},
    onDeleteBookFromWebDav: (WebDavItem, Boolean) -> Unit = { _, _ -> }
) {
    val activeCollection = remember(selectedCollectionId, collections) {
        selectedCollectionId?.let { id -> collections.firstOrNull { it.id == id } }
    }
    val visibleBooks = remember(allBooks, activeCollection) {
        if (activeCollection == null) allBooks
        else allBooks.filter { it.bookId in activeCollection.bookIds }
    }
    val accountsById = remember(settings.effectiveAccounts) {
        settings.effectiveAccounts.associate { it.id to it.copy(password = "") }
    }

    var showCreateCollectionDialog by remember { mutableStateOf(false) }
    var renameTargetCollection by remember { mutableStateOf<BookCollection?>(null) }
    var collectionNameInput by remember { mutableStateOf("") }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Upper 3-column workspace
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // 1. Left Sidebar
                Surface(
                    modifier = Modifier.width(228.dp).fillMaxHeight(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(modifier = Modifier.fillMaxHeight()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(horizontal = 12.dp, vertical = 18.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = DesktopIcons.Headphones,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = "Audiobook Streamer",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = DesktopEditorialSerifFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(Modifier.height(18.dp))

                            SidebarNavItem(
                                label = "All Books",
                                icon = if (destination == DesktopDestination.LIBRARY && selectedCollectionId == null) {
                                    DesktopIcons.LibraryFilled
                                } else {
                                    DesktopIcons.Library
                                },
                                badge = if (allBooks.isNotEmpty()) "${allBooks.size}" else null,
                                selected = destination == DesktopDestination.LIBRARY && selectedCollectionId == null,
                                onClick = {
                                    onSelectCollection(null)
                                    onSelectDestination(DesktopDestination.LIBRARY)
                                }
                            )

                            Spacer(Modifier.height(2.dp))

                            SidebarNavItem(
                                label = "Settings",
                                icon = DesktopIcons.Settings,
                                badge = null,
                                selected = destination == DesktopDestination.SETTINGS,
                                onClick = { onSelectDestination(DesktopDestination.SETTINGS) }
                            )

                            Spacer(Modifier.height(18.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            Spacer(Modifier.height(12.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "COLLECTIONS",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = {
                                        collectionNameInput = ""
                                        showCreateCollectionDialog = true
                                    },
                                    modifier = Modifier.size(26.dp).handPointer()
                                ) {
                                    Icon(
                                        DesktopIcons.Add,
                                        contentDescription = "New collection",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            Spacer(Modifier.height(6.dp))

                            if (collections.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "Group series or favorites into custom collections.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    items(collections, key = { it.id }) { collection ->
                                        var colMenuExpanded by remember { mutableStateOf(false) }
                                        val colInteraction = remember { MutableInteractionSource() }
                                        val colHovered by colInteraction.collectIsHoveredAsState()
                                        val selected = destination == DesktopDestination.LIBRARY && selectedCollectionId == collection.id
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .hoverable(colInteraction)
                                                .handPointer()
                                                .background(
                                                    when {
                                                        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                                        colHovered || colMenuExpanded -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                                                        else -> MaterialTheme.colorScheme.surfaceContainerLow
                                                    }
                                                )
                                                .clickable {
                                                    onSelectCollection(collection.id)
                                                    onSelectDestination(DesktopDestination.LIBRARY)
                                                }
                                                .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                DesktopIcons.Folder,
                                                contentDescription = null,
                                                tint = if (selected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = collection.name,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                                ),
                                                color = if (selected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "${collection.bookIds.size}",
                                                style = MaterialTheme.typography.labelSmall.tabular(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Box {
                                                IconButton(
                                                    onClick = { colMenuExpanded = true },
                                                    modifier = Modifier.size(22.dp).handPointer()
                                                ) {
                                                    Icon(
                                                        DesktopIcons.MoreVert,
                                                        contentDescription = "Collection menu",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                                            alpha = if (colHovered || colMenuExpanded) 0.95f else 0.55f
                                                        ),
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                                DropdownMenu(
                                                    expanded = colMenuExpanded,
                                                    onDismissRequest = { colMenuExpanded = false }
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text("Rename") },
                                                        onClick = {
                                                            colMenuExpanded = false
                                                            collectionNameInput = collection.name
                                                            renameTargetCollection = collection
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Delete") },
                                                        onClick = {
                                                            colMenuExpanded = false
                                                            onDeleteCollection(collection.id)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Subtle WebDAV Sync status pill at sidebar footer
                            if (settings.hasCredentials && settings.progressSyncEnabled) {
                                val syncInteraction = remember { MutableInteractionSource() }
                                val syncHovered by syncInteraction.collectIsHoveredAsState()
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .hoverable(syncInteraction)
                                        .handPointer()
                                        .background(
                                            if (syncHovered) MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                                            else MaterialTheme.colorScheme.surfaceContainerLow
                                        )
                                        .clickable(onClick = onSyncNow)
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        DesktopIcons.CloudSync,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = syncStatusText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Spacer(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        )
                    }
                }

                // 2. Center Main Canvas
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (destination) {
                        DesktopDestination.LIBRARY -> DesktopLibraryScreen(
                            allBooks = allBooks,
                            visibleBooks = visibleBooks,
                            accountsById = accountsById,
                            collections = collections,
                            activeCollection = activeCollection,
                            searchQuery = searchQuery,
                            searchFocusRequester = searchFocusRequester,
                            lastPlayedBook = lastPlayedBook,
                            progressByBookId = progressByBookId,
                            coverPathsByBookId = coverPathsByBookId,
                            chapterCountByBookId = chapterCountByBookId,
                            downloadedBooksById = downloadedBooksById,
                            activeDownloadsById = activeDownloadsById,
                            activeUploads = activeUploads,
                            activePlayingBookId = playerState.activeBookId,
                            hasCredentials = settings.hasCredentials,
                            isLoading = isLibraryLoading,
                            errorMessage = libraryErrorMessage,
                            onSearchQueryChange = onSearchQueryChange,
                            onRefresh = onRefreshLibrary,
                            onUploadLocalAudiobook = onPickLocalAudiobookForUpload,
                            onCancelUpload = onCancelUpload,
                            onDismissFailedUpload = onDismissFailedUpload,
                            onOpenSettings = { onSelectDestination(DesktopDestination.SETTINGS) },
                            onOpenBook = onOpenBook,
                            onResumeLastPlayed = onResumeLastPlayed,
                            onAddBookToCollection = onAddBookToCollection,
                            onRemoveBookFromCollection = onRemoveBookFromCollection,
                            onCreateCollectionWithBook = { name, bookId -> onCreateCollection(name, listOf(bookId)) },
                            onMarkBookAsFinished = onMarkBookAsFinished,
                            onResetBookProgress = onResetBookProgress,
                            onLoadBookProperties = onLoadBookProperties,
                            onDownloadBook = onDownloadBook,
                            onCancelBookDownload = onCancelBookDownload,
                            onDeleteLocalDownload = onDeleteLocalDownload,
                            onRevealLocalDownload = onRevealLocalDownload,
                            onDeleteBookFromWebDav = onDeleteBookFromWebDav
                        )
                        DesktopDestination.SETTINGS -> DesktopSettingsScreen(
                            settings = settings,
                            cacheUsedBytes = cacheUsedBytes,
                            syncStatusText = syncStatusText,
                            isTestingConnection = isTestingConnection,
                            testConnectionMessage = testConnectionMessage,
                            testConnectionSucceeded = testConnectionSucceeded,
                            onUpsertAccount = onUpsertAccount,
                            onDeleteAccount = onDeleteAccount,
                            onSetPrimaryAccount = onSetPrimaryAccount,
                            onSetAccountEnabled = onSetAccountEnabled,
                            onTestConnection = onTestConnection,
                            onClearTestConnectionState = onClearTestConnectionState,
                            onMaxCacheMbChange = onMaxCacheMbChange,
                            onClearCache = onClearCache,
                            onPauseRewindChange = onPauseRewindChange,
                            onSkipBackChange = onSkipBackChange,
                            onSkipForwardChange = onSkipForwardChange,
                            onThemeChange = onThemeChange,
                            onProgressSyncChange = onProgressSyncChange,
                            onSyncNow = onSyncNow,
                            updateState = updateState,
                            currentAppVersion = currentAppVersion,
                            onCheckForUpdates = onCheckForUpdates,
                            onOpenUpdateNotice = onOpenUpdateNotice,
                            onStartUpdateDownload = onStartUpdateDownload,
                            onInstallUpdateAndExit = onInstallUpdateAndExit,
                            downloadDirectoryPath = downloadDirectoryPath,
                            hasCustomDownloadDirectory = hasCustomDownloadDirectory,
                            downloadedBookCount = downloadedBooksById.size,
                            downloadedTotalBytes = downloadedBooksById.values.sumOf { it.sizeBytes },
                            onChooseDownloadDirectory = onChooseDownloadDirectory,
                            onOpenDownloadDirectory = onOpenDownloadDirectory,
                            onResetDownloadDirectory = onResetDownloadDirectory
                        )
                    }
                }

                // 3. Right Contextual Chapters Drawer
                AnimatedVisibility(visible = chaptersPanelOpen && playerState.activeBookId.isNotEmpty()) {
                    DesktopChaptersPanel(
                        playerState = playerState,
                        onSelectChapter = onSeekTo,
                        onClose = onToggleChaptersPanel
                    )
                }
            }

            // Persistent Bottom Now Playing Dock
            DesktopPlayerDock(
                playerState = playerState,
                skipBackSeconds = settings.skipBackSeconds,
                skipForwardSeconds = settings.skipForwardSeconds,
                volumePercent = volumePercent,
                isMuted = isMuted,
                chaptersPanelOpen = chaptersPanelOpen,
                onTogglePlayPause = onTogglePlayPause,
                onSeekTo = onSeekTo,
                onSkipBack = onSkipBack,
                onSkipForward = onSkipForward,
                onPreviousChapter = onPreviousChapter,
                onNextChapter = onNextChapter,
                onSpeedChange = onSpeedChange,
                onVolumeChange = onVolumeChange,
                onToggleMute = onToggleMute,
                onToggleChaptersPanel = onToggleChaptersPanel
            )
        }
    }

    if (showCreateCollectionDialog) {
        AlertDialog(
            onDismissRequest = { showCreateCollectionDialog = false },
            title = { Text("New Collection") },
            text = {
                OutlinedTextField(
                    value = collectionNameInput,
                    onValueChange = { collectionNameInput = it },
                    label = { Text("Collection name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (collectionNameInput.isNotBlank()) {
                            onCreateCollection(collectionNameInput.trim(), emptyList())
                            showCreateCollectionDialog = false
                        }
                    },
                    enabled = collectionNameInput.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateCollectionDialog = false }) { Text("Cancel") }
            }
        )
    }

    val renameTarget = renameTargetCollection
    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTargetCollection = null },
            title = { Text("Rename Collection") },
            text = {
                OutlinedTextField(
                    value = collectionNameInput,
                    onValueChange = { collectionNameInput = it },
                    label = { Text("Collection name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (collectionNameInput.isNotBlank()) {
                            onRenameCollection(renameTarget.id, collectionNameInput.trim())
                            renameTargetCollection = null
                        }
                    },
                    enabled = collectionNameInput.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetCollection = null }) { Text("Cancel") }
            }
        )
    }

    if (pendingUploadFile != null) {
        DesktopUploadDialog(
            file = pendingUploadFile,
            accounts = settings.effectiveAccounts,
            quotasByAccountId = uploadQuotasByAccountId,
            foldersByAccountId = uploadFoldersByAccountId,
            onConfirmUpload = onConfirmUploadAudiobook,
            onDismiss = onDismissUploadDialog
        )
    }

    DesktopUpdateDialog(
        updateState = updateState,
        currentVersionName = currentAppVersion,
        onStartDownload = onStartUpdateDownload,
        onCancelDownload = onCancelUpdateDownload,
        onInstallAndExit = onInstallUpdateAndExit,
        onSkipVersion = onSkipUpdateVersion,
        onDismiss = onDismissUpdateNotice
    )
}

@Composable
private fun SidebarNavItem(
    label: String,
    icon: ImageVector,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .hoverable(interactionSource)
            .handPointer()
            .background(
                when {
                    selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    isHovered -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (badge != null) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
