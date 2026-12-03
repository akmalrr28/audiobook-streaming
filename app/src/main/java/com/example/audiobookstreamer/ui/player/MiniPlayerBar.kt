package com.example.audiobookstreamer.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.player.ChapterNavigator
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.BookTitleFormatter

/**
 * Compact persistent mini-player bar docked above navigation while browsing Library or Settings.
 */
@Composable
fun MiniPlayerBar(
    playerState: PlayerUiState,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (playerState.activeBookTitle.isBlank()) return

    val window = remember(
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
    val progressFraction = window.fractionForBookPosition(playerState.currentPositionMs)
    val displayTitle = BookTitleFormatter.format(playerState.activeBookTitle)
    val subtitle = when {
        playerState.status == PlaybackStatus.RECONNECTING || playerState.isReconnecting -> "Reconnecting..."
        playerState.status == PlaybackStatus.LOADING -> "Connecting..."
        playerState.status == PlaybackStatus.BUFFERING -> "Buffering..."
        playerState.activeChapter != null -> playerState.activeChapter!!.title
        playerState.isPlaying -> "Playing"
        playerState.status == PlaybackStatus.ENDED -> "Finished"
        else -> "Paused"
    }

    val canToggle = playerState.status == PlaybackStatus.READY ||
        playerState.status == PlaybackStatus.BUFFERING ||
        playerState.status == PlaybackStatus.ENDED

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenPlayer)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (window.durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Headphones,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalIconButton(
                    onClick = onTogglePlayPause,
                    enabled = canToggle,
                    modifier = Modifier.size(48.dp)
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
                        }
                    )
                }
            }
        }
    }
}
