package com.example.audiobookstreamer.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.player.ChapterLoadState
import com.example.audiobookstreamer.player.ChapterNavigator
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.player.SeekerWindow
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.BookCoverThumbnail
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.ChapterLabelFormatter
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter
import com.example.audiobookstreamer.ui.theme.UiSansFontFamily
import com.example.audiobookstreamer.ui.theme.tabular

/**
 * Focused one-handed audiobook player with chapter-scoped seeker,
 * quick skip (-15s/+30s), chapter navigation, and playback speed control.
 */
@Composable
fun PlayerScreen(
    hasCredentials: Boolean,
    playerState: PlayerUiState,
    lastPlayedBook: BookProgressEntity?,
    onResumeLastPlayed: (BookProgressEntity) -> Unit,
    onRetry: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    skipBackSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_BACK_SEC,
    skipForwardSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_FORWARD_SEC,
    onSeekTo: (Long) -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPlaybackSpeedChange: (Float) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showChapterSheet by rememberSaveable { mutableStateOf(false) }
    var showSpeedSheet by rememberSaveable { mutableStateOf(false) }

    val hasActiveBook = playerState.activeBookTitle.isNotBlank()

    if (!hasActiveBook) {
        PlayerEmptyState(
            hasCredentials = hasCredentials,
            lastPlayedBook = lastPlayedBook,
            onResumeLastPlayed = onResumeLastPlayed,
            onOpenLibrary = onOpenLibrary,
            onOpenSettings = onOpenSettings,
            modifier = modifier
        )
        return
    }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var scrubWindow by remember { mutableStateOf<SeekerWindow?>(null) }

    val liveWindow = remember(
        playerState.chapters,
        playerState.activeChapterIndex,
        playerState.durationMs
    ) {
        ChapterNavigator.resolveSeekerWindow(
            chapters = playerState.chapters,
            activeChapterIndex = playerState.activeChapterIndex,
            totalDurationMs = playerState.durationMs
        )
    }
    val activeWindow = if (isScrubbing) (scrubWindow ?: liveWindow) else liveWindow
    val bookCurrentMs = if (isScrubbing) {
        activeWindow.bookPositionForFraction(scrubFraction)
    } else {
        playerState.currentPositionMs
    }
    val displayWindowPositionMs = if (isScrubbing) {
        (bookCurrentMs - activeWindow.startMs).coerceAtLeast(0L)
    } else {
        activeWindow.positionInWindowMs(playerState.currentPositionMs)
    }
    val sliderValue = if (isScrubbing) {
        scrubFraction
    } else {
        activeWindow.fractionForBookPosition(playerState.currentPositionMs)
    }

    val cleanTitle = BookTitleFormatter.format(playerState.activeBookTitle)
    val canControlPlayback = playerState.status == PlaybackStatus.READY ||
        playerState.status == PlaybackStatus.BUFFERING ||
        playerState.status == PlaybackStatus.ENDED

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // Scale hero cover art generously while preserving one-handed thumb controls without scrolling.
        val heroCoverSize = when {
            maxHeight >= 640.dp -> 232.dp
            maxHeight >= 540.dp -> 196.dp
            else -> 148.dp
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top: Bold hero book cover, title, active chapter, and live status
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Spacer(modifier = Modifier.height(4.dp))

                BookCoverThumbnail(
                    coverPath = playerState.activeCoverPath,
                    contentDescription = cleanTitle,
                    size = heroCoverSize,
                    cornerRadius = 18.dp,
                    fallbackContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    fallbackIconTint = MaterialTheme.colorScheme.primary,
                    fallbackIconSize = 64.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    ),
                    shadowElevation = 10.dp
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = cleanTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

            val activeChapter = playerState.activeChapter
            when {
                activeChapter != null -> {
                    val idx = (playerState.activeChapterIndex ?: 0) + 1
                    val formattedChapter = remember(idx, playerState.chapters.size, activeChapter.title) {
                        ChapterLabelFormatter.format(
                            chapterNumber = idx,
                            totalChapters = playerState.chapters.size,
                            rawTitle = activeChapter.title
                        )
                    }
                    val distinctTitle = formattedChapter.distinctTitle
                    if (distinctTitle != null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = formattedChapter.positionLabel,
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = distinctTitle,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Medium
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = formattedChapter.positionLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Medium
                            ).tabular(),
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                playerState.chapterLoadState == ChapterLoadState.LOADING -> {
                    Text(
                        text = "Loading chapters...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                playerState.chapterLoadState == ChapterLoadState.UNAVAILABLE -> {
                    Text(
                        text = "No chapters found in this book",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            StatusPill(playerState = playerState)

            val errorMsg = playerState.errorMessage
            if (errorMsg != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRetry) {
                                Text("Retry")
                            }
                            if (!hasCredentials) {
                                OutlinedButton(onClick = onOpenSettings) {
                                    Text("Open Settings")
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Bottom thumb zone: Seeker, primary transport cluster, and utility actions
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val bufferedFraction = activeWindow.fractionForBookPosition(playerState.bufferedPositionMs)

            Column(modifier = Modifier.fillMaxWidth()) {
                BufferedSeeker(
                    value = sliderValue,
                    bufferedFraction = bufferedFraction,
                    onValueChange = { newValue ->
                        if (!isScrubbing) {
                            scrubWindow = liveWindow
                            isScrubbing = true
                        }
                        scrubFraction = newValue.coerceIn(0f, 1f)
                    },
                    onValueChangeFinished = {
                        val targetWindow = scrubWindow ?: liveWindow
                        if (targetWindow.durationMs > 0L) {
                            onSeekTo(targetWindow.bookPositionForFraction(scrubFraction))
                        }
                        isScrubbing = false
                        scrubWindow = null
                    },
                    enabled = activeWindow.durationMs > 0L,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = TimeFormatter.formatMs(displayWindowPositionMs),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    if (activeWindow.isChapterScoped && playerState.durationMs > 0L) {
                        Text(
                            text = "Total ${TimeFormatter.formatMs(bookCurrentMs)} / ${TimeFormatter.formatMs(playerState.durationMs)}",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    Text(
                        text = if (activeWindow.durationMs > 0L) {
                            TimeFormatter.formatMs(activeWindow.durationMs)
                        } else {
                            "--:--"
                        },
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            // Transport cluster: Prev chapter · -15s · Play/Pause · +30s · Next chapter
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onPreviousChapter,
                    enabled = playerState.hasPreviousChapter,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.SkipPrevious,
                        contentDescription = "Previous chapter",
                        modifier = Modifier.size(28.dp)
                    )
                }

                SkipIntervalButton(
                    icon = AppIcons.RewindArc,
                    secondsLabel = skipBackSeconds.toString(),
                    contentDescriptionText = "Rewind $skipBackSeconds seconds",
                    enabled = canControlPlayback,
                    onClick = onSkipBack
                )

                FilledIconButton(
                    onClick = onTogglePlayPause,
                    enabled = canControlPlayback,
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.size(68.dp)
                ) {
                    Icon(
                        imageVector = when {
                            playerState.isPlaying -> AppIcons.Pause
                            playerState.status == PlaybackStatus.ENDED -> AppIcons.Replay
                            else -> AppIcons.Play
                        },
                        contentDescription = when {
                            playerState.isPlaying -> "Pause"
                            playerState.status == PlaybackStatus.ENDED -> "Replay"
                            else -> "Play"
                        },
                        modifier = Modifier.size(34.dp)
                    )
                }

                SkipIntervalButton(
                    icon = AppIcons.ForwardArc,
                    secondsLabel = skipForwardSeconds.toString(),
                    contentDescriptionText = "Forward $skipForwardSeconds seconds",
                    enabled = canControlPlayback,
                    onClick = onSkipForward
                )

                IconButton(
                    onClick = onNextChapter,
                    enabled = playerState.hasNextChapter,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.SkipNext,
                        contentDescription = "Next chapter",
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            // Secondary action pills: Speed & Chapters
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilledTonalButton(
                    onClick = { showSpeedSheet = true },
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = AppIcons.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = PlaybackSpeedConfig.formatSpeed(playerState.playbackSpeed),
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (playerState.chapters.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = { showChapterSheet = true },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = AppIcons.Chapters,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Chapters (${playerState.chapters.size})",
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
    }

    if (showChapterSheet && playerState.chapters.isNotEmpty()) {
        ChapterSheet(
            chapters = playerState.chapters,
            activeChapterIndex = playerState.activeChapterIndex,
            onSelectChapter = { chapter ->
                onSeekTo(chapter.startMs)
                showChapterSheet = false
            },
            onDismiss = { showChapterSheet = false }
        )
    }

    if (showSpeedSheet) {
        SpeedControlSheet(
            currentSpeed = playerState.playbackSpeed,
            onSpeedSelected = onPlaybackSpeedChange,
            onDismiss = { showSpeedSheet = false }
        )
    }
}

@Composable
private fun SkipIntervalButton(
    icon: ImageVector,
    secondsLabel: String,
    contentDescriptionText: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    // Keep the "15" / "30" numeral locked proportionally inside the 34dp vector arc
    // so Android accessibility fontScale (1.3x–2.0x) never collides with the icon ring.
    val density = LocalDensity.current
    val glyphFontSize = remember(density) { with(density) { 10.5.dp.toSp() } }
    val glyphLineHeight = remember(density) { with(density) { 11.dp.toSp() } }

    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(52.dp)
            .semantics { contentDescription = contentDescriptionText }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(34.dp)
            )
            Text(
                text = secondsLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = UiSansFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = glyphFontSize,
                    lineHeight = glyphLineHeight
                ).tabular(),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
    }
}

@Composable
private fun StatusPill(
    playerState: PlayerUiState
) {
    val statusText = formatStatusLine(playerState)
    val secondaryLine = if ((playerState.status == PlaybackStatus.LOADING ||
            playerState.status == PlaybackStatus.BUFFERING) &&
        playerState.transferStats.totalBytesDownloaded > 0L
    ) {
        val downloaded = FileSizeFormatter.format(playerState.transferStats.totalBytesDownloaded)
        val speed = if (playerState.transferStats.bytesPerSecond > 0L) {
            " • ${FileSizeFormatter.format(playerState.transferStats.bytesPerSecond)}/s"
        } else {
            ""
        }
        "Loading audio: $downloaded$speed"
    } else {
        null
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = when {
                playerState.status == PlaybackStatus.ERROR -> MaterialTheme.colorScheme.error
                playerState.isReconnecting || playerState.status == PlaybackStatus.RECONNECTING ->
                    MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        if (secondaryLine != null) {
            Text(
                text = secondaryLine,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun PlayerEmptyState(
    hasCredentials: Boolean,
    lastPlayedBook: BookProgressEntity?,
    onResumeLastPlayed: (BookProgressEntity) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            !hasCredentials -> {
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
                        Icon(
                            imageVector = AppIcons.Cloud,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "Connect your WebDAV library",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Add your WebDAV URL, username, and password in Settings to start streaming audiobooks.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onOpenSettings,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open Settings")
                        }
                    }
                }
            }

            lastPlayedBook != null -> {
                val fraction = ResumePositionCalculator.computeProgressFraction(
                    lastPlayedBook.positionMs,
                    lastPlayedBook.durationMs
                )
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
                        Text(
                            text = "Continue listening",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = BookTitleFormatter.format(lastPlayedBook.title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val timeText = if (lastPlayedBook.durationMs > 0L) {
                            "${TimeFormatter.formatMs(lastPlayedBook.positionMs)} / ${TimeFormatter.formatMs(lastPlayedBook.durationMs)}"
                        } else {
                            TimeFormatter.formatMs(lastPlayedBook.positionMs)
                        }
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (lastPlayedBook.durationMs > 0L) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Button(
                            onClick = { onResumeLastPlayed(lastPlayedBook) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = AppIcons.Play,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Resume")
                        }
                        OutlinedButton(
                            onClick = onOpenLibrary,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Browse Library")
                        }
                    }
                }
            }

            else -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.size(72.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = AppIcons.Headphones,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                    Text(
                        text = "Nothing playing yet",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Pick an audiobook from your Library to start listening.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(onClick = onOpenLibrary) {
                        Text("Browse Library")
                    }
                }
            }
        }
    }
}

private fun formatStatusLine(state: PlayerUiState): String {
    return when {
        state.status == PlaybackStatus.RECONNECTING ->
            "Reconnecting (attempt #${state.reconnectAttempt.coerceAtLeast(1)})..."
        state.isReconnecting && state.isPlaying ->
            "Playing from buffer • Reconnecting..."
        state.isReconnecting ->
            "Reconnecting..."
        else -> when (state.status) {
            PlaybackStatus.IDLE -> "Ready to play"
            PlaybackStatus.LOADING -> "Connecting..."
            PlaybackStatus.BUFFERING -> "Buffering..."
            PlaybackStatus.READY -> if (state.isPlaying) "Playing" else "Paused"
            PlaybackStatus.RECONNECTING -> "Reconnecting..."
            PlaybackStatus.ENDED -> "Finished"
            PlaybackStatus.ERROR -> "Playback error"
        }
    }
}
