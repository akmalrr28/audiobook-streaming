package com.example.audiobookstreamer.desktop.ui.player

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.desktop.ui.common.DesktopBookCoverArtwork
import com.example.audiobookstreamer.desktop.ui.common.DesktopIcons
import com.example.audiobookstreamer.desktop.ui.common.desktopScrollbarStyle
import com.example.audiobookstreamer.desktop.ui.common.handPointer
import com.example.audiobookstreamer.desktop.ui.theme.LocalDesktopIsDarkTheme
import com.example.audiobookstreamer.desktop.ui.theme.desktopEditorialBookTitleStyle
import com.example.audiobookstreamer.desktop.ui.theme.tabular
import com.example.audiobookstreamer.player.ChapterLoadState
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter

/**
 * Right contextual panel showing the active audiobook's editorial cover header and
 * calm table-of-contents chapter picker.
 */
@Composable
fun DesktopChaptersPanel(
    playerState: PlayerUiState,
    onSelectChapter: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalDesktopIsDarkTheme.current
    val listState = rememberLazyListState()

    LaunchedEffect(playerState.activeChapterIndex) {
        val activeIdx = playerState.activeChapterIndex ?: return@LaunchedEffect
        if (activeIdx in playerState.chapters.indices) {
            listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
        }
    }

    Surface(
        modifier = modifier.width(320.dp).fillMaxHeight(),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(modifier = Modifier.fillMaxHeight()) {
            // Subtle vertical divider on left edge
            Spacer(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            )
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Now Playing",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(28.dp).handPointer()) {
                        Icon(
                            DesktopIcons.Close,
                            contentDescription = "Close chapters panel",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Active book editorial header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    DesktopBookCoverArtwork(
                        coverPath = playerState.activeCoverPath,
                        contentDescription = playerState.activeBookTitle,
                        size = 156.dp,
                        cornerRadius = 12.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = BookTitleFormatter.format(playerState.activeBookTitle),
                        style = desktopEditorialBookTitleStyle(isDark),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Total ${TimeFormatter.formatMs(playerState.currentPositionMs)} / ${TimeFormatter.formatMs(playerState.durationMs)}",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Chapters", style = MaterialTheme.typography.titleSmall)
                    if (playerState.chapters.isNotEmpty()) {
                        Text(
                            text = "${playerState.chapters.size} chapters",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                when {
                    playerState.chapterLoadState == ChapterLoadState.LOADING && playerState.chapters.isEmpty() -> {
                        Text(
                            text = "Reading embedded chapters...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                    playerState.chapters.isEmpty() -> {
                        Text(
                            text = "No embedded chapters found for this audiobook.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                    else -> {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                itemsIndexed(playerState.chapters, key = { idx, ch -> "${idx}_${ch.startMs}" }) { idx, chapter ->
                                    val isActive = idx == playerState.activeChapterIndex
                                    val chapterDur = (chapter.endMs - chapter.startMs).coerceAtLeast(0L)
                                    val rowInteraction = remember { MutableInteractionSource() }
                                    val isHovered by rowInteraction.collectIsHoveredAsState()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .hoverable(rowInteraction)
                                            .handPointer()
                                            .background(
                                                when {
                                                    isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                                    isHovered -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                                }
                                            )
                                            .clickable { onSelectChapter(chapter.startMs) }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MaterialTheme.typography.labelMedium.tabular(),
                                            color = if (isActive) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.width(24.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = chapter.title,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
                                                ),
                                                color = if (isActive) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (chapterDur > 0L) {
                                                Text(
                                                    text = TimeFormatter.formatMs(chapterDur),
                                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Text(
                                            text = TimeFormatter.formatMs(chapter.startMs),
                                            style = MaterialTheme.typography.labelSmall.tabular(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            VerticalScrollbar(
                                adapter = rememberScrollbarAdapter(listState),
                                style = desktopScrollbarStyle(),
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .fillMaxHeight()
                                    .padding(end = 3.dp, top = 4.dp, bottom = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
