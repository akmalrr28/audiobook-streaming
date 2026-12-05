package com.example.audiobookstreamer.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.player.ChapterNavigator
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.ui.common.AppIcons
import com.example.audiobookstreamer.ui.common.BookCoverThumbnail
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import kotlinx.coroutines.launch

/**
 * Compact persistent mini-player bar docked above navigation.
 * Tap to open Now Playing; swipe downward to stop playback cleanly.
 */
@Composable
fun MiniPlayerBar(
    playerState: PlayerUiState,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStopPlayback: () -> Unit,
    embeddedInDock: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (playerState.activeBookTitle.isBlank()) return

    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 44.dp.toPx() } }
    val dismissTargetPx = remember(density) { with(density) { 104.dp.toPx() } }
    val offsetY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(playerState.activeBookTitle) {
        offsetY.snapTo(0f)
    }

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
        color = if (embeddedInDock) {
            androidx.compose.ui.graphics.Color.Transparent
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        tonalElevation = if (embeddedInDock) 0.dp else 4.dp,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = offsetY.value
                alpha = (1f - (offsetY.value / dismissTargetPx) * 0.7f).coerceIn(0.3f, 1f)
            }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(label = "Stop playback") {
                        onStopPlayback()
                        true
                    }
                )
            }
            .pointerInput(onStopPlayback) {
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dragAmount ->
                        val next = (offsetY.value + dragAmount).coerceAtLeast(0f)
                        scope.launch { offsetY.snapTo(next) }
                    },
                    onDragEnd = {
                        scope.launch {
                            if (offsetY.value >= dismissThresholdPx) {
                                offsetY.animateTo(dismissTargetPx, tween(160))
                                onStopPlayback()
                            } else {
                                offsetY.animateTo(
                                    0f,
                                    spring(stiffness = Spring.StiffnessMediumLow)
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            offsetY.animateTo(
                                0f,
                                spring(stiffness = Spring.StiffnessMediumLow)
                            )
                        }
                    }
                )
            }
            .clickable(onClick = onOpenPlayer)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (window.durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }

            // Subtle drag handle indicating downward swipe to stop
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 32.dp, height = 3.dp)
                        .background(
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(2.dp)
                        )
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BookCoverThumbnail(
                    coverPath = playerState.activeCoverPath,
                    contentDescription = displayTitle,
                    size = 44.dp,
                    cornerRadius = 8.dp,
                    fallbackIconSize = 20.dp,
                    shadowElevation = 1.dp
                )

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
