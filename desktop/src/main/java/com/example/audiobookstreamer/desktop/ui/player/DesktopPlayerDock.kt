package com.example.audiobookstreamer.desktop.ui.player

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.desktop.ui.common.DesktopBookCoverArtwork
import com.example.audiobookstreamer.desktop.ui.common.DesktopIcons
import com.example.audiobookstreamer.desktop.ui.common.DesktopThinSlider
import com.example.audiobookstreamer.desktop.ui.common.handPointer
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.ChapterLabelFormatter
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter

/**
 * Persistent bottom Now Playing bar for Windows Desktop carrying Android's amber accents,
 * 3-layer buffered seeker, tabular time readouts, and speed popover.
 */
@Composable
fun DesktopPlayerDock(
    playerState: PlayerUiState,
    skipBackSeconds: Int,
    skipForwardSeconds: Int,
    volumePercent: Int,
    isMuted: Boolean,
    chaptersPanelOpen: Boolean,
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
    modifier: Modifier = Modifier
) {
    val hasBook = playerState.activeBookId.isNotEmpty()
    val activeChapter = playerState.activeChapter
    val windowStartMs = activeChapter?.startMs ?: 0L
    val windowEndMs = when {
        activeChapter != null && activeChapter.endMs > activeChapter.startMs -> activeChapter.endMs
        playerState.durationMs > windowStartMs -> playerState.durationMs
        else -> windowStartMs
    }
    val windowDurationMs = (windowEndMs - windowStartMs).coerceAtLeast(0L)
    val inWindowPosMs = (playerState.currentPositionMs - windowStartMs).coerceIn(0L, windowDurationMs.coerceAtLeast(0L))
    val inWindowBufMs = (playerState.bufferedPositionMs - windowStartMs).coerceIn(0L, windowDurationMs.coerceAtLeast(0L))

    val liveFraction = if (windowDurationMs > 0L) (inWindowPosMs.toFloat() / windowDurationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (windowDurationMs > 0L) (inWindowBufMs.toFloat() / windowDurationMs.toFloat()).coerceIn(0f, 1f) else 0f

    var isScrubbing by remember(playerState.activeBookId) { mutableStateOf(false) }
    var scrubFraction by remember(playerState.activeBookId) { mutableFloatStateOf(0f) }
    var speedMenuExpanded by remember { mutableStateOf(false) }

    val displayedFraction = if (isScrubbing) scrubFraction else liveFraction
    val displayedWindowPosMs = if (isScrubbing && windowDurationMs > 0L) {
        (scrubFraction * windowDurationMs).toLong()
    } else {
        inWindowPosMs
    }

    Surface(
        modifier = modifier.fillMaxWidth().height(92.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // 1. Left: Active Book Cover + Title + Chapter / Status
                Row(
                    modifier = Modifier.weight(0.28f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DesktopBookCoverArtwork(
                        coverPath = playerState.activeCoverPath,
                        contentDescription = playerState.activeBookTitle.ifEmpty { "No book selected" },
                        size = 54.dp,
                        cornerRadius = 8.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (hasBook) BookTitleFormatter.format(playerState.activeBookTitle) else "Ready to listen",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = when {
                            !hasBook -> "Pick a book from your Library"
                            playerState.status == PlaybackStatus.ERROR -> playerState.errorMessage ?: "Playback error"
                            playerState.isReconnecting -> "Reconnecting (attempt ${playerState.reconnectAttempt})..."
                            playerState.status == PlaybackStatus.LOADING || playerState.status == PlaybackStatus.BUFFERING -> {
                                val bps = playerState.transferStats.bytesPerSecond
                                if (bps > 0L) "Buffering · ${FileSizeFormatter.format(bps)}/s" else "Buffering..."
                            }
                            activeChapter != null -> {
                                val chNum = (playerState.activeChapterIndex ?: 0) + 1
                                val formatted = ChapterLabelFormatter.format(chNum, playerState.chapters.size, activeChapter.title)
                                formatted.distinctTitle?.let { "${formatted.positionLabel} · $it" } ?: formatted.positionLabel
                            }
                            else -> "Total ${TimeFormatter.formatMs(playerState.durationMs)}"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = if (playerState.status == PlaybackStatus.ERROR) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 2. Center: Transport Controls + 3-Layer Buffered Seeker
                Column(
                    modifier = Modifier.weight(0.46f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onPreviousChapter,
                            enabled = hasBook && playerState.hasPreviousChapter,
                            modifier = Modifier.size(34.dp).handPointer(hasBook && playerState.hasPreviousChapter)
                        ) {
                            Icon(DesktopIcons.SkipPrevious, contentDescription = "Previous chapter", modifier = Modifier.size(19.dp))
                        }
                        TextButton(
                            onClick = onSkipBack,
                            enabled = hasBook,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp).handPointer(hasBook)
                        ) {
                            Text("-${skipBackSeconds}s", style = MaterialTheme.typography.labelMedium.tabular())
                        }
                        FilledIconButton(
                            onClick = onTogglePlayPause,
                            enabled = hasBook,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.size(40.dp).handPointer(hasBook)
                        ) {
                            val showPause = hasBook && playerState.isPlaying
                            Icon(
                                imageVector = if (showPause) DesktopIcons.Pause else DesktopIcons.Play,
                                contentDescription = if (showPause) "Pause" else "Play",
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        TextButton(
                            onClick = onSkipForward,
                            enabled = hasBook,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp).handPointer(hasBook)
                        ) {
                            Text("+${skipForwardSeconds}s", style = MaterialTheme.typography.labelMedium.tabular())
                        }
                        IconButton(
                            onClick = onNextChapter,
                            enabled = hasBook && playerState.hasNextChapter,
                            modifier = Modifier.size(34.dp).handPointer(hasBook && playerState.hasNextChapter)
                        ) {
                            Icon(DesktopIcons.SkipNext, contentDescription = "Next chapter", modifier = Modifier.size(19.dp))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = TimeFormatter.formatMs(displayedWindowPosMs),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(min = 46.dp)
                        )
                        DesktopBufferedSeeker(
                            value = displayedFraction,
                            bufferedFraction = bufferedFraction,
                            onValueChange = { frac ->
                                isScrubbing = true
                                scrubFraction = frac
                            },
                            onValueChangeFinished = {
                                if (isScrubbing && windowDurationMs > 0L) {
                                    val targetMs = windowStartMs + (scrubFraction * windowDurationMs).toLong()
                                    onSeekTo(targetMs)
                                }
                                isScrubbing = false
                            },
                            enabled = hasBook && windowDurationMs > 0L,
                            modifier = Modifier.weight(1f).height(24.dp)
                        )
                        Text(
                            text = TimeFormatter.formatMs(windowDurationMs),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(min = 46.dp)
                        )
                    }
                }

                // 3. Right: Speed Popover + Volume Slider + Chapters Drawer Toggle
                Row(
                    modifier = Modifier.weight(0.26f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    val speedInteraction = remember { MutableInteractionSource() }
                    val speedHovered by speedInteraction.collectIsHoveredAsState()
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (speedHovered && hasBook) {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (hasBook) 0.65f else 0.35f)
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .hoverable(speedInteraction)
                                .handPointer(hasBook)
                                .clickable(enabled = hasBook) { speedMenuExpanded = true }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    text = PlaybackSpeedConfig.formatSpeed(playerState.playbackSpeed),
                                    style = MaterialTheme.typography.labelMedium.tabular().copy(fontWeight = FontWeight.SemiBold),
                                    color = if (hasBook) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    }
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = speedMenuExpanded,
                            onDismissRequest = { speedMenuExpanded = false }
                        ) {
                            Column(
                                modifier = Modifier.width(236.dp).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Playback speed", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        PlaybackSpeedConfig.formatSpeed(playerState.playbackSpeed),
                                        style = MaterialTheme.typography.titleSmall.tabular(),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { onSpeedChange(PlaybackSpeedConfig.stepDown(playerState.playbackSpeed)) }) {
                                        Text("-0.05x")
                                    }
                                    TextButton(onClick = { onSpeedChange(PlaybackSpeedConfig.DEFAULT_SPEED) }) {
                                        Text("Reset")
                                    }
                                    TextButton(onClick = { onSpeedChange(PlaybackSpeedConfig.stepUp(playerState.playbackSpeed)) }) {
                                        Text("+0.05x")
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                // Presets in 2 neat rows
                                val presets = PlaybackSpeedConfig.PRESETS
                                presets.chunked(4).forEach { rowPresets ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        rowPresets.forEach { preset ->
                                            val selected = kotlin.math.abs(playerState.playbackSpeed - preset) < 0.01f
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable { onSpeedChange(preset) }
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(vertical = 6.dp)
                                                ) {
                                                    Text(
                                                        text = PlaybackSpeedConfig.formatSpeed(preset),
                                                        style = MaterialTheme.typography.labelSmall.tabular(),
                                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                                        else MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = onToggleMute,
                            modifier = Modifier.size(32.dp).handPointer()
                        ) {
                            Icon(
                                imageVector = if (isMuted || volumePercent == 0) DesktopIcons.VolumeOff else DesktopIcons.VolumeUp,
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DesktopThinSlider(
                            value = if (isMuted) 0f else volumePercent / 100f,
                            onValueChange = { onVolumeChange((it * 100f).toInt()) },
                            modifier = Modifier.width(92.dp).height(24.dp)
                        )
                    }

                    val chaptersInteraction = remember { MutableInteractionSource() }
                    val chaptersHovered by chaptersInteraction.collectIsHoveredAsState()
                    IconButton(
                        onClick = onToggleChaptersPanel,
                        enabled = hasBook,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .hoverable(chaptersInteraction)
                            .handPointer(hasBook)
                            .background(
                                when {
                                    chaptersPanelOpen && hasBook -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                    chaptersHovered && hasBook -> MaterialTheme.colorScheme.surfaceContainerHigh
                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                }
                            )
                    ) {
                        Icon(
                            imageVector = DesktopIcons.Chapters,
                            contentDescription = "Chapters",
                            tint = when {
                                chaptersPanelOpen && hasBook -> MaterialTheme.colorScheme.primary
                                hasBook -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
