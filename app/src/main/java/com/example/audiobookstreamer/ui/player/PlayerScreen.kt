package com.example.audiobookstreamer.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.player.ChapterLoadState
import com.example.audiobookstreamer.player.ChapterNavigator
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.player.SeekerWindow
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import com.example.audiobookstreamer.ui.common.TimeFormatter

/**
 * Single-file WebDAV streaming screen with manual .m4b path input,
 * play/pause control, seek bar, current time / duration display, chapters, and speed control.
 */
@Composable
fun PlayerScreen(
    filePathInput: String,
    hasCredentials: Boolean,
    playerState: PlayerUiState,
    lastPlayedBook: BookProgressEntity?,
    onFilePathChange: (String) -> Unit,
    onStartStreaming: () -> Unit,
    onResumeLastPlayed: (BookProgressEntity) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPlaybackSpeedChange: (Float) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var scrubWindow by remember { mutableStateOf<SeekerWindow?>(null) }
    var showChapterSheet by rememberSaveable { mutableStateOf(false) }
    var showSpeedSheet by rememberSaveable { mutableStateOf(false) }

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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!hasCredentials) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Kredensial WebDAV belum diisi",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Isi URL WebDAV, username, dan password terlebih dahulu di menu Pengaturan.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedButton(onClick = onOpenSettings) {
                        Text("Buka Pengaturan")
                    }
                }
            }
        }

        OutlinedTextField(
            value = filePathInput,
            onValueChange = onFilePathChange,
            label = { Text("Path file .m4b di WebDAV") },
            placeholder = { Text("Audiobooks/judul-buku.m4b") },
            supportingText = { Text("Relatif terhadap URL WebDAV (atau URL penuh).") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = onStartStreaming,
            enabled = filePathInput.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Muat & Putar")
        }

        if (playerState.status == PlaybackStatus.IDLE &&
            playerState.activeBookTitle.isBlank() &&
            lastPlayedBook != null &&
            hasCredentials
        ) {
            OutlinedButton(
                onClick = { onResumeLastPlayed(lastPlayedBook) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Lanjutkan: ${lastPlayedBook.title} (${TimeFormatter.formatMs(lastPlayedBook.positionMs)})",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = playerState.activeBookTitle.ifBlank { "Belum ada buku dimuat" },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val activeChapter = playerState.activeChapter
                when {
                    activeChapter != null -> {
                        val idx = (playerState.activeChapterIndex ?: 0) + 1
                        Text(
                            text = "Bab $idx/${playerState.chapters.size}: ${activeChapter.title}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    playerState.chapterLoadState == ChapterLoadState.LOADING -> {
                        Text(
                            text = "Memuat daftar chapter...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    playerState.chapterLoadState == ChapterLoadState.UNAVAILABLE &&
                        playerState.activeBookTitle.isNotBlank() -> {
                        Text(
                            text = "Tanpa daftar chapter (tidak ditemukan di .m4b maupun .chapters.json)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = formatStatusLine(playerState),
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        playerState.status == PlaybackStatus.ERROR -> MaterialTheme.colorScheme.error
                        playerState.isReconnecting || playerState.status == PlaybackStatus.RECONNECTING ->
                            MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )

                val bufferedAheadMs = (playerState.bufferedPositionMs - bookCurrentMs).coerceAtLeast(0L)
                if (bufferedAheadMs > 0L && playerState.durationMs > 0L) {
                    Text(
                        text = "Buffer ke depan: ${TimeFormatter.formatMs(bufferedAheadMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if ((playerState.status == PlaybackStatus.LOADING ||
                        playerState.status == PlaybackStatus.BUFFERING) &&
                    playerState.transferStats.totalBytesDownloaded > 0L
                ) {
                    val downloadedText = FileSizeFormatter.format(playerState.transferStats.totalBytesDownloaded)
                    val speedText = if (playerState.transferStats.bytesPerSecond > 0L) {
                        " • ${FileSizeFormatter.format(playerState.transferStats.bytesPerSecond)}/s"
                    } else {
                        ""
                    }
                    Text(
                        text = "Mengunduh data awal: $downloadedText$speedText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val errorMsg = playerState.errorMessage
                if (errorMsg != null) {
                    Text(
                        text = errorMsg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Slider(
                    value = sliderValue,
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = TimeFormatter.formatMs(displayWindowPositionMs),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (activeWindow.isChapterScoped && playerState.durationMs > 0L) {
                        Text(
                            text = "Total ${TimeFormatter.formatMs(bookCurrentMs)} / ${TimeFormatter.formatMs(playerState.durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = if (activeWindow.durationMs > 0L) {
                            TimeFormatter.formatMs(activeWindow.durationMs)
                        } else {
                            "--:--"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onTogglePlayPause,
                    enabled = playerState.status == PlaybackStatus.READY ||
                        playerState.status == PlaybackStatus.BUFFERING ||
                        playerState.status == PlaybackStatus.ENDED,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            playerState.isPlaying -> "Pause"
                            playerState.status == PlaybackStatus.ENDED -> "Putar Ulang"
                            else -> "Play"
                        }
                    )
                }

                OutlinedButton(
                    onClick = { showSpeedSheet = true },
                    enabled = playerState.activeBookTitle.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kecepatan: ${PlaybackSpeedConfig.formatSpeed(playerState.playbackSpeed)}")
                }

                if (playerState.chapters.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onPreviousChapter,
                            enabled = playerState.hasPreviousChapter,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Bab Sebelumnya", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onNextChapter,
                            enabled = playerState.hasNextChapter,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Bab Berikutnya", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    OutlinedButton(
                        onClick = { showChapterSheet = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Daftar Chapter (${playerState.chapters.size})")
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

private fun formatStatusLine(state: PlayerUiState): String {
    val baseStatus = when {
        state.status == PlaybackStatus.RECONNECTING ->
            "Menyambung kembali (percobaan #${state.reconnectAttempt.coerceAtLeast(1)})..."
        state.isReconnecting && state.isPlaying ->
            "Memutar dari buffer • Menyambung kembali..."
        state.isReconnecting ->
            "Menyambung kembali..."
        else -> when (state.status) {
            PlaybackStatus.IDLE -> "Siap memuat file"
            PlaybackStatus.LOADING -> "Menghubungkan ke server..."
            PlaybackStatus.BUFFERING -> "Buffering..."
            PlaybackStatus.READY -> if (state.isPlaying) "Sedang memutar" else "Dijeda"
            PlaybackStatus.RECONNECTING -> "Menyambung kembali..."
            PlaybackStatus.ENDED -> "Selesai"
            PlaybackStatus.ERROR -> "Terjadi kesalahan"
        }
    }
    val rangeTag = when {
        state.rangeDiagnostics.hasSeen206 -> "HTTP 206 Range OK (${state.rangeDiagnostics.requestCount} req)"
        state.rangeDiagnostics.isRangeSupported -> "Range didukung (HTTP ${state.rangeDiagnostics.lastHttpCode ?: "-"})"
        state.rangeDiagnostics.lastHttpCode != null -> "HTTP ${state.rangeDiagnostics.lastHttpCode}"
        else -> null
    }
    return if (rangeTag != null) "$baseStatus • $rangeTag" else baseStatus
}
