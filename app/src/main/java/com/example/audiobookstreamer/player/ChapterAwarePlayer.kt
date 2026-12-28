package com.example.audiobookstreamer.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Pure mapping helper converting between book-absolute positions and active-chapter positions
 * for Android 13–16 SystemUI media notifications and lock-screen scrubbers.
 */
internal object ChapterTimelineMapper {

    fun toNotificationPositionMs(bookPositionMs: Long, window: SeekerWindow): Long {
        if (!window.isChapterScoped || window.durationMs <= 0L) {
            return bookPositionMs.coerceAtLeast(0L)
        }
        return (bookPositionMs - window.startMs).coerceIn(0L, window.durationMs)
    }

    fun toNotificationDurationUs(window: SeekerWindow, fallbackDurationUs: Long): Long {
        if (!window.isChapterScoped || window.durationMs <= 0L) {
            return fallbackDurationUs
        }
        return window.durationMs * 1_000L
    }

    fun toBookAbsoluteSeekMs(requestedPositionMs: Long, window: SeekerWindow): Long {
        if (!window.isChapterScoped || window.durationMs <= 0L) {
            return requestedPositionMs.coerceAtLeast(0L)
        }
        val clampedOffset = requestedPositionMs.coerceIn(0L, window.durationMs)
        return (window.startMs + clampedOffset).coerceIn(window.startMs, window.endMs)
    }
}

/**
 * Wraps ExoPlayer so Android 13–16 system notifications, lock screens, and media controls expose:
 * - **Chapter-scoped duration, position, and scrubbing** matching the in-app Now Playing timeline
 *   (falling back cleanly to total book duration when a book has no embedded chapters).
 * - **Clean primary media slots** so [AudiobookPlaybackService] can place Quick Rewind (`-15s`)
 *   and Quick Forward (`+30s`) in the primary compact/lock-screen slots and Previous/Next Chapter
 *   in the secondary expanded slots via `MediaSession.setMediaButtonPreferences(...)`.
 */
@OptIn(UnstableApi::class)
class ChapterAwarePlayer(
    private val wrappedPlayer: Player,
    private val seekerWindowProvider: () -> SeekerWindow,
    private val onPreviousChapter: () -> Unit,
    private val onNextChapter: () -> Unit,
    private val onSeekBack: () -> Unit = {},
    private val onSeekForward: () -> Unit = {},
    private val onSeekAbsolute: (Long) -> Unit = { wrappedPlayer.seekTo(it) },
    private val metadataProvider: () -> MediaMetadata?
) : ForwardingSimpleBasePlayer(wrappedPlayer) {

    fun refreshChapterControls() {
        invalidateState()
    }

    override fun getState(): State {
        val state = super.getState()
        val commandsBuilder = state.availableCommands.buildUpon()
            .add(COMMAND_SEEK_BACK)
            .add(COMMAND_SEEK_FORWARD)
            // Keep skip-previous/next out of standard player commands so Android 13–16 SystemUI
            // does not hijack the primary back/forward slots away from Quick Rewind & Forward.
            // Chapter navigation is exposed via secondary mediaButtonPreferences + Bluetooth keys.
            .remove(COMMAND_SEEK_TO_PREVIOUS)
            .remove(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .remove(COMMAND_SEEK_TO_NEXT)
            .remove(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)

        val window = seekerWindowProvider()
        val isChapterScoped = window.isChapterScoped && window.durationMs > 0L

        val builder = state.buildUpon()
            .setAvailableCommands(commandsBuilder.build())

        val customMetadata = metadataProvider()
        if (state.playlist.isNotEmpty() && state.currentMediaItemIndex in state.playlist.indices) {
            val updatedPlaylist = state.playlist.toMutableList()
            val currentItem = updatedPlaylist[state.currentMediaItemIndex]
            val itemBuilder = currentItem.buildUpon()
            if (customMetadata != null) {
                itemBuilder.setMediaMetadata(customMetadata)
            }
            if (isChapterScoped) {
                itemBuilder.setDurationUs(
                    ChapterTimelineMapper.toNotificationDurationUs(window, currentItem.durationUs)
                )
            }
            updatedPlaylist[state.currentMediaItemIndex] = itemBuilder.build()
            builder.setPlaylist(updatedPlaylist)
        }

        if (isChapterScoped) {
            builder.setContentPositionMs(
                SimpleBasePlayer.PositionSupplier {
                    val rawPos = wrappedPlayer.currentPosition.coerceAtLeast(0L)
                    ChapterTimelineMapper.toNotificationPositionMs(rawPos, window)
                }
            )
            builder.setContentBufferedPositionMs(
                SimpleBasePlayer.PositionSupplier {
                    val rawBuf = wrappedPlayer.bufferedPosition.coerceAtLeast(0L)
                    ChapterTimelineMapper.toNotificationPositionMs(rawBuf, window)
                }
            )
        }

        return builder.build()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int
    ): ListenableFuture<*> {
        return when (seekCommand) {
            COMMAND_SEEK_TO_PREVIOUS,
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                onPreviousChapter()
                Futures.immediateVoidFuture()
            }
            COMMAND_SEEK_TO_NEXT,
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                onNextChapter()
                Futures.immediateVoidFuture()
            }
            COMMAND_SEEK_BACK -> {
                onSeekBack()
                Futures.immediateVoidFuture()
            }
            COMMAND_SEEK_FORWARD -> {
                onSeekForward()
                Futures.immediateVoidFuture()
            }
            COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            COMMAND_SEEK_TO_MEDIA_ITEM,
            COMMAND_SEEK_TO_DEFAULT_POSITION -> {
                val window = seekerWindowProvider()
                val safeRequested = if (positionMs == C.TIME_UNSET) 0L else positionMs
                val bookAbsoluteMs = ChapterTimelineMapper.toBookAbsoluteSeekMs(safeRequested, window)
                onSeekAbsolute(bookAbsoluteMs)
                Futures.immediateVoidFuture()
            }
            else -> super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
    }
}
